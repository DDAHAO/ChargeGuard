package com.chargeguard.service

import com.chargeguard.domain.model.GuardConstants
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.policy.NextDueCalculator
import com.chargeguard.domain.policy.QuietHoursPolicy
import java.time.Instant
import java.time.ZoneId

/**
 * 时间异常修复（P8 契约第 6 条）：**纯 Kotlin，不改 Engine**，由 [GuardRuntime] 在 Tick / 时区广播时调用。
 *
 * - 回拨（`now < lastAlertAt`）：重置 `lastAlertAt = now`、`nextDue = now + interval`，不连播；
 * - 时区变更：`LocalTime → Instant` 依赖时区，DEFERRED 的 `quietUntil/nextDue` 与边界闹钟按新时区重算。
 *
 * 只读纯字段，不做任何 I/O 或播报。
 */
object TimeReconcile {

    /** @return 修复后的状态；未发生回拨时返回 null（调用方据此跳过日志与重排） */
    fun onRollback(state: GuardState, now: Instant, zone: ZoneId): GuardState? {
        val last = state.lastAlertAt ?: return null
        if (!now.isBefore(last)) return null
        val base = state.copy(lastAlertAt = now)
        return when (state.phase) {
            // 静默中：quietEndAt 由 LocalTime 推出，回拨后必须按新 now 重算（INV-9）
            Phase.DEFERRED -> if (state.awaitingQuietEnd) {
                val pending = NextDueCalculator.quietEnd(now, state.settings, zone)
                base.copy(nextDue = pending, quietUntil = pending.at, boundaryAlarm = null)
            } else {
                base.copy(nextDue = nextDueAfter(base, now))
            }
            // 冷却中：下次到期 = now + interval；边界闹钟同样依赖时区，一并重算
            Phase.COOLDOWN -> {
                val due = nextDueAfter(base, now)
                base.copy(
                    nextDue = due,
                    boundaryAlarm = due?.let { NextDueCalculator.boundaryFor(now, it, state.settings, zone) }
                )
            }
            else -> base
        }
    }

    /** 时区变更后的时间字段重算；无依赖时区的字段则原样返回 */
    fun onZoneChanged(state: GuardState, now: Instant, zone: ZoneId): GuardState {
        if (state.phase == Phase.DEFERRED) return recomputeDeferred(state, now, zone)
        val due = state.nextDue ?: return state
        return state.copy(boundaryAlarm = NextDueCalculator.boundaryFor(now, due, state.settings, zone))
    }

    /**
     * DEFERRED 的时区重算（P8.1 补丁 2，含 SOON 窗口）：
     *
     * - 等待静默结束（`awaitingQuietEnd`）：到期 = 新时区的 `quietEndAt`；
     * - SOON 窗口（静默结束 + 60 秒）：按新时区重算后的到期时刻，用 INV-10 校验播报窗口
     *   `[at, at+8s]` 是否与静默相交；越界（落在静默、窗口跨入静默或已过期）则改排到新 `quietEndAt`，
     *   否则保留原到期时刻。
     *
     * 改排后 `nextDue == quietUntil`，回到「等待静默结束」形态：此时若仍在静默，Tick 会保持该状态，
     * 不会在夜里出声。
     */
    private fun recomputeDeferred(state: GuardState, now: Instant, zone: ZoneId): GuardState {
        val quietEnd = NextDueCalculator.quietEnd(now, state.settings, zone)
        if (state.awaitingQuietEnd) {
            return state.copy(nextDue = quietEnd, quietUntil = quietEnd.at, boundaryAlarm = null)
        }
        val due = state.nextDue
        val outOfBounds = due == null ||
            !due.at.isAfter(now) ||
            QuietHoursPolicy.intersectsQuiet(due.at, GuardConstants.ALERT_WINDOW, state.settings, zone)
        return if (outOfBounds) {
            state.copy(nextDue = quietEnd, quietUntil = quietEnd.at, boundaryAlarm = null)
        } else {
            // DEFERRED 不挂边界闹钟；到期仍有效则保留
            state.copy(boundaryAlarm = null)
        }
    }

    private fun nextDueAfter(state: GuardState, now: Instant): PendingAlarm? {
        val tier = state.tier ?: return null
        val current = state.nextDue ?: return null
        return PendingAlarm(now.plusSeconds(tier.interval.inWholeSeconds), current.kind)
    }
}