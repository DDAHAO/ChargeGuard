package com.chargeguard.service

import com.chargeguard.data.EventLog
import com.chargeguard.domain.PureGuardEngine
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.platform.BatterySnapshot
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L2 服务集成（09 文档 §1；12 文档 P2 验收要求的 8 条）。
 * 用 Fake 平台实现跑 JVM，不引入 Robolectric 与新测试依赖。
 */
class GuardRuntimeL2Test {

    private class Harness(
        start: Instant = BASE,
        initialState: GuardState,
        snapshot: BatterySnapshot = BatterySnapshot(50, false)
    ) {
        val clock = FakeClock(start)
        val scheduler = FakeScheduler(clock)
        val battery = FakeBattery(snapshot)
        val audio = FakeAudio()
        val notifier = FakeNotifier()
        val log = EventLog()
        val alarms = FakeAlarmScheduler(clock, scheduler)
        val runtime = GuardRuntime(
            engine = PureGuardEngine(),
            clock = clock,
            scheduler = scheduler,
            battery = battery,
            audio = audio,
            notifier = notifier,
            eventLog = log,
            alarm = alarms,
            initialState = initialState
        )

        init {
            alarms.onDue = { kind -> runtime.onAlarmDue(kind) }
        }
    }

    private fun harness(
        start: Instant = BASE,
        settings: Settings = Settings(),
        initial: GuardState? = null,
        snapshot: BatterySnapshot = BatterySnapshot(50, false)
    ): Harness = Harness(start, initial ?: GuardState.initial(settings), snapshot)

    // ---------------------------------------------------------------- 1

    @Test
    fun `L2-1 six stable states map to consistent notification bodies`() {
        val zone = FakeClock.ZONE
        val quietEnd = Instant.parse("2026-12-10T00:00:00Z") // 08:00 +08:00
        val cases = listOf(
            GuardState(phase = Phase.MONITORING, level = 50) to NotifBody.MONITORING,
            GuardState(
                phase = Phase.COOLDOWN,
                level = 15,
                tier = Tier.T10,
                nextDue = PendingAlarm(Instant.parse("2026-12-09T13:30:00Z"), AlarmKind.REMIND)
            ) to NotifBody.COOLDOWN,
            GuardState(
                phase = Phase.DEFERRED,
                level = 5,
                tier = Tier.T5,
                nextDue = PendingAlarm(quietEnd, AlarmKind.QUIET_END),
                quietUntil = quietEnd
            ) to NotifBody.DEFERRED,
            GuardState(phase = Phase.CHARGING, level = 60) to NotifBody.CHARGING,
            GuardState(phase = Phase.DISABLED, level = 40) to NotifBody.DISABLED,
            GuardState(
                phase = Phase.FAULT,
                level = 30,
                degradeReasons = setOf(DegradeReason.LEVEL_UNREADABLE)
            ) to NotifBody.FAULT
        )

        cases.forEach { (state, expectedBody) ->
            val view = NotificationMapper.map(state, zone)
            assertEquals("phase=${state.phase}", expectedBody, view.body)
            assertEquals("level 必须透传", state.level, view.level)
        }
        assertEquals("21:30", NotificationMapper.map(cases[1].first, zone).clockText)
        assertEquals("08:00", NotificationMapper.map(cases[2].first, zone).clockText)

        // 免打扰已结束、处于 60 秒稳定延时 → 即将提醒（06 文档 §3 第二种 DEFERRED）
        val soon = GuardState(
            phase = Phase.DEFERRED,
            level = 5,
            tier = Tier.T5,
            nextDue = PendingAlarm(quietEnd.plusSeconds(60), AlarmKind.REMIND),
            quietUntil = Instant.parse("2026-12-09T23:59:00Z")
        )
        assertEquals(NotifBody.SOON, NotificationMapper.map(soon, zone).body)

        // 电量未知 → 正在读取电量
        assertEquals(NotifBody.READING, NotificationMapper.map(GuardState(phase = Phase.MONITORING, level = -1), zone).body)

        // 精确闹钟不可用 → 追加降级提示
        val degraded = NotificationMapper.map(
            GuardState(phase = Phase.MONITORING, level = 60, degradeReasons = setOf(DegradeReason.EXACT_ALARM_UNAVAILABLE)),
            zone
        )
        assertTrue(degraded.degraded)
    }

    // ---------------------------------------------------------------- 2

    @Test
    fun `L2-2 plugging in cancels alarm and shows charging`() {
        val h = harness(initial = GuardState(phase = Phase.MONITORING, level = 15, lastAlertAt = BASE.minusSeconds(600)))
        h.battery.snapshot = BatterySnapshot(15, false)
        h.runtime.start(StartReason.SERVICE_START)
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)

        h.battery.snapshot = BatterySnapshot(15, true)
        h.runtime.onBatterySnapshot(BatterySnapshot(15, true))
        assertEquals(Phase.CHARGING, h.runtime.state.value.phase)

        h.scheduler.advance(RuntimeTuning.NOTIFY_MERGE_WINDOW_MILLIS)
        assertEquals(NotifBody.CHARGING, h.notifier.last.body)

        // 若闹钟未被取消，20 分钟后会到期播报；期间节拍读到的也应是插电状态
        h.scheduler.advance(20 * 60_000L)
        assertTrue("插电后不得再播报", h.audio.plays.isEmpty())
        assertEquals(Phase.CHARGING, h.runtime.state.value.phase)
    }

    // ---------------------------------------------------------------- 3

    @Test
    fun `L2-3 unplugging at low battery plays prompt once`() {
        val h = harness(
            initial = GuardState(phase = Phase.CHARGING, level = 3, plugged = true),
            snapshot = BatterySnapshot(3, false)
        )
        h.runtime.onBatterySnapshot(BatterySnapshot(3, false))
        assertEquals(listOf(Tier.T5), h.audio.plays)
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)
        assertEquals(1, h.audio.plays.size)
    }

    // ---------------------------------------------------------------- 4

    @Test
    fun `L2-4 tick during quiet stays deferred without any prompt`() {
        val quietNow = Instant.parse("2026-12-09T15:00:00Z") // 23:00 +08:00
        val h = harness(
            start = quietNow,
            initial = GuardState(phase = Phase.MONITORING, level = 3),
            snapshot = BatterySnapshot(3, false)
        )
        h.runtime.onTick()
        assertEquals(Phase.DEFERRED, h.runtime.state.value.phase)
        assertTrue("静默中不得播报", h.audio.plays.isEmpty())
    }

    // ---------------------------------------------------------------- 5

    @Test
    fun `L2-5 service restart settles 15s and does not double alert`() {
        val h = harness(
            initial = GuardState(phase = Phase.MONITORING, level = 3, lastAlertAt = BASE.minusSeconds(60)),
            snapshot = BatterySnapshot(3, false)
        )
        h.runtime.start(StartReason.SERVICE_RESTART)
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)
        assertTrue("重建瞬间不得连播", h.audio.plays.isEmpty())

        h.scheduler.advance(15_000L)
        assertTrue("15 秒 settle 内不得播报", h.audio.plays.isEmpty())

        // 距 lastAlertAt 不足 5 分钟：下次到期 = lastAlertAt + T5，而不是 settle 结束即播
        h.scheduler.advance(300_000L)
        assertEquals(1, h.audio.plays.size)
    }

    // ---------------------------------------------------------------- 6

    @Test
    fun `L2-6 five battery changes within one second merge into one notify`() {
        val h = harness(initial = GuardState(phase = Phase.MONITORING, level = 50))
        listOf(49, 48, 47, 46, 45).forEach { level ->
            h.runtime.onBatterySnapshot(BatterySnapshot(level, false))
        }
        assertEquals("合并窗口内不得逐条通知", 0, h.notifier.views.size)

        h.scheduler.advance(RuntimeTuning.NOTIFY_MERGE_WINDOW_MILLIS)
        assertEquals(1, h.notifier.views.size)
        assertEquals(45, h.notifier.last.level)
        assertEquals(NotifBody.MONITORING, h.notifier.last.body)
    }

    // ---------------------------------------------------------------- 9

    @Test
    fun `L2-9 charging refreshes immediately while monitoring still merges`() {
        val h = harness(initial = GuardState(phase = Phase.MONITORING, level = 50))

        // 插电 → CHARGING 必须立即刷新，不等 1 秒窗口
        h.runtime.onBatterySnapshot(BatterySnapshot(50, true))
        assertEquals("CHARGING 必须立即刷新", 1, h.notifier.views.size)
        assertEquals(NotifBody.CHARGING, h.notifier.last.body)

        // 拔电回到 MONITORING 仍走窗口，窗口结束才刷新
        h.runtime.onBatterySnapshot(BatterySnapshot(50, false))
        assertEquals("MONITORING 走 1 秒窗口", 1, h.notifier.views.size)
        h.scheduler.advance(RuntimeTuning.NOTIFY_MERGE_WINDOW_MILLIS)
        assertEquals(2, h.notifier.views.size)
        assertEquals(NotifBody.MONITORING, h.notifier.last.body)
    }

    // ---------------------------------------------------------------- 8

    @Test
    fun `L2-8 boot broadcast only starts service and never reads battery`() {
        val h = harness()
        var starts = 0
        val handler = BootStartHandler { starts++ }

        assertTrue(handler.onBootBroadcast(BootActions.BOOT_COMPLETED))
        assertTrue(handler.onBootBroadcast(BootActions.MY_PACKAGE_REPLACED))
        assertEquals(2, starts)
        assertEquals("receiver 路径不得读电量", 0, h.battery.readCount)

        assertFalse(handler.onBootBroadcast("android.intent.action.SCREEN_ON"))
        assertEquals(2, starts)
    }

    // ---------------------------------------------------------------- P4

    @Test
    fun `L2-10 boot settles sixty seconds while service restart settles fifteen`() {
        val boot = harness(initial = GuardState(phase = Phase.MONITORING, level = 3), snapshot = BatterySnapshot(3, false))
        boot.runtime.start(StartReason.BOOT)
        assertEquals(Phase.COOLDOWN, boot.runtime.state.value.phase)
        assertEquals("BOOT 必须 60 秒稳定延时", BASE.plusSeconds(60), boot.runtime.state.value.nextDueAt)

        val restart = harness(initial = GuardState(phase = Phase.MONITORING, level = 3), snapshot = BatterySnapshot(3, false))
        restart.runtime.start(StartReason.SERVICE_RESTART)
        assertEquals("进程重建 15 秒", BASE.plusSeconds(15), restart.runtime.state.value.nextDueAt)
        assertTrue("两条路径的到期时刻必须不同", boot.runtime.state.value.nextDueAt != restart.runtime.state.value.nextDueAt)
    }

    @Test
    fun `L2-11 remind owns request code 1001 and quiet boundary owns 1002`() {
        // 21:50 +08:00 播报结束，T30 下次到期 22:20，静默边界 22:00 落在其之前 → 两通道同时存在
        val lateEvening = Instant.parse("2026-12-09T13:50:00Z")
        val h = harness(
            start = lateEvening,
            initial = GuardState(
                phase = Phase.ALERTING,
                level = 20,
                tier = Tier.T30,
                lastAlertAt = lateEvening
            ),
            snapshot = BatterySnapshot(20, false)
        )
        h.runtime.dispatch(GuardEvent.AlertFinished(Tier.T30))
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)

        val remind = h.alarms.lastOf(AlarmKind.REMIND)
        val boundary = h.alarms.lastOf(AlarmKind.QUIET_START)
        assertEquals("提醒通道 requestCode", 1001, remind?.requestCode)
        assertEquals("边界通道 requestCode", 1002, boundary?.requestCode)
        assertEquals("T30 走精确闹钟 API", Tier.T30, remind?.tier)
    }

    @Test
    fun `L2-12 reconcile keeps boundary in monitoring and cancels everything in charging`() {
        val quietStart = Instant.parse("2026-12-09T14:00:00Z") // 22:00 +08:00
        val monitoring = harness(
            initial = GuardState(
                phase = Phase.MONITORING,
                level = 3,
                boundaryAlarm = PendingAlarm(quietStart, AlarmKind.QUIET_START)
            )
        )
        monitoring.runtime.reconcileAlarms(emitTick = false)
        assertEquals("MONITORING 只保留静默边界", setOf(AlarmKind.QUIET_START), monitoring.alarms.pendingKinds())
        assertTrue("MONITORING 不得重排提醒", monitoring.alarms.entries.none { it.kind == AlarmKind.REMIND })

        val charging = harness(
            initial = GuardState(
                phase = Phase.CHARGING,
                level = 3,
                plugged = true,
                nextDue = PendingAlarm(BASE.plusSeconds(300), AlarmKind.REMIND),
                boundaryAlarm = PendingAlarm(quietStart, AlarmKind.QUIET_START)
            )
        )
        charging.runtime.reconcileAlarms(emitTick = false)
        assertTrue("CHARGING 必须取消全部且不重排", charging.alarms.pendingKinds().isEmpty())
        assertTrue(charging.alarms.entries.isEmpty())
    }

    @Test
    fun `L2-13 alarm due reads battery before computing`() {
        val h = harness(
            initial = GuardState(
                phase = Phase.COOLDOWN,
                level = 3,
                tier = Tier.T5,
                nextDue = PendingAlarm(BASE.plusSeconds(300), AlarmKind.REMIND)
            ),
            snapshot = BatterySnapshot(3, false)
        )
        val before = h.battery.readCount
        h.runtime.onAlarmDue(AlarmKind.REMIND)
        assertTrue("闹钟唤醒后必须先读一次电量", h.battery.readCount > before)
        assertEquals(listOf(Tier.T5), h.audio.plays)
    }

    @Test
    fun `L2-14 exact alarm permission change toggles degrade flag and reorders`() {
        val h = harness(
            initial = GuardState(
                phase = Phase.COOLDOWN,
                level = 15,
                tier = Tier.T10,
                nextDue = PendingAlarm(BASE.plusSeconds(600), AlarmKind.REMIND)
            )
        )
        h.runtime.onExactAlarmPermissionChanged(canExact = false)
        assertTrue(
            "无精确闹钟权限必须记降级",
            DegradeReason.EXACT_ALARM_UNAVAILABLE in h.runtime.state.value.degradeReasons
        )
        assertTrue("通知必须追加「提醒可能延迟」", h.notifier.last.degraded)

        h.runtime.onExactAlarmPermissionChanged(canExact = true)
        assertFalse(
            "权限恢复必须清降级标记",
            DegradeReason.EXACT_ALARM_UNAVAILABLE in h.runtime.state.value.degradeReasons
        )
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)
        assertEquals(AlarmKind.REMIND, h.runtime.state.value.nextDueKind)
        assertEquals("重排后仍需 requestCode 1001", 1001, h.alarms.lastOf(AlarmKind.REMIND)?.requestCode)
    }

    companion object {
        /** 2026-12-09 18:00 +08:00（非静默时段） */
        val BASE: Instant = Instant.parse("2026-12-09T10:00:00Z")
    }
}