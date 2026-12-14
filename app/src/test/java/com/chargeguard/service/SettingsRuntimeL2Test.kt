package com.chargeguard.service

import com.chargeguard.data.EventLog
import com.chargeguard.domain.PureGuardEngine
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.platform.BatterySnapshot
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 验收（L2）：设置变化 → `GuardEvent.SettingsChanged` → Engine 事件序列与副作用。
 * 无设备，界面结论不在此断言；真机 AC-F02/F06/F16 标 blocked（P9 补）。
 */
class SettingsRuntimeL2Test {

    private class Harness(
        start: Instant = BASE,
        settings: Settings = Settings(),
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
            initialState = GuardState.initial(settings)
        )

        init {
            alarms.onDue = { kind -> runtime.onAlarmDue(kind) }
        }
    }

    // ---------------------------------------------------------------- AC-F02（L2）

    @Test
    fun `S1 tightening threshold above current level alerts immediately`() {
        val h = Harness(snapshot = BatterySnapshot(25, false))
        h.runtime.start(StartReason.SERVICE_START)
        assertEquals(Phase.MONITORING, h.runtime.state.value.phase)
        assertTrue("25% 高于默认阈值 20%，此刻不应播报", h.audio.plays.isEmpty())

        h.runtime.onSettingsChanged(Settings(threshold = 30))

        assertEquals("改 30% 后 25% 属低电，必须立即播报", listOf(Tier.T30), h.audio.plays)
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)
        assertEquals("播报结束即按 T30 冷却 30 分钟", h.clock.now().plusSeconds(30 * 60), h.runtime.state.value.nextDueAt)
        assertEquals(AlarmKind.REMIND, h.annotations())
        h.scheduler.advance(1_000)
        assertEquals(NotifBody.COOLDOWN, h.notifier.last.body)
    }

    // ---------------------------------------------------------------- AC-F16 关闭

    @Test
    fun `S2 disabling guard cancels every alarm and shows disabled notification`() {
        val h = Harness(snapshot = BatterySnapshot(15, false))
        h.runtime.start(StartReason.SERVICE_START)
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)
        assertTrue("低电启动必须排上 REMIND", h.alarms.pendingKinds().contains(AlarmKind.REMIND))

        h.runtime.onSettingsChanged(h.runtime.state.value.settings.copy(guardEnabled = false))

        assertEquals(Phase.DISABLED, h.runtime.state.value.phase)
        assertTrue("关闭后不得残留任何闹钟", h.alarms.pendingKinds().isEmpty())
        assertTrue("前台服务保留（无需 stopSelf）", h.runtime.isActive)
        h.scheduler.advance(1_000)
        assertEquals(NotifBody.DISABLED, h.notifier.last.body)

        // 0 播报：关闭后电量继续下降也不播
        val playsBefore = h.audio.plays.size
        h.runtime.onBatterySnapshot(BatterySnapshot(3, false))
        h.scheduler.advance(30 * 60_000L)
        assertEquals("守护关闭后 0 播报", playsBefore, h.audio.plays.size)
        assertEquals(Phase.DISABLED, h.runtime.state.value.phase)
    }

    @Test
    fun `S3 re-enabling immediately re-evaluates and alerts`() {
        val h = Harness(snapshot = BatterySnapshot(50, false))
        h.runtime.start(StartReason.SERVICE_START)
        h.runtime.onSettingsChanged(Settings(guardEnabled = false))
        assertEquals(Phase.DISABLED, h.runtime.state.value.phase)

        // 关闭期间电量降到 15%，仍不播
        h.battery.snapshot = BatterySnapshot(15, false)
        h.runtime.onBatterySnapshot(BatterySnapshot(15, false))
        assertTrue(h.audio.plays.isEmpty())

        h.runtime.onSettingsChanged(Settings(guardEnabled = true))
        assertNotEquals("重开必须立即重判（不能等下一次节拍）", Phase.DISABLED, h.runtime.state.value.phase)
        assertEquals(listOf(Tier.T30), h.audio.plays)
    }

    // ---------------------------------------------------------------- 阈值/档位

    @Test
    fun `S4 raising threshold back above level returns to monitoring without alarms`() {
        val h = Harness(snapshot = BatterySnapshot(8, false))
        h.runtime.start(StartReason.SERVICE_START)
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)
        assertEquals(Tier.T10, h.runtime.state.value.tier)
        assertTrue(h.alarms.pendingKinds().contains(AlarmKind.REMIND))

        h.runtime.onSettingsChanged(Settings(threshold = 5))

        assertEquals(Phase.MONITORING, h.runtime.state.value.phase)
        assertNull("字段落位后不得留待发闹钟", h.runtime.state.value.nextDueAt)
        assertTrue(h.alarms.pendingKinds().isEmpty())
        h.scheduler.advance(1_000)
        assertEquals(NotifBody.MONITORING, h.notifier.last.body)
    }

    @Test
    fun `S5 volume change is used by the next prompt`() {
        val h = Harness(snapshot = BatterySnapshot(50, false))
        h.runtime.start(StartReason.SERVICE_START)
        h.runtime.onSettingsChanged(Settings(volume = 10))

        h.battery.snapshot = BatterySnapshot(15, false)
        h.runtime.onBatterySnapshot(BatterySnapshot(15, false))

        assertEquals(listOf(Tier.T30), h.audio.plays)
        assertEquals("播报必须使用新音量", listOf(10), h.audio.volumes)
    }

    // ---------------------------------------------------------------- AC-F06（L2）

    @Test
    fun `S6 enabling quiet hours while low defers immediately`() {
        val start = Instant.parse("2026-12-09T05:00:00Z") // 13:00 +08:00
        val h = Harness(start = start, settings = Settings(quietEnabled = false), snapshot = BatterySnapshot(15, false))
        h.runtime.start(StartReason.SERVICE_START)
        assertEquals(Phase.COOLDOWN, h.runtime.state.value.phase)

        h.runtime.onSettingsChanged(
            Settings(quietEnabled = true, quietStart = LocalTime.of(12, 0), quietEnd = LocalTime.of(14, 0))
        )

        assertEquals(Phase.DEFERRED, h.runtime.state.value.phase)
        assertEquals("静默中闹钟指向静默结束", AlarmKind.QUIET_END, h.runtime.state.value.nextDueKind)
        assertEquals(Instant.parse("2026-12-09T06:00:00Z"), h.runtime.state.value.nextDueAt)
        h.scheduler.advance(1_000)
        assertEquals(NotifBody.DEFERRED, h.notifier.last.body)
    }

    private fun Harness.annotations(): AlarmKind? = runtime.state.value.nextDueKind

    companion object {
        /** 2026-12-09 18:00 +08:00（非静默时段） */
        val BASE: Instant = Instant.parse("2026-12-09T10:00:00Z")
        val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    }
}