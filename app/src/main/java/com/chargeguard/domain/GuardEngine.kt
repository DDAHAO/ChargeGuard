package com.chargeguard.domain

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.domain.model.EventType
import com.chargeguard.domain.model.GuardConstants
import com.chargeguard.domain.model.GuardEffect
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.domain.model.Transition
import com.chargeguard.domain.model.advance
import com.chargeguard.domain.policy.NextDueCalculator
import com.chargeguard.domain.policy.QuietHoursPolicy
import com.chargeguard.domain.policy.TierPolicy
import java.time.Instant
import java.time.ZoneId
import kotlin.time.Duration

/**
 * 纯逻辑内核（02 文档 §3、03 文档全章）。
 * 时间与时区一律入参：domain 内禁止访问系统时钟（见 tools/check-domain-purity.sh）。
 */
interface GuardEngine {
    fun reduce(state: GuardState, event: GuardEvent, now: Instant, zone: ZoneId): Transition
}

class PureGuardEngine : GuardEngine {

    override fun reduce(state: GuardState, event: GuardEvent, now: Instant, zone: ZoneId): Transition =
        when (event.type) {
            EventType.BOOT -> landByPosition(
                state,
                state.copy(bootCount = state.bootCount + 1),
                now, zone, GuardConstants.BOOT_SETTLE, log("BOOT")
            )
            EventType.SERVICE_START -> landByPosition(state, state, now, zone, GuardConstants.SERVICE_SETTLE, log("SERVICE_START"))
            EventType.SERVICE_DESTROY -> emit(state, state, log("SERVICE_DESTROY"))
            EventType.USER_ENABLE -> landByPosition(
                state,
                state.copy(settings = state.settings.copy(guardEnabled = true)),
                now, zone, null, log("USER_ENABLE")
            )
            EventType.USER_DISABLE -> enterDisabled(
                state,
                state.copy(settings = state.settings.copy(guardEnabled = false)),
                stopAudio(state, "USER_DISABLE")
            )
            EventType.BATTERY_CHANGED -> batteryChanged(state, event as GuardEvent.BatteryChanged, now, zone)
            EventType.POWER_CONNECTED -> powerConnected(state)
            EventType.POWER_DISCONNECTED -> powerDisconnected(state, now, zone)
            EventType.ALARM_DUE -> alarmDue(state, (event as GuardEvent.AlarmDue).kind, now, zone)
            EventType.ALERT_FINISHED -> alertFinished(state, (event as GuardEvent.AlertFinished).tier, now, zone)
            EventType.TICK -> tick(state, now, zone)
            EventType.SETTINGS_CHANGED -> settingsChanged(state, (event as GuardEvent.SettingsChanged).settings, now, zone)
            EventType.QUIET_ENTER -> quietEnter(state, now, zone)
            EventType.QUIET_EXIT -> quietExit(state, now, zone)
            EventType.LEVEL_UNAVAILABLE -> levelUnavailable(state)
            EventType.AUDIO_FAILED -> audioFailed(state, (event as GuardEvent.AudioFailed).reason)
        }

    // ---------------------------------------------------------------- 事件处理

    /** 电量变化（03 文档 §4：plugged > inQuiet > 档位） */
    private fun batteryChanged(state: GuardState, event: GuardEvent.BatteryChanged, now: Instant, zone: ZoneId): Transition {
        val base = state.copy(level = event.level, plugged = event.plugged, consecutiveLevelFailures = 0)
        return when (base.phase) {
            Phase.DISABLED -> evaluatePosition(state, base, now, zone, log("BATTERY"))
            Phase.FAULT -> if (event.level < 0) {
                emit(state, base, log("FAULT_LEVEL_STILL_UNKNOWN"))
            } else {
                landByPosition(state, base, now, zone, null, log("FAULT_RECOVERED"))
            }
            Phase.CHARGING -> if (event.plugged) {
                enterCharging(state, base, log("BATTERY_CHARGING"))
            } else {
                unpluggedEvaluate(state, base, now, zone)
            }
            Phase.MONITORING, Phase.DEFERRED, Phase.COOLDOWN, Phase.ALERTING ->
                evaluatePosition(state, base, now, zone, log("BATTERY"))
        }
    }

    /** 插电：止声、取消闹钟、转 CHARGING（E8） */
    private fun powerConnected(state: GuardState): Transition {
        val base = state.copy(plugged = true)
        return if (base.phase == Phase.FAULT) {
            emit(state, base, stopAudio(state, "POWER_ON"))
        } else {
            enterCharging(state, base, stopAudio(state, "POWER_ON"))
        }
    }

    /** 拔电：按冷却规则重判（E10/E11） */
    private fun powerDisconnected(state: GuardState, now: Instant, zone: ZoneId): Transition {
        val base = state.copy(plugged = false)
        if (!base.settings.guardEnabled) return enterDisabled(state, base, log("POWER_OFF_OFF"))
        if (base.level < 0) return enterMonitoring(state, base, log("POWER_OFF_UNKNOWN"))
        return unpluggedEvaluate(state, base, now, zone)
    }

    /** 低电但刚从充电/未知落位：距上次播报 ≥5 分钟立即播，否则按冷却排下一次 */
    private fun unpluggedEvaluate(previous: GuardState, base: GuardState, now: Instant, zone: ZoneId): Transition {
        if (!base.settings.guardEnabled) return enterDisabled(previous, base, log("UNPLUG_OFF"))
        val tier = TierPolicy.tierFor(base.level, base.settings.threshold)
        if (tier == null) return enterMonitoring(previous, base, log("UNPLUG_HIGH"))
        if (QuietHoursPolicy.inQuiet(now, base.settings, zone)) {
            return enterDeferred(previous, base, tier, now, zone, log("UNPLUG_QUIET"))
        }
        val due = cooldownDueFrom(base, tier, now)
        return if (due.isAfter(now)) {
            enterCooldown(previous, base, tier, PendingAlarm(due, AlarmKind.REMIND), now, zone, log("UNPLUG_COOLDOWN"))
        } else {
            startAlert(previous, base, tier, now, zone, log("UNPLUG_ALERT"))
        }
    }

    /** 冷却到期时刻：距上次播报不足 5 分钟则取 lastAlertAt + interval（R-B2） */
    private fun cooldownDueFrom(base: GuardState, tier: Tier, now: Instant): Instant {
        val last = base.lastAlertAt
        if (last == null) return now
        val gapMillis = java.time.Duration.between(last, now).toMillis()
        return if (gapMillis < GuardConstants.RECENT_ALERT_GAP.inWholeMilliseconds) {
            last.advance(tier.interval)
        } else {
            now
        }
    }

    private fun alarmDue(state: GuardState, kind: AlarmKind, now: Instant, zone: ZoneId): Transition = when (kind) {
        AlarmKind.QUIET_START -> quietEnter(state, now, zone)
        AlarmKind.REMIND, AlarmKind.QUIET_END -> remindDue(state, now, zone)
    }

    /** 提醒闹钟到期（E3、E7、E18、E21） */
    private fun remindDue(state: GuardState, now: Instant, zone: ZoneId): Transition {
        if (state.phase == Phase.DISABLED) return enterDisabled(state, state, log("ALARM_IGNORED"))
        if (state.plugged) return enterCharging(state, state, log("ALARM_PLUGGED"))
        val tier = TierPolicy.tierFor(state.level, state.settings.threshold)
        if (tier == null) return enterMonitoring(state, state, log("ALARM_LEVEL_OK"))
        if (QuietHoursPolicy.inQuiet(now, state.settings, zone)) {
            return enterDeferred(state, state, tier, now, zone, log("ALARM_QUIET"))
        }
        return startAlert(state, state, tier, now, zone, log("ALERT_START"))
    }

    /** 播报结束（03 文档 §4：排下一次或转 CHARGING） */
    private fun alertFinished(state: GuardState, finishedTier: Tier, now: Instant, zone: ZoneId): Transition {
        if (state.phase != Phase.ALERTING) return emit(state, state, log("ALERT_FINISH_IGNORED_${finishedTier.name}"))
        if (state.plugged) return enterCharging(state, state, log("ALERT_FINISH_CHARGING"))
        val tier = TierPolicy.tierFor(state.level, state.settings.threshold)
        if (tier == null) return enterMonitoring(state, state, log("ALERT_FINISH_LEVEL_OK"))
        if (QuietHoursPolicy.inQuiet(now, state.settings, zone)) {
            return enterDeferred(state, state, tier, now, zone, log("ALERT_FINISH_QUIET"))
        }
        return enterCooldown(state, state, tier, NextDueCalculator.afterAlert(now, tier), now, zone, log("ALERT_FINISH"))
    }

    /** 节拍：只处理静默边界漂移，其余不动（03 文档 4.1 的兜底） */
    private fun tick(state: GuardState, now: Instant, zone: ZoneId): Transition {
        val quiet = QuietHoursPolicy.inQuiet(now, state.settings, zone)
        if (quiet) {
            return when (state.phase) {
                Phase.MONITORING, Phase.COOLDOWN, Phase.ALERTING -> quietEnter(state, now, zone)
                Phase.DEFERRED, Phase.DISABLED, Phase.CHARGING, Phase.FAULT -> emit(state, state, log("TICK"))
            }
        }
        return if (state.awaitingQuietEnd) quietExit(state, now, zone) else emit(state, state, log("TICK"))
    }

    /** 设置变更：先 normalize，再按「阈值变严立即播报」重判（E13/E14） */
    private fun settingsChanged(state: GuardState, incoming: Settings, now: Instant, zone: ZoneId): Transition {
        val base = state.copy(settings = incoming.normalized())
        val extra = log("SETTINGS_CHANGED")
        if (!base.settings.guardEnabled) return enterDisabled(state, base, extra)
        if (base.phase == Phase.DISABLED || base.phase == Phase.FAULT) {
            return landByPosition(state, base, now, zone, null, extra)
        }
        if (base.plugged) return enterCharging(state, base, extra)
        val tier = TierPolicy.tierFor(base.level, base.settings.threshold)
        if (tier == null) return enterMonitoring(state, base, extra)
        if (QuietHoursPolicy.inQuiet(now, base.settings, zone)) return enterDeferred(state, base, tier, now, zone, extra)
        if (base.phase == Phase.ALERTING) return emit(state, base.copy(tier = tier), extra)
        return escalateOrCooldown(state, base, tier, now, zone, extra)
    }

    /** 进入静默（E5：播报中即刻止声） */
    private fun quietEnter(state: GuardState, now: Instant, zone: ZoneId): Transition {
        if (!QuietHoursPolicy.inQuiet(now, state.settings, zone)) {
            return evaluatePosition(state, state, now, zone, log("QUIET_ENTER_MISS"))
        }
        if (!state.settings.guardEnabled) return enterDisabled(state, state, log("QUIET_ENTER_OFF"))
        if (state.phase == Phase.CHARGING) return enterCharging(state, state, log("QUIET_ENTER_CHARGING"))
        if (state.phase == Phase.FAULT) return emit(state, state, log("QUIET_ENTER_FAULT"))
        val tier = TierPolicy.tierFor(state.level, state.settings.threshold)
        if (tier == null) return enterMonitoring(state, state, log("QUIET_ENTER_LEVEL_OK"))
        return if (state.phase == Phase.ALERTING) {
            enterDeferred(state, state, tier, now, zone, listOf(GuardEffect.StopAudio, GuardEffect.Log("QUIET_ENTER")))
        } else {
            enterDeferred(state, state, tier, now, zone, log("QUIET_ENTER"))
        }
    }

    /** 静默结束：低电且未充电 → 60 秒稳定延时后排一次（E7/E21） */
    private fun quietExit(state: GuardState, now: Instant, zone: ZoneId): Transition {
        // 事件可能早到/迟到：仍在静默内则按「进入静默」处理，绝不排落在静默区间的闹钟（INV-6）
        if (QuietHoursPolicy.inQuiet(now, state.settings, zone)) return quietEnter(state, now, zone)
        if (!state.settings.guardEnabled) return enterDisabled(state, state, log("QUIET_EXIT_OFF"))
        if (state.plugged) return enterCharging(state, state, log("QUIET_EXIT_CHARGING"))
        if (state.phase != Phase.DEFERRED) return emit(state, state, log("QUIET_EXIT_IGNORED"))
        val tier = TierPolicy.tierFor(state.level, state.settings.threshold)
        if (tier == null) return enterMonitoring(state, state, log("QUIET_EXIT_LEVEL_OK"))
        return enterDeferredAfterQuiet(state, tier, now, log("QUIET_EXIT_SETTLE"))
    }

    /** 电量连续读不到：满 5 次进 FAULT，恢复由 BatteryChanged 回落到对应状态（E17） */
    private fun levelUnavailable(state: GuardState): Transition {
        val count = state.consecutiveLevelFailures + 1
        val base = state.copy(consecutiveLevelFailures = count)
        if (count >= GuardConstants.LEVEL_FAILURE_LIMIT) {
            return enterFault(
                state, base, DegradeReason.LEVEL_UNREADABLE,
                listOf(GuardEffect.Log("FAULT_ENTER", "level_unavailable"))
            )
        }
        return emit(state, base, listOf(GuardEffect.Log("LEVEL_UNAVAILABLE", count.toString())))
    }

    /** 音频失败：计数满 2 次进 FAULT（AU-1、E22） */
    private fun audioFailed(state: GuardState, reason: String?): Transition {
        val count = state.audioFailureCount + 1
        val base = state.copy(audioFailureCount = count)
        if (count >= GuardConstants.AUDIO_FAILURE_LIMIT) {
            return enterFault(
                state, base, DegradeReason.AUDIO_FAILED,
                listOf(GuardEffect.Log("FAULT_ENTER", "audio_failed"))
            )
        }
        return emit(state, base, listOf(GuardEffect.Log("AUDIO_FAILED", reason)))
    }

    // ---------------------------------------------------------------- 落位与通用路径

    /** 重启 / 进程重建 / 开启守护 / FAULT 恢复的统一落位；settle 非空表示「稳定延时后播一次」（R-B1） */
    private fun landByPosition(
        previous: GuardState,
        base: GuardState,
        now: Instant,
        zone: ZoneId,
        settle: Duration?,
        extra: List<GuardEffect>
    ): Transition {
        if (!base.settings.guardEnabled) return enterDisabled(previous, base, extra)
        if (base.plugged) return enterCharging(previous, base, extra)
        val tier = TierPolicy.tierFor(base.level, base.settings.threshold)
        if (tier == null) return enterMonitoring(previous, base, extra)
        if (QuietHoursPolicy.inQuiet(now, base.settings, zone)) return enterDeferred(previous, base, tier, now, zone, extra)
        if (settle == null) return startAlert(previous, base, tier, now, zone, extra)
        return enterCooldown(previous, base, tier, PendingAlarm(restartDueAt(base, tier, now, settle), AlarmKind.REMIND), now, zone, extra)
    }

    /** R-B1 的到期时刻；R-B2 命中时改取 lastAlertAt + interval */
    private fun restartDueAt(base: GuardState, tier: Tier, now: Instant, settle: Duration): Instant {
        val last = base.lastAlertAt
        if (last == null) return now.advance(settle)
        val gapMillis = java.time.Duration.between(last, now).toMillis()
        return if (gapMillis < GuardConstants.RECENT_ALERT_GAP.inWholeMilliseconds) {
            last.advance(tier.interval)
        } else {
            now.advance(settle)
        }
    }

    /** 低电判定主路径（MONITORING/DEFERRED/COOLDOWN/ALERTING 共用） */
    private fun evaluatePosition(previous: GuardState, base: GuardState, now: Instant, zone: ZoneId, extra: List<GuardEffect>): Transition {
        if (!base.settings.guardEnabled) return enterDisabled(previous, base, extra)
        // P9 2-07：插电止声不能只依赖 POWER_CONNECTED。BATTERY_CHANGED 可能先到，
        // 此时若只转 CHARGING 不停声，随后的 powerConnected 会因 phase 已离开 ALERTING
        // 而不再发 StopAudio，告警继续播完两遍（实测 6.95 s）。这里补齐同一不变量。
        if (base.plugged) {
            val stop = if (previous.phase == Phase.ALERTING) {
                listOf(GuardEffect.StopAudio, GuardEffect.Log("POWER_ON"))
            } else {
                emptyList()
            }
            return enterCharging(previous, base, extra + stop)
        }
        val tier = TierPolicy.tierFor(base.level, base.settings.threshold)
        if (tier == null) return enterMonitoring(previous, base, extra)
        if (QuietHoursPolicy.inQuiet(now, base.settings, zone)) return enterDeferred(previous, base, tier, now, zone, extra)
        return escalateOrCooldown(previous, base, tier, now, zone, extra)
    }

    /** 冷却中仅「档位更紧急」才立即播报（E4），同档或更缓和保持 nextDueAt（E2） */
    private fun escalateOrCooldown(previous: GuardState, base: GuardState, tier: Tier, now: Instant, zone: ZoneId, extra: List<GuardEffect>): Transition {
        if (base.phase != Phase.COOLDOWN) return startAlert(previous, base, tier, now, zone, extra)
        val current = base.tier
        if (current == null || tier.moreUrgentThan(current)) return startAlert(previous, base, tier, now, zone, extra)
        return enterCooldown(previous, base, tier, dueOrRecompute(base, tier, now, zone), now, zone, extra)
    }

    /** 保留仍有效的 nextDueAt（未来且不在静默内），否则按档位重算 */
    private fun dueOrRecompute(base: GuardState, tier: Tier, now: Instant, zone: ZoneId): PendingAlarm {
        val current = base.nextDue
        if (current != null && current.at.isAfter(now) && !QuietHoursPolicy.inQuiet(current.at, base.settings, zone)) return current
        return PendingAlarm(now.advance(tier.interval), AlarmKind.REMIND)
    }

    // ---------------------------------------------------------------- 状态装配

    /** 立即播报；8 秒窗口与静默相交则不播、转 DEFERRED（E19、INV-10） */
    private fun startAlert(previous: GuardState, base: GuardState, tier: Tier, now: Instant, zone: ZoneId, extra: List<GuardEffect>): Transition {
        if (QuietHoursPolicy.intersectsQuiet(now, GuardConstants.ALERT_WINDOW, base.settings, zone)) {
            return enterDeferred(previous, base, tier, now, zone, extra + GuardEffect.Log("ALERT_SKIPPED_QUIET"))
        }
        val audio = if (base.phase == Phase.ALERTING) listOf(GuardEffect.StopAudio) else emptyList()
        val alerting = base.copy(lastAlertAt = now, audioFailureCount = 0)
        return place(previous, alerting, Phase.ALERTING, tier, null, null, null, extra + audio + GuardEffect.PlayPrompt(tier))
    }

    private fun enterCooldown(previous: GuardState, base: GuardState, tier: Tier, pending: PendingAlarm, now: Instant, zone: ZoneId, extra: List<GuardEffect>): Transition {
        val boundary = NextDueCalculator.boundaryFor(now, pending, base.settings, zone)
        return place(previous, base, Phase.COOLDOWN, tier, pending, null, boundary, extra)
    }

    /** 进入 DEFERRED：闹钟指向 quietEndAt（INV-9 第一种） */
    private fun enterDeferred(previous: GuardState, base: GuardState, tier: Tier, now: Instant, zone: ZoneId, extra: List<GuardEffect>): Transition {
        val pending = NextDueCalculator.quietEnd(now, base.settings, zone)
        return place(previous, base, Phase.DEFERRED, tier, pending, pending.at, null, extra)
    }

    /** 静默结束后的稳定延时（INV-9 第二种：quietEnd + 60 秒） */
    private fun enterDeferredAfterQuiet(previous: GuardState, tier: Tier, now: Instant, extra: List<GuardEffect>): Transition {
        val pending = NextDueCalculator.afterQuiet(now.advance(GuardConstants.QUIET_SETTLE))
        return place(previous, previous, Phase.DEFERRED, tier, pending, now, null, extra)
    }

    private fun enterMonitoring(previous: GuardState, base: GuardState, extra: List<GuardEffect>): Transition =
        place(previous, base, Phase.MONITORING, null, null, null, null, extra)

    private fun enterCharging(previous: GuardState, base: GuardState, extra: List<GuardEffect>): Transition =
        place(previous, base, Phase.CHARGING, null, null, null, null, extra)

    private fun enterDisabled(previous: GuardState, base: GuardState, extra: List<GuardEffect>): Transition =
        place(previous, base, Phase.DISABLED, null, null, null, null, extra)

    private fun enterFault(previous: GuardState, base: GuardState, reason: DegradeReason, extra: List<GuardEffect>): Transition =
        place(previous, base.copy(degradeReasons = base.degradeReasons + reason), Phase.FAULT, null, null, null, null, extra)

    // ---------------------------------------------------------------- 副作用装配

    private fun place(
        previous: GuardState,
        base: GuardState,
        phase: Phase,
        tier: Tier?,
        due: PendingAlarm?,
        quietUntil: Instant?,
        boundary: PendingAlarm?,
        extra: List<GuardEffect>
    ): Transition = emit(
        previous,
        base.copy(phase = phase, tier = tier, nextDue = due, boundaryAlarm = boundary, quietUntil = quietUntil),
        extra
    )

    /** 闹钟按 diff 下发：变了才 Cancel+Schedule，没变视为已排好 */
    private fun emit(previous: GuardState, next: GuardState, extra: List<GuardEffect>): Transition {
        val effects = ArrayList<GuardEffect>()
        val previousDue = previous.nextDue
        val nextDue = next.nextDue
        if (previousDue != nextDue) {
            if (previousDue != null) effects.add(GuardEffect.CancelAlarm(previousDue.kind))
            if (nextDue != null) effects.add(GuardEffect.ScheduleAlarm(nextDue.at, nextDue.kind))
        }
        val previousBoundary = previous.boundaryAlarm
        val nextBoundary = next.boundaryAlarm
        if (previousBoundary != nextBoundary) {
            if (previousBoundary != null) effects.add(GuardEffect.CancelAlarm(AlarmKind.QUIET_START))
            if (nextBoundary != null) effects.add(GuardEffect.ScheduleAlarm(nextBoundary.at, AlarmKind.QUIET_START))
        }
        effects.addAll(extra)
        if (next != previous) effects.add(GuardEffect.UpdateNotification)
        return Transition(next, effects)
    }

    private fun log(code: String): List<GuardEffect> = listOf(GuardEffect.Log(code))

    private fun stopAudio(state: GuardState, code: String): List<GuardEffect> =
        if (state.phase == Phase.ALERTING) {
            listOf(GuardEffect.StopAudio, GuardEffect.Log(code))
        } else {
            listOf(GuardEffect.Log(code))
        }
}