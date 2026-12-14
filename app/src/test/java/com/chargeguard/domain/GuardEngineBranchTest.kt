package com.chargeguard.domain

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.domain.model.EventType
import com.chargeguard.domain.model.GuardEffect
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/**
 * 分支覆盖补位：防御性状态、相对冷门的事件×相位组合、以及与主路径共享的边界判断。
 * 目的不是替代 E1–E23，而是让 domain 的每个分支都被真实执行一次（P1 验收：分支覆盖 100%）。
 */
class GuardEngineBranchTest {

    // ---------------------------------------------------------------- batteryChanged 的相位分支

    @Test
    fun batteryChangedInFaultWithUnknownLevel_keepsFault() {
        val sc = Scenario(T.state(level = 20, phase = Phase.FAULT), T.at(21, 0))
        val tr = sc.step(GuardEvent.BatteryChanged(-1, false), T.at(21, 0))
        assertEquals(Phase.FAULT, tr.state.phase)
        assertTrue(T.hasLog(tr.effects, "FAULT_LEVEL_STILL_UNKNOWN"))
    }

    @Test
    fun batteryChangedInChargingWhileStillPlugged_staysCharging() {
        val sc = Scenario(T.state(level = 5, phase = Phase.CHARGING, plugged = true), T.at(21, 0))
        val tr = sc.step(GuardEvent.BatteryChanged(5, true), T.at(21, 0))
        assertEquals(Phase.CHARGING, tr.state.phase)
        assertNull(tr.state.nextDue)
    }

    @Test
    fun batteryChangedInChargingWhenUnplugged_evaluatesPosition() {
        val sc = Scenario(T.state(level = 5, phase = Phase.CHARGING, plugged = true), T.at(21, 0))
        val tr = sc.step(GuardEvent.BatteryChanged(5, false), T.at(21, 0))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertTrue(tr.state.plugged.not())
    }

    @Test
    fun batteryChangedWhilePhaseDisabledButGuardEnabled_syncsToMonitoring() {
        val sc = Scenario(T.state(level = 50, phase = Phase.DISABLED), T.at(21, 0))
        val tr = sc.step(GuardEvent.BatteryChanged(50, false), T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
    }

    @Test
    fun batteryChangedWithGuardDisabledWhileMonitoring_goesDisabled() {
        val sc = Scenario(T.state(level = 3, settings = Settings(guardEnabled = false)), T.at(21, 0))
        val tr = sc.step(GuardEvent.BatteryChanged(3, false), T.at(21, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
        assertNull(tr.state.nextDue)
    }

    @Test
    fun batteryChangedWhileChargingAndGuardDisabled_goesDisabled() {
        val sc = Scenario(
            T.state(level = 5, phase = Phase.CHARGING, plugged = true, settings = Settings(guardEnabled = false)),
            T.at(21, 0)
        )
        val tr = sc.step(GuardEvent.BatteryChanged(5, false), T.at(21, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
    }

    // ---------------------------------------------------------------- 电源事件

    @Test
    fun powerConnectedWhileFault_keepsFaultButMarksPlugged() {
        val sc = Scenario(T.state(level = 3, phase = Phase.FAULT), T.at(21, 0))
        val tr = sc.step(GuardEvent.PowerConnected, T.at(21, 0))
        assertEquals(Phase.FAULT, tr.state.phase)
        assertTrue(tr.state.plugged)
    }

    @Test
    fun powerDisconnectedWithGuardDisabled_goesDisabled() {
        val sc = Scenario(
            T.state(level = 3, phase = Phase.CHARGING, plugged = true, settings = Settings(guardEnabled = false)),
            T.at(21, 0)
        )
        val tr = sc.step(GuardEvent.PowerDisconnected, T.at(21, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
    }

    @Test
    fun powerDisconnectedWithUnknownLevel_goesMonitoring() {
        val sc = Scenario(T.state(level = -1, phase = Phase.CHARGING, plugged = true), T.at(21, 0))
        val tr = sc.step(GuardEvent.PowerDisconnected, T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
        assertNull(tr.state.nextDue)
    }

    @Test
    fun powerDisconnectedWithoutPreviousAlert_alertsImmediately() {
        val sc = Scenario(T.state(level = 3, phase = Phase.CHARGING, plugged = true), T.at(21, 0))
        val tr = sc.step(GuardEvent.PowerDisconnected, T.at(21, 0))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertEquals(Tier.T5, tr.state.tier)
    }

    @Test
    fun powerDisconnectedWhenHighLevel_goesMonitoring() {
        val sc = Scenario(T.state(level = 80, phase = Phase.CHARGING, plugged = true), T.at(21, 0))
        val tr = sc.step(GuardEvent.PowerDisconnected, T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
        assertEquals(0, sc.plays().size)
    }

    @Test
    fun powerDisconnectedDuringQuiet_defers() {
        val sc = Scenario(T.state(level = 3, phase = Phase.CHARGING, plugged = true), T.at(23, 0))
        val tr = sc.step(GuardEvent.PowerDisconnected, T.at(23, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertEquals(T.nextDay(8, 0), tr.state.nextDueAt)
    }

    // ---------------------------------------------------------------- 设置变更的相位分支

    @Test
    fun settingsChangedTurningGuardOff_disables() {
        val sc = Scenario(T.state(level = 3), T.at(21, 0))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(guardEnabled = false)), T.at(21, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
    }

    @Test
    fun settingsChangedFromDisabled_relands() {
        val sc = Scenario(GuardState.initial(Settings(guardEnabled = false)), T.at(21, 0))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(guardEnabled = true)), T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
    }

    @Test
    fun settingsChangedFromFault_relands() {
        val sc = Scenario(T.state(level = 60, phase = Phase.FAULT), T.at(21, 0))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 60)), T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
    }

    @Test
    fun settingsChangedWhileCharging_staysCharging() {
        val sc = Scenario(T.state(level = 3, phase = Phase.CHARGING, plugged = true), T.at(21, 0))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 90)), T.at(21, 0))
        assertEquals(Phase.CHARGING, tr.state.phase)
    }

    @Test
    fun settingsChangedDuringQuiet_defers() {
        val sc = Scenario(T.state(level = 3), T.at(23, 0))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 50)), T.at(23, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
    }

    @Test
    fun settingsChangedDuringAlert_keepsAlertingWithoutSecondPrompt() {
        val alerting = T.state(level = 9, phase = Phase.ALERTING, lastAlertAt = T.at(21, 0)).copy(tier = Tier.T10)
        val sc = Scenario(alerting, T.at(21, 0, 2))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 55)), T.at(21, 0, 2))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertTrue(T.plays(tr.effects).isEmpty())
        assertEquals(55, tr.state.settings.volume)
    }

    @Test
    fun settingsChangedInCooldownSameTier_keepsExistingDue() {
        val cooldown = T.state(level = 19, lastAlertAt = T.at(21, 0)).copy(
            phase = Phase.COOLDOWN,
            tier = Tier.T30,
            nextDue = PendingAlarm(T.at(21, 30), AlarmKind.REMIND)
        )
        val sc = Scenario(cooldown, T.at(21, 10))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 80)), T.at(21, 10))
        assertEquals(Phase.COOLDOWN, tr.state.phase)
        assertEquals(T.at(21, 30), tr.state.nextDueAt)
    }

    @Test
    fun settingsChangedInCooldownWithDueInPast_recomputes() {
        val cooldown = T.state(level = 19, lastAlertAt = T.at(20, 30)).copy(
            phase = Phase.COOLDOWN,
            tier = Tier.T30,
            nextDue = PendingAlarm(T.at(21, 0), AlarmKind.REMIND)
        )
        val sc = Scenario(cooldown, T.at(21, 10))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 80)), T.at(21, 10))
        assertEquals(T.at(21, 40), tr.state.nextDueAt)
    }

    @Test
    fun settingsChangedInCooldownWithDueInsideQuiet_recomputes() {
        val cooldown = T.state(level = 19, lastAlertAt = T.at(21, 0)).copy(
            phase = Phase.COOLDOWN,
            tier = Tier.T30,
            nextDue = PendingAlarm(T.nextDay(1, 0), AlarmKind.REMIND)
        )
        val sc = Scenario(cooldown, T.at(21, 10))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 80)), T.at(21, 10))
        assertEquals(T.at(21, 40), tr.state.nextDueAt)
    }

    @Test
    fun settingsChangedInCooldownWithoutDue_recomputes() {
        val cooldown = T.state(level = 19, lastAlertAt = T.at(21, 0)).copy(phase = Phase.COOLDOWN, tier = Tier.T30)
        val sc = Scenario(cooldown, T.at(21, 10))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 80)), T.at(21, 10))
        assertEquals(T.at(21, 40), tr.state.nextDueAt)
    }

    @Test
    fun settingsChangedInCooldownWithoutTier_escalatesImmediately() {
        val cooldown = T.state(level = 19, lastAlertAt = T.at(21, 0)).copy(
            phase = Phase.COOLDOWN,
            nextDue = PendingAlarm(T.at(21, 30), AlarmKind.REMIND)
        )
        val sc = Scenario(cooldown, T.at(21, 10))
        val tr = sc.step(GuardEvent.SettingsChanged(Settings(volume = 80)), T.at(21, 10))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertEquals(Tier.T30, tr.state.tier)
    }

    @Test
    fun settingsChangedMovesQuietBoundary_reschedulesBoundaryAlarm() {
        val cooldown = T.state(level = 19, lastAlertAt = T.at(21, 10)).copy(
            phase = Phase.COOLDOWN,
            tier = Tier.T30,
            nextDue = PendingAlarm(T.at(21, 40), AlarmKind.REMIND),
            boundaryAlarm = PendingAlarm(T.at(22, 0), AlarmKind.QUIET_START)
        )
        val sc = Scenario(cooldown, T.at(21, 10))
        val tr = sc.step(
            GuardEvent.SettingsChanged(Settings(quietStart = LocalTime.of(21, 30))),
            T.at(21, 10)
        )
        assertEquals(T.at(21, 30), tr.state.boundaryAlarm?.at)
        assertTrue(tr.effects.contains(GuardEffect.CancelAlarm(AlarmKind.QUIET_START)))
        assertTrue(tr.effects.contains(GuardEffect.ScheduleAlarm(T.at(21, 30), AlarmKind.QUIET_START)))
    }

    // ---------------------------------------------------------------- tick 的相位分支

    @Test
    fun tickDuringQuietWhileMonitoring_convertsToDeferred() {
        val sc = Scenario(T.state(level = 3), T.at(23, 0))
        val tr = sc.step(GuardEvent.Tick, T.at(23, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertEquals(T.nextDay(8, 0), tr.state.nextDueAt)
    }

    @Test
    fun tickDuringQuietWhileAlerting_stopsAudio() {
        val alerting = T.state(level = 3, phase = Phase.ALERTING, lastAlertAt = T.at(21, 30)).copy(tier = Tier.T5)
        val sc = Scenario(alerting, T.at(22, 0))
        val tr = sc.step(GuardEvent.Tick, T.at(22, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertTrue(tr.effects.contains(GuardEffect.StopAudio))
    }

    @Test
    fun tickOutsideQuietWhenDeferredAwaitingQuietEnd_runsQuietExit() {
        val deferred = T.state(level = 3).copy(
            phase = Phase.DEFERRED,
            tier = Tier.T5,
            nextDue = PendingAlarm(T.at(8, 0), AlarmKind.QUIET_END),
            quietUntil = T.at(8, 0)
        )
        val sc = Scenario(deferred, T.at(8, 0))
        val tr = sc.step(GuardEvent.Tick, T.at(8, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertEquals(T.at(8, 1), tr.state.nextDueAt)
        assertTrue(T.hasLog(tr.effects, "QUIET_EXIT_SETTLE"))
    }

    @Test
    fun nullAlarmAccessorsReportNull() {
        val plain = T.state(level = 50)
        assertNull(plain.nextDueAt)
        assertNull(plain.nextDueKind)
        assertFalse(plain.awaitingQuietEnd)
    }

    @Test
    fun enumTablesAndDefaultArgumentsAreReachable() {
        assertEquals(7, Phase.values().size)
        assertEquals(3, Tier.values().size)
        assertEquals(3, AlarmKind.values().size)
        assertEquals(5, DegradeReason.values().size)
        assertEquals(16, EventType.values().size)
        assertEquals(7, Phase.entries.size)
        assertEquals(3, Tier.entries.size)
        assertEquals(3, AlarmKind.entries.size)
        assertEquals(5, DegradeReason.entries.size)
        assertEquals(16, EventType.entries.size)
        val log = GuardEffect.Log("SMOKE") as GuardEffect.Log
        assertNull(log.detail)
        assertEquals("SMOKE", log.code)
        assertEquals(Tier.T30, GuardEffect.PlayPrompt(Tier.T30).tier)
        assertEquals(AlarmKind.REMIND, GuardEffect.CancelAlarm(AlarmKind.REMIND).kind)
    }

    @Test
    fun tickDuringQuietWhileDisabled_isNoOp() {
        val sc = Scenario(T.state(level = 3, phase = Phase.DISABLED, settings = Settings(guardEnabled = false)), T.at(23, 0))
        val tr = sc.step(GuardEvent.Tick, T.at(23, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
        assertFalse(tr.effects.any { it is GuardEffect.UpdateNotification })
    }

    @Test
    fun tickDuringQuietWhileCharging_isNoOp() {
        val sc = Scenario(T.state(level = 3, phase = Phase.CHARGING, plugged = true), T.at(23, 0))
        val tr = sc.step(GuardEvent.Tick, T.at(23, 0))
        assertEquals(Phase.CHARGING, tr.state.phase)
    }

    @Test
    fun tickDuringQuietWhileFault_isNoOp() {
        val sc = Scenario(T.state(level = 3, phase = Phase.FAULT), T.at(23, 0))
        val tr = sc.step(GuardEvent.Tick, T.at(23, 0))
        assertEquals(Phase.FAULT, tr.state.phase)
    }

    @Test
    fun tickDuringQuietWhileCooldown_convertsToDeferred() {
        val cooldown = T.state(level = 19, lastAlertAt = T.at(21, 0)).copy(
            phase = Phase.COOLDOWN,
            tier = Tier.T30,
            nextDue = PendingAlarm(T.nextDay(8, 30), AlarmKind.REMIND)
        )
        val sc = Scenario(cooldown, T.at(23, 0))
        val tr = sc.step(GuardEvent.Tick, T.at(23, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertEquals(T.nextDay(8, 0), tr.state.nextDueAt)
    }

    @Test
    fun tickOutsideQuietWhileCooldown_isNoOp() {
        val cooldown = T.state(level = 19, lastAlertAt = T.at(21, 0)).copy(
            phase = Phase.COOLDOWN,
            tier = Tier.T30,
            nextDue = PendingAlarm(T.at(21, 30), AlarmKind.REMIND)
        )
        val sc = Scenario(cooldown, T.at(21, 10))
        val tr = sc.step(GuardEvent.Tick, T.at(21, 10))
        assertEquals(Phase.COOLDOWN, tr.state.phase)
        assertEquals(T.at(21, 30), tr.state.nextDueAt)
    }

    @Test
    fun tickOutsideQuietDuringPostQuietSettleWindow_isNoOp() {
        val deferred = T.state(level = 3).copy(
            phase = Phase.DEFERRED,
            tier = Tier.T5,
            nextDue = PendingAlarm(T.at(8, 1), AlarmKind.QUIET_END),
            quietUntil = T.at(8, 0)
        )
        val sc = Scenario(deferred, T.at(8, 0, 30))
        val tr = sc.step(GuardEvent.Tick, T.at(8, 0, 30))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertEquals(T.at(8, 1), tr.state.nextDueAt)
    }

    // ---------------------------------------------------------------- 静默事件的相位分支

    @Test
    fun quietEnterWhenNotInQuiet_evaluatesPosition() {
        val sc = Scenario(T.state(level = 50), T.at(12, 0))
        val tr = sc.step(GuardEvent.QuietEnter, T.at(12, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
        assertTrue(T.hasLog(tr.effects, "QUIET_ENTER_MISS"))
    }

    @Test
    fun quietEnterWithGuardDisabled_disables() {
        val sc = Scenario(T.state(level = 3, settings = Settings(guardEnabled = false)), T.at(23, 0))
        val tr = sc.step(GuardEvent.QuietEnter, T.at(23, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
    }

    @Test
    fun quietEnterWhileCharging_staysCharging() {
        val sc = Scenario(T.state(level = 3, phase = Phase.CHARGING, plugged = true), T.at(23, 0))
        val tr = sc.step(GuardEvent.QuietEnter, T.at(23, 0))
        assertEquals(Phase.CHARGING, tr.state.phase)
    }

    @Test
    fun quietEnterWhileFault_keepsFault() {
        val sc = Scenario(T.state(level = 3, phase = Phase.FAULT), T.at(23, 0))
        val tr = sc.step(GuardEvent.QuietEnter, T.at(23, 0))
        assertEquals(Phase.FAULT, tr.state.phase)
    }

    @Test
    fun quietEnterWithHighLevel_goesMonitoring() {
        val sc = Scenario(T.state(level = 60), T.at(23, 0))
        val tr = sc.step(GuardEvent.QuietEnter, T.at(23, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
    }

    @Test
    fun quietExitWhileStillInQuiet_keepsDeferredAlarm() {
        val deferred = T.state(level = 3).copy(
            phase = Phase.DEFERRED,
            tier = Tier.T5,
            nextDue = PendingAlarm(T.nextDay(8, 0), AlarmKind.QUIET_END),
            quietUntil = T.nextDay(8, 0)
        )
        val sc = Scenario(deferred, T.at(23, 0))
        val tr = sc.step(GuardEvent.QuietExit, T.at(23, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
        assertEquals(T.nextDay(8, 0), tr.state.nextDueAt)
    }

    @Test
    fun quietExitWhileAlerting_isIgnored() {
        val alerting = T.state(level = 3, phase = Phase.ALERTING, lastAlertAt = T.at(8, 0)).copy(tier = Tier.T5)
        val sc = Scenario(alerting, T.at(8, 0, 2))
        val tr = sc.step(GuardEvent.QuietExit, T.at(8, 0, 2))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertTrue(T.hasLog(tr.effects, "QUIET_EXIT_IGNORED"))
    }

    @Test
    fun quietExitWithGuardDisabled_disables() {
        val deferred = T.state(level = 3, settings = Settings(guardEnabled = false)).copy(
            phase = Phase.DEFERRED,
            tier = Tier.T5,
            nextDue = PendingAlarm(T.at(8, 0), AlarmKind.QUIET_END),
            quietUntil = T.at(8, 0)
        )
        val sc = Scenario(deferred, T.at(8, 0))
        val tr = sc.step(GuardEvent.QuietExit, T.at(8, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
    }

    @Test
    fun quietExitWhilePlugged_goesCharging() {
        val deferred = T.state(level = 3, plugged = true).copy(
            phase = Phase.DEFERRED,
            tier = Tier.T5,
            nextDue = PendingAlarm(T.at(8, 0), AlarmKind.QUIET_END),
            quietUntil = T.at(8, 0)
        )
        val sc = Scenario(deferred, T.at(8, 0))
        val tr = sc.step(GuardEvent.QuietExit, T.at(8, 0))
        assertEquals(Phase.CHARGING, tr.state.phase)
    }

    @Test
    fun quietExitWithHighLevel_goesMonitoring() {
        val deferred = T.state(level = 60).copy(
            phase = Phase.DEFERRED,
            tier = Tier.T30,
            nextDue = PendingAlarm(T.at(8, 0), AlarmKind.QUIET_END),
            quietUntil = T.at(8, 0)
        )
        val sc = Scenario(deferred, T.at(8, 0))
        val tr = sc.step(GuardEvent.QuietExit, T.at(8, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
    }

    // ---------------------------------------------------------------- 闹钟到期与播报结束

    @Test
    fun alarmDueWhilePlugged_goesCharging() {
        val sc = Scenario(T.state(level = 3, phase = Phase.COOLDOWN, plugged = true), T.at(21, 0))
        val tr = sc.step(GuardEvent.AlarmDue(AlarmKind.REMIND), T.at(21, 0))
        assertEquals(Phase.CHARGING, tr.state.phase)
    }

    @Test
    fun alarmDueAfterLevelRose_goesMonitoring() {
        val sc = Scenario(T.state(level = 60, phase = Phase.COOLDOWN), T.at(21, 0))
        val tr = sc.step(GuardEvent.AlarmDue(AlarmKind.REMIND), T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
    }

    @Test
    fun alarmDueDuringQuiet_defers() {
        val sc = Scenario(T.state(level = 3, phase = Phase.COOLDOWN), T.at(23, 0))
        val tr = sc.step(GuardEvent.AlarmDue(AlarmKind.REMIND), T.at(23, 0))
        assertEquals(Phase.DEFERRED, tr.state.phase)
    }

    @Test
    fun alertFinishedOutsideAlerting_isIgnored() {
        val sc = Scenario(T.state(level = 3), T.at(21, 0))
        val tr = sc.step(GuardEvent.AlertFinished(Tier.T5), T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
        assertTrue(T.hasLog(tr.effects, "ALERT_FINISH_IGNORED_T5"))
    }

    @Test
    fun alertFinishedWhilePlugged_goesCharging() {
        val alerting = T.state(level = 3, phase = Phase.ALERTING, plugged = true, lastAlertAt = T.at(21, 0))
            .copy(tier = Tier.T5)
        val sc = Scenario(alerting, T.at(21, 0, 4))
        val tr = sc.step(GuardEvent.AlertFinished(Tier.T5), T.at(21, 0, 4))
        assertEquals(Phase.CHARGING, tr.state.phase)
    }

    @Test
    fun alertFinishedAfterLevelRose_goesMonitoring() {
        val alerting = T.state(level = 60, phase = Phase.ALERTING, lastAlertAt = T.at(21, 0)).copy(tier = Tier.T30)
        val sc = Scenario(alerting, T.at(21, 0, 4))
        val tr = sc.step(GuardEvent.AlertFinished(Tier.T30), T.at(21, 0, 4))
        assertEquals(Phase.MONITORING, tr.state.phase)
    }

    @Test
    fun alertFinishedInsideQuiet_defers() {
        val alerting = T.state(level = 3, phase = Phase.ALERTING, lastAlertAt = T.at(22, 29)).copy(tier = Tier.T5)
        val sc = Scenario(alerting, T.at(22, 30))
        val tr = sc.step(GuardEvent.AlertFinished(Tier.T5), T.at(22, 30))
        assertEquals(Phase.DEFERRED, tr.state.phase)
    }

    @Test
    fun batteryChangedWithMoreUrgentTierDuringAlert_restartsPrompt() {
        val alerting = T.state(level = 20, phase = Phase.ALERTING, lastAlertAt = T.at(21, 0)).copy(tier = Tier.T30)
        val sc = Scenario(alerting, T.at(21, 1))
        val tr = sc.step(GuardEvent.BatteryChanged(9, false), T.at(21, 1))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertEquals(Tier.T10, tr.state.tier)
        assertTrue(tr.effects.contains(GuardEffect.StopAudio))
        assertTrue(tr.effects.contains(GuardEffect.PlayPrompt(Tier.T10)))
    }

    // ---------------------------------------------------------------- 重启落位与生命周期

    @Test
    fun bootWithGuardDisabled_landsDisabled() {
        val sc = Scenario(T.state(level = 3, settings = Settings(guardEnabled = false)), T.at(9, 0))
        val tr = sc.step(GuardEvent.Boot, T.at(9, 0))
        assertEquals(Phase.DISABLED, tr.state.phase)
        assertEquals(1L, tr.state.bootCount)
    }

    @Test
    fun bootWhilePlugged_landsCharging() {
        val sc = Scenario(T.state(level = 3, plugged = true), T.at(9, 0))
        val tr = sc.step(GuardEvent.Boot, T.at(9, 0))
        assertEquals(Phase.CHARGING, tr.state.phase)
        assertEquals(1L, tr.state.bootCount)
    }

    @Test
    fun bootWithUnknownLevel_landsMonitoring() {
        val sc = Scenario(T.state(level = -1), T.at(9, 0))
        val tr = sc.step(GuardEvent.Boot, T.at(9, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
        assertNull(tr.state.nextDue)
    }

    @Test
    fun bootWithOldAlert_usesSettleDelayNotLastAlert() {
        val sc = Scenario(T.state(level = 5, lastAlertAt = T.at(8, 30)), T.at(9, 0))
        val tr = sc.step(GuardEvent.Boot, T.at(9, 0))
        assertEquals(Phase.COOLDOWN, tr.state.phase)
        assertEquals(T.at(9, 1), tr.state.nextDueAt)
    }

    @Test
    fun serviceDestroyOnlyLogsWithoutStateChange() {
        val sc = Scenario(T.state(level = 3), T.at(21, 0))
        val tr = sc.step(GuardEvent.ServiceDestroy, T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
        assertTrue(T.hasLog(tr.effects, "SERVICE_DESTROY"))
        assertFalse(tr.effects.any { it is GuardEffect.UpdateNotification })
    }

    @Test
    fun userEnableFromDisabled_landsByPosition() {
        val sc = Scenario(GuardState.initial(Settings(guardEnabled = false)), T.at(21, 0))
        val tr = sc.step(GuardEvent.UserEnable, T.at(21, 0))
        assertEquals(Phase.MONITORING, tr.state.phase)
        assertTrue(tr.state.settings.guardEnabled)
    }

    @Test
    fun userDisableDuringAlert_stopsAudio() {
        val alerting = T.state(level = 3, phase = Phase.ALERTING, lastAlertAt = T.at(21, 0)).copy(tier = Tier.T5)
        val sc = Scenario(alerting, T.at(21, 0, 2))
        val tr = sc.step(GuardEvent.UserDisable, T.at(21, 0, 2))
        assertEquals(Phase.DISABLED, tr.state.phase)
        assertTrue(tr.effects.contains(GuardEffect.StopAudio))
        assertFalse(tr.state.settings.guardEnabled)
    }

    @Test
    fun initialStateFollowsGuardFlag() {
        assertEquals(Phase.MONITORING, GuardState.initial().phase)
        assertEquals(Phase.DISABLED, GuardState.initial(Settings(guardEnabled = false)).phase)
    }

    @Test
    fun levelUnavailableWhileAlertingKeepsCountBelowLimit() {
        val alerting = T.state(level = 3, phase = Phase.ALERTING, lastAlertAt = T.at(21, 0)).copy(tier = Tier.T5)
        val sc = Scenario(alerting, T.at(21, 0, 1))
        val tr = sc.step(GuardEvent.LevelUnavailable, T.at(21, 0, 1))
        assertEquals(Phase.ALERTING, tr.state.phase)
        assertEquals(1, tr.state.consecutiveLevelFailures)
        assertTrue(tr.state.degradeReasons.isEmpty())
    }

    @Test
    fun audioFailureBelowLimitOnlyCounts() {
        val sc = Scenario(T.state(level = 3), T.at(21, 0))
        val tr = sc.step(GuardEvent.AudioFailed(null), T.at(21, 0))
        assertEquals(1, tr.state.audioFailureCount)
        assertFalse(tr.state.degradeReasons.contains(DegradeReason.AUDIO_FAILED))
    }

    @Test
    fun cooldownEntryWithoutQuietAhead_hasNoBoundaryAlarm() {
        val sc = Scenario(T.state(level = 19, settings = Settings(quietEnabled = false)), T.at(21, 0))
        sc.step(GuardEvent.BatteryChanged(19, false), T.at(21, 0))
        val finished = sc.step(GuardEvent.AlertFinished(Tier.T30), T.at(21, 0, 4))
        assertEquals(Phase.COOLDOWN, finished.state.phase)
        assertNull(finished.state.boundaryAlarm)
    }
}