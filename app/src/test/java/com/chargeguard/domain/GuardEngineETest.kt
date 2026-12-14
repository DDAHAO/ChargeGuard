package com.chargeguard.domain

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.GuardEffect
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.domain.policy.QuietHoursPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/**
 * 03 文档 §7 边界样例 E1–E21（每条一个方法，命名带编号），
 * 外加 P1 裁定新增的 E22/E23。
 */
class GuardEngineETest {

    // E1 21%→20%，非静默，未充电 → 立即 ALERTING，T30
    @Test
    fun E01_crossThreshold_alertsImmediatelyWithT30() {
        val sc = Scenario(T.state(level = 21), T.at(21, 0))
        val tr = sc.step(GuardEvent.BatteryChanged(20, false), T.at(21, 0))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertEquals(Tier.T30, tr.state.tier)
        assertEquals(T.at(21, 0), tr.state.lastAlertAt)
        assertTrue(tr.effects.contains(GuardEffect.PlayPrompt(Tier.T30)))
    }

    // E2 T30 播报后 10 分钟，19% → 保持 COOLDOWN，不播报
    @Test
    fun E02_withinCooldown_keepsWaitingWithoutAlert() {
        val sc = Scenario(T.state(level = 20), T.at(21, 0))
        sc.step(GuardEvent.BatteryChanged(20, false), T.at(21, 0))
        val finished = sc.step(GuardEvent.AlertFinished(Tier.T30), T.at(21, 0, 4))
        assertEquals(Phase.COOLDOWN, finished.state.phase)
        assertEquals(T.at(21, 30, 4), finished.state.nextDueAt)
        val tr = sc.step(GuardEvent.BatteryChanged(19, false), T.at(21, 10))
        assertEquals(Phase.COOLDOWN, tr.state.phase)
        assertEquals(T.at(21, 30, 4), tr.state.nextDueAt)
        assertEquals(1, sc.plays().size)
    }

    // E3 播报后 31 分钟仍未充电，18% → AlarmDue 再次播报
    @Test
    fun E03_afterInterval_alarmDueAlertAgain() {
        val sc = Scenario(T.state(level = 20), T.at(21, 0))
        sc.step(GuardEvent.BatteryChanged(20, false), T.at(21, 0))
        sc.step(GuardEvent.AlertFinished(Tier.T30), T.at(21, 0, 4))
        val tr = sc.step(GuardEvent.AlarmDue(AlarmKind.REMIND), T.at(21, 30, 4))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertEquals(2, sc.plays().size)
    }

    // E4 20% 播报后 5 分钟降到 9% → 档位升级立即播报，重置为 T10
    @Test
    fun E04_tierEscalation_alertsImmediately() {
        val sc = Scenario(T.state(level = 20), T.at(21, 0))
        sc.step(GuardEvent.BatteryChanged(20, false), T.at(21, 0))
        sc.step(GuardEvent.AlertFinished(Tier.T30), T.at(21, 0, 4))
        val tr = sc.step(GuardEvent.BatteryChanged(9, false), T.at(21, 5))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertEquals(Tier.T10, tr.state.tier)
        assertTrue(tr.effects.contains(GuardEffect.CancelAlarm(AlarmKind.REMIND)))
        assertTrue(tr.effects.contains(GuardEffect.PlayPrompt(Tier.T10)))
        val finished = sc.step(GuardEvent.AlertFinished(Tier.T10), T.at(21, 5, 4))
        assertEquals(T.at(21, 20, 4), finished.state.nextDueAt)
    }

    // E5 21:59 播报中，22:00 到 → 立即止声、DEFERRED、闹钟指向 08:00
    @Test
    fun E05_quietStartsDuringAlert_stopsAndDefers() {
        val alerting = T.state(level = 19, phase = Phase.ALERTING, lastAlertAt = T.at(21, 59))
            .copy(tier = Tier.T30)
        val sc = Scenario(alerting, T.at(21, 59, 30))
        val tr = sc.step(GuardEvent.QuietEnter, T.at(22, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertTrue(tr.effects.contains(GuardEffect.StopAudio))
        assertEquals(AlarmKind.QUIET_END, tr.state.nextDueKind)
        assertEquals(T.nextDay(8, 0), tr.state.nextDueAt)
    }

    // E6 静默中 3% 持续 6 小时 → 全程 0 次播报
    @Test
    fun E06_sixHoursInQuiet_zeroAlerts() {
        val sc = Scenario(T.state(level = 3), T.at(23, 0))
        val first = sc.step(GuardEvent.BatteryChanged(3, false), T.at(23, 0))
        assertEquals(Phase.DEFERRED, first.state.phase)
        sc.tickUntil(T.nextDay(5, 0))
        assertEquals(0, sc.plays().size)
        assertEquals(Phase.DEFERRED, sc.state.phase)
        assertEquals(T.nextDay(8, 0), sc.state.nextDueAt)
    }

    // E7 07:59 静默中，08:00 仍 3% → 08:01 播报一次，随后 T5 节奏
    @Test
    fun E07_quietEnd_alertsAfterSettleThenT5() {
        val sc = Scenario(T.state(level = 3), T.at(7, 59))
        sc.step(GuardEvent.BatteryChanged(3, false), T.at(7, 59))
        val exit = sc.step(GuardEvent.QuietExit, T.at(8, 0))
        assertEquals(Phase.DEFERRED, exit.state.phase)
        assertEquals(T.at(8, 1), exit.state.nextDueAt)
        val alert = sc.step(GuardEvent.AlarmDue(AlarmKind.QUIET_END), T.at(8, 1))
        assertEquals(Phase.ALERTING, alert.state.phase)
        assertEquals(Tier.T5, alert.state.tier)
        val finished = sc.step(GuardEvent.AlertFinished(Tier.T5), T.at(8, 1, 4))
        assertEquals(Phase.COOLDOWN, finished.state.phase)
        assertEquals(T.at(8, 6, 4), finished.state.nextDueAt)
    }

    // E8 播报中插电 → 止声、CHARGING、无闹钟
    @Test
    fun E08_plugDuringAlert_stopsAndCharges() {
        val alerting = T.state(level = 19, phase = Phase.ALERTING, lastAlertAt = T.at(21, 0))
            .copy(tier = Tier.T30)
        val sc = Scenario(alerting, T.at(21, 0, 2))
        val tr = sc.step(GuardEvent.PowerConnected, T.at(21, 0, 2))
        assertEquals(Phase.CHARGING, tr.state.phase)
        assertTrue(tr.effects.contains(GuardEffect.StopAudio))
        assertNull(tr.state.nextDue)
    }

    // E9 充电中 3% → 不播报
    @Test
    fun E09_chargingLowLevel_noAlert() {
        val sc = Scenario(T.state(level = 3, plugged = false), T.at(21, 0))
        val tr = sc.step(GuardEvent.BatteryChanged(3, true), T.at(21, 0))
        assertEquals(Phase.CHARGING, tr.state.phase)
        assertEquals(0, sc.plays().size)
        assertFalse(tr.effects.any { it is GuardEffect.ScheduleAlarm })
    }

    // E10 拔电，3%，距上次播报 8 分钟 → 立即播报
    @Test
    fun E10_unplug_afterLongGap_alertsImmediately() {
        val sc = Scenario(
            T.state(level = 3, phase = Phase.CHARGING, plugged = true, lastAlertAt = T.at(20, 50)),
            T.at(20, 58)
        )
        val tr = sc.step(GuardEvent.PowerDisconnected, T.at(20, 58))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertTrue(tr.effects.contains(GuardEffect.PlayPrompt(Tier.T5)))
    }

    // E11 拔电，3%，距上次播报 1 分钟 → 不立即播报，5 分钟后播报
    @Test
    fun E11_unplug_withinCooldown_waitsLastPlusInterval() {
        val sc = Scenario(
            T.state(level = 3, phase = Phase.CHARGING, plugged = true, lastAlertAt = T.at(20, 57)),
            T.at(20, 58)
        )
        val tr = sc.step(GuardEvent.PowerDisconnected, T.at(20, 58))
        assertEquals(Phase.COOLDOWN, tr.state.phase)
        assertEquals(T.at(21, 2), tr.state.nextDueAt)
        assertEquals(0, sc.plays().size)
    }

    // E12 重启，5%，非静默 → 60 秒后播报一次，T5
    @Test
    fun E12_boot_settlesSixtySecondsThenAlerts() {
        val sc = Scenario(T.state(level = 5), T.at(9, 0))
        val boot = sc.step(GuardEvent.Boot, T.at(9, 0))
        assertEquals(Phase.COOLDOWN, boot.state.phase)
        assertEquals(T.at(9, 1), boot.state.nextDueAt)
        assertTrue(T.scheduled(boot.effects).any { it.at == T.at(9, 1) && it.kind == AlarmKind.REMIND })
        val alert = sc.step(GuardEvent.AlarmDue(AlarmKind.REMIND), T.at(9, 1))
        assertEquals(Phase.ALERTING, alert.state.phase)
        assertEquals(Tier.T5, alert.state.tier)
    }

    // E13 阈值改为 30%，当前 25% → 立即播报，T30
    @Test
    fun E13_thresholdRaised_alertsImmediately() {
        val sc = Scenario(T.state(level = 25), T.at(21, 0))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(threshold = 30)), T.at(21, 0))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertEquals(Tier.T30, tr.state.tier)
        assertEquals(30, tr.state.settings.threshold)
    }

    // E14 阈值改为 10%，当前 15% → 立即退出低电，取消闹钟
    @Test
    fun E14_thresholdLowered_exitsLowBattery() {
        val sc = Scenario(
            T.state(level = 15, phase = Phase.COOLDOWN, lastAlertAt = T.at(20, 30))
                .copy(tier = Tier.T30, nextDue = com.chargeguard.domain.model.PendingAlarm(T.at(21, 0), AlarmKind.REMIND)),
            T.at(20, 45)
        )
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(threshold = 10)), T.at(20, 45))
        assertEquals(Phase.MONITORING, tr.state.phase)
        assertNull(tr.state.nextDue)
        assertTrue(tr.effects.contains(GuardEffect.CancelAlarm(AlarmKind.REMIND)))
    }

    // E15 免打扰起止相同 → 视为无免打扰，按普通节奏播报
    @Test
    fun E15_sameQuietStartAndEnd_treatedAsDisabled() {
        val settings = Settings(quietStart = LocalTime.of(22, 0), quietEnd = LocalTime.of(22, 0))
        val sc = Scenario(T.state(level = 3, settings = settings), T.at(23, 0))
        assertFalse(QuietHoursPolicy.inQuiet(T.at(23, 0), settings, T.ZONE))
        val tr = sc.step(GuardEvent.BatteryChanged(3, false), T.at(23, 0))
        assertEquals(Phase.ALERTING, tr.state.phase)
    }

    // E16 23:59 与 00:01 均 inQuiet == true
    @Test
    fun E16_crossMidnight_bothSidesInQuiet() {
        val settings = Settings()
        assertTrue(QuietHoursPolicy.inQuiet(T.at(23, 59), settings, T.ZONE))
        assertTrue(QuietHoursPolicy.inQuiet(T.nextDay(0, 1), settings, T.ZONE))
        assertFalse(QuietHoursPolicy.inQuiet(T.nextDay(8, 0), settings, T.ZONE))
    }

    // E17 电量读不到连续 5 次 → FAULT，恢复后自动回到监测
    @Test
    fun E17_levelUnavailableFiveTimes_faultThenRecovers() {
        val sc = Scenario(T.state(level = 20, phase = Phase.MONITORING), T.at(21, 0))
        repeat(4) { index ->
            val tr = sc.step(GuardEvent.LevelUnavailable, T.at(21, index + 1))
            assertEquals(Phase.MONITORING, tr.state.phase)
            assertEquals(index + 1, tr.state.consecutiveLevelFailures)
        }
        val fault = sc.step(GuardEvent.LevelUnavailable, T.at(21, 6))
        assertEquals(Phase.FAULT, fault.state.phase)
        assertNull(fault.state.nextDue)
        assertTrue(fault.state.degradeReasons.contains(com.chargeguard.domain.model.DegradeReason.LEVEL_UNREADABLE))
        val recovered = sc.step(GuardEvent.BatteryChanged(50, false), T.at(21, 7))
        assertEquals(Phase.MONITORING, recovered.state.phase)
        assertEquals(0, recovered.state.consecutiveLevelFailures)
    }

    // E18 DISABLED 期间到达旧闹钟 → 忽略并保持 DISABLED
    @Test
    fun E18_alarmWhileDisabled_isIgnored() {
        val sc = Scenario(T.state(level = 3, phase = Phase.DISABLED, settings = Settings(guardEnabled = false)), T.at(21, 0))
        val tr = sc.step(GuardEvent.AlarmDue(AlarmKind.REMIND), T.at(21, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
        assertEquals(0, sc.plays().size)
    }

    // E19 21:59:55 低电，准备播报（需 8 秒）→ 守卫判定跨入静默，不播报、DEFERRED、闹钟 08:00
    @Test
    fun E19_alertWindowCrossesQuiet_suppressedAndDeferred() {
        val sc = Scenario(T.state(level = 20), T.at(21, 59, 55))
        val tr = sc.step(GuardEvent.BatteryChanged(20, false), T.at(21, 59, 55))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertEquals(0, sc.plays().size)
        assertEquals(T.nextDay(8, 0), tr.state.nextDueAt)
        assertTrue(T.hasLog(tr.effects, "ALERT_SKIPPED_QUIET"))
    }

    // E20 COOLDOWN 下次 22:20 到期、静默 22:00 开始 → 入 COOLDOWN 即排 QUIET_START；22:00 转 DEFERRED
    @Test
    fun E20_cooldownSchedulesQuietBoundaryAlarm() {
        val sc = Scenario(T.state(level = 19), T.at(21, 50))
        sc.step(GuardEvent.BatteryChanged(19, false), T.at(21, 50))
        val finished = sc.step(GuardEvent.AlertFinished(Tier.T30), T.at(21, 50, 4))
        assertEquals(Phase.COOLDOWN, finished.state.phase)
        assertEquals(T.at(22, 20, 4), finished.state.nextDueAt)
        val boundary = finished.state.boundaryAlarm
        assertEquals(T.at(22, 0), boundary?.at)
        assertEquals(AlarmKind.QUIET_START, boundary?.kind)
        val deferred = sc.step(GuardEvent.AlarmDue(AlarmKind.QUIET_START), T.at(22, 0))
        assertEquals(Phase.DEFERRED, deferred.state.phase)
        assertEquals(T.nextDay(8, 0), deferred.state.nextDueAt)
        assertNull(deferred.state.boundaryAlarm)
        assertTrue(deferred.effects.contains(GuardEffect.CancelAlarm(AlarmKind.REMIND)))
    }

    // E21 静默期间重启（05:00 低电）→ 落 DEFERRED 且排 quietEndAt；08:00 后经 60 秒延时报一次
    @Test
    fun E21_bootDuringQuiet_defersThenAlertsAfterSettle() {
        val sc = Scenario(T.state(level = 3), T.at(5, 0))
        val boot = sc.step(GuardEvent.Boot, T.at(5, 0))
        assertEquals(Phase.DEFERRED, boot.state.phase)
        assertEquals(T.at(8, 0), boot.state.nextDueAt)
        sc.step(GuardEvent.QuietExit, T.at(8, 0))
        assertEquals(T.at(8, 1), sc.state.nextDueAt)
        val alert = sc.step(GuardEvent.AlarmDue(AlarmKind.QUIET_END), T.at(8, 1))
        assertEquals(Phase.ALERTING, alert.state.phase)
        assertEquals(1, sc.plays().size)
    }

    // E22（P1 新增）音频连续失败 2 次 → FAULT
    @Test
    fun E22_audioFailureTwice_entersFault() {
        val sc = Scenario(T.state(level = 3, phase = Phase.ALERTING, lastAlertAt = T.at(21, 0)).copy(tier = Tier.T5), T.at(21, 0, 1))
        val first = sc.step(GuardEvent.AudioFailed("decode"), T.at(21, 0, 1))
        assertEquals(Phase.ALERTING, first.state.phase)
        assertEquals(1, first.state.audioFailureCount)
        val second = sc.step(GuardEvent.AudioFailed("decode"), T.at(21, 0, 2))
        assertEquals(Phase.FAULT, second.state.phase)
        assertNull(second.state.nextDue)
        assertTrue(second.state.degradeReasons.contains(com.chargeguard.domain.model.DegradeReason.AUDIO_FAILED))
    }

    // E23（P1 新增）服务重启距上次播报 2 分钟 → 不连播，nextDue = lastAlertAt + interval
    @Test
    fun E23_serviceRestart_noDoubleAlert() {
        val sc = Scenario(T.state(level = 5, lastAlertAt = T.at(21, 0)), T.at(21, 2))
        val tr = sc.step(GuardEvent.ServiceStart, T.at(21, 2))
        assertEquals(Phase.COOLDOWN, tr.state.phase)
        assertEquals(T.at(21, 5), tr.state.nextDueAt)
        assertEquals(0, sc.plays().size)
    }
}