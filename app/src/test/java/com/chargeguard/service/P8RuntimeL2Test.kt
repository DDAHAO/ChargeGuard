package com.chargeguard.service

import com.chargeguard.data.EventLog
import com.chargeguard.domain.PureGuardEngine
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.platform.BatterySnapshot
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P8 契约第 2、6 条（L2，Fake 平台）：
 * - FAULT 5 分钟自愈：5 分钟内不探测、第 5 分钟探测一次、探测路径 `PlayPrompt` 为 0；
 * - 探测失败留在 FAULT 且不退避；能力恢复后走 `landByPosition`；
 * - 时间回拨不连播、旧闹钟清掉重排；时区变更重排并重判静默。
 */
class P8RuntimeL2Test {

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
        initial: GuardState,
        snapshot: BatterySnapshot = BatterySnapshot(50, false)
    ): Harness = Harness(start, initial, snapshot)

    // ---------------------------------------------------------------- 自愈时序

    @Test
    fun `P8-A fault probes only after five minutes and never plays`() {
        val h = harness(
            initial = GuardState(phase = Phase.MONITORING, level = 50),
            snapshot = BatterySnapshot(-1, false)
        )
        repeat(5) { h.runtime.onBatterySnapshot(BatterySnapshot(-1, false)) }
        assertEquals(Phase.FAULT, h.runtime.state.value.phase)
        val readsOnEnter = h.battery.readCount

        // 5 分钟内：不探测、不读电量、不播报
        h.scheduler.advance(4 * 60_000L)
        assertEquals("5 分钟内不得探测", 0, h.audio.probeCount)
        assertEquals("FAULT 中不得反复读电量", readsOnEnter, h.battery.readCount)
        assertTrue("自愈路径不得播报", h.audio.plays.isEmpty())

        // 第 5 分钟：探测一次（仍读不到 → 留在 FAULT）
        h.scheduler.advance(60_000L)
        assertEquals("第 5 分钟探测一次", 1, h.audio.probeCount)
        assertEquals("探测只读一次电量", readsOnEnter + 1, h.battery.readCount)
        assertEquals(Phase.FAULT, h.runtime.state.value.phase)
        assertTrue(h.audio.plays.isEmpty())

        // 再 5 分钟：第二次探测（固定间隔，不退避）
        h.scheduler.advance(5 * 60_000L)
        assertEquals("5 分钟后再次探测", 2, h.audio.probeCount)

        // 能力恢复 → landByPosition 回到 MONITORING，探测路径本身从未 PlayPrompt
        h.battery.snapshot = BatterySnapshot(50, false)
        h.scheduler.advance(5 * 60_000L)
        assertEquals(3, h.audio.probeCount)
        assertEquals(Phase.MONITORING, h.runtime.state.value.phase)
        assertTrue("自愈探测不得播报", h.audio.plays.isEmpty())
    }

    @Test
    fun `P8-B audio fault stays until decode probe succeeds`() {
        val h = harness(
            initial = GuardState(phase = Phase.ALERTING, level = 50, tier = Tier.T30, lastAlertAt = BASE)
        )
        h.runtime.dispatch(GuardEvent.AudioFailed("boom"))
        h.runtime.dispatch(GuardEvent.AudioFailed("boom"))

        assertEquals("二次失败进 FAULT", Phase.FAULT, h.runtime.state.value.phase)

        h.audio.probeOk = false
        h.scheduler.advance(5 * 60_000L)
        assertEquals("解码仍失败 → 留在 FAULT", Phase.FAULT, h.runtime.state.value.phase)
        assertEquals(1, h.audio.probeCount)

        h.audio.probeOk = true
        h.scheduler.advance(5 * 60_000L)
        assertEquals(2, h.audio.probeCount)
        assertEquals("解码恢复 → 回落正常相位", Phase.MONITORING, h.runtime.state.value.phase)
        assertTrue("探测恢复过程不得播报", h.audio.plays.isEmpty())
    }

    // ---------------------------------------------------------------- 时间回拨

    @Test
    fun `P8-C clock rollback resets lastAlertAt and nextDue without replaying`() {
        val h = harness(
            initial = GuardState(
                phase = Phase.COOLDOWN,
                level = 3,
                tier = Tier.T5,
                lastAlertAt = BASE.plusSeconds(3600),
                nextDue = PendingAlarm(BASE.plusSeconds(3900), AlarmKind.REMIND)
            ),
            snapshot = BatterySnapshot(3, false)
        )

        h.runtime.onTick()

        assertEquals("lastAlertAt 重置为 now", BASE, h.runtime.state.value.lastAlertAt)
        assertEquals("nextDue = now + interval", BASE.plusSeconds(300), h.runtime.state.value.nextDueAt)
        assertTrue("回拨不得连播", h.audio.plays.isEmpty())
        assertEquals(
            "旧闹钟清掉后按新到期时刻重排",
            BASE.plusSeconds(300),
            h.alarms.lastOf(AlarmKind.REMIND)?.at
        )
    }

    // ---------------------------------------------------------------- 时区变更

    @Test
    fun `P8-D timezone change reschedules and re-evaluates quiet without playing`() {
        val quietEnd = Instant.parse("2026-12-10T00:00:00Z") // 08:00 +08:00
        val h = harness(
            start = Instant.parse("2026-12-09T15:00:00Z"), // 23:00 +08:00
            initial = GuardState(
                phase = Phase.DEFERRED,
                level = 3,
                tier = Tier.T5,
                nextDue = PendingAlarm(quietEnd, AlarmKind.QUIET_END),
                quietUntil = quietEnd
            ),
            snapshot = BatterySnapshot(3, false)
        )

        h.clock.zone = ZoneId.of("UTC")
        h.runtime.onTimeZoneChanged()

        // UTC 15:00 已不在静默（静默 22:00–08:00 UTC），Tick 后进入「静默已结束的 60 秒延时」
        assertEquals(Phase.DEFERRED, h.runtime.state.value.phase)
        assertEquals(
            "静默结束后 60 秒",
            Instant.parse("2026-12-09T15:01:00Z"),
            h.runtime.state.value.nextDueAt
        )
        assertEquals(
            "边界/提醒闹钟按新时区重排",
            Instant.parse("2026-12-09T15:01:00Z"),
            h.alarms.lastOf(AlarmKind.QUIET_END)?.at
        )
        assertTrue("时区变更本身不得播报", h.audio.plays.isEmpty())
    }

    // ---------------------------------------------------------------- P8.1 补丁 1：FAULT 恢复落静默

    @Test
    fun `P8-F fault recovery during quiet defers without playing`() {
        val h = harness(
            start = Instant.parse("2026-12-09T15:00:00Z"), // 23:00 +08:00 静默中
            initial = GuardState(phase = Phase.FAULT, level = 3),
            snapshot = BatterySnapshot(3, false)
        )
        h.audio.probeOk = true

        h.runtime.onTick() // 首次 Tick：自愈探测成功 → 派发 BatteryChanged 走 landByPosition

        assertEquals("静默内 FAULT 恢复必须落 DEFERRED", Phase.DEFERRED, h.runtime.state.value.phase)
        assertTrue("静默内恢复不得播报（PlayPrompt 为空）", h.audio.plays.isEmpty())
        assertTrue("DEFERRED 不得留 PlayPrompt 记录", h.audio.volumes.isEmpty())
    }

    @Test
    fun `P8-G fault recovery outside quiet plays once per state machine`() {
        val h = harness(
            start = BASE, // 18:00 +08:00 非静默
            initial = GuardState(phase = Phase.FAULT, level = 3),
            snapshot = BatterySnapshot(3, false)
        )
        h.audio.probeOk = true

        h.runtime.onTick()

        assertEquals("非静默恢复按状态机播一次 T5", listOf(Tier.T5), h.audio.plays)
    }

    @Test
    fun `P8-E uptime reflects service start and stops when service is gone`() {
        val h = harness(initial = GuardState(phase = Phase.MONITORING, level = 50))
        assertNull("服务未启动时不得给出运行时长", h.runtime.uptimeMillis())

        h.runtime.start(StartReason.SERVICE_START)
        h.clock.advance(90_000L)
        assertNotNull(h.runtime.uptimeMillis())
        assertEquals(90_000L, h.runtime.uptimeMillis())

        h.runtime.stop()
        assertNull("服务停止后如实返回空", h.runtime.uptimeMillis())
    }

    companion object {
        /** 2026-12-09 18:00 +08:00（非静默时段） */
        val BASE: Instant = Instant.parse("2026-12-09T10:00:00Z")
    }
}