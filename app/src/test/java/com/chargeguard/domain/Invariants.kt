package com.chargeguard.domain

import com.chargeguard.domain.model.GuardEffect
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.policy.QuietHoursPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * INV-1…INV-10 的独立断言器（03 文档 §5）。
 * 每次 reduce 后都必须调用 [assertTransition]，不允许只在个别用例里断言。
 */
object Invariants {

    fun assertTransition(
        previous: GuardState,
        next: GuardState,
        effects: List<GuardEffect>,
        now: Instant,
        zone: ZoneId
    ) {
        assertState(next, effects, now, zone)
        inv8(previous, next, effects)
    }

    fun assertState(state: GuardState, effects: List<GuardEffect>, now: Instant, zone: ZoneId) {
        inv1(state)
        inv2(state, effects)
        inv3(state, effects)
        inv4(state, effects)
        inv5(state, now)
        inv6(state, now, zone)
        inv7(effects)
        inv9(state, now, zone)
        inv10(state, effects, now, zone)
    }

    /** INV-1：ALERTING 时必有 tier != null 且 level <= threshold */
    private fun inv1(state: GuardState) {
        if (state.phase != Phase.ALERTING) return
        val tier = state.tier
        assertNotNull("INV-1 违反：ALERTING 但 tier 为空", tier)
        assertTrue("INV-1 违反：ALERTING 但电量未知", state.level >= 0)
        assertTrue("INV-1 违反：ALERTING 但电量高于阈值", state.level <= state.settings.threshold)
    }

    /** INV-2：提醒通道（1001）与边界通道（1002）各至多一个，且状态里的闹钟走对应 requestCode */
    private fun inv2(state: GuardState, effects: List<GuardEffect>) {
        val scheduled = effects.filterIsInstance<GuardEffect.ScheduleAlarm>()
        val remindAhead = scheduled.count { it.kind.requestCode == REMIND_CODE }
        val boundaryAhead = scheduled.count { it.kind.requestCode == BOUNDARY_CODE }
        assertTrue("INV-2 违反：一次转移排了多个提醒闹钟", remindAhead <= 1)
        assertTrue("INV-2 违反：一次转移排了多个边界闹钟", boundaryAhead <= 1)
        val due = state.nextDue
        if (due != null) {
            assertEquals("INV-2 违反：提醒闹钟 requestCode 不是 1001", REMIND_CODE, due.kind.requestCode)
        }
        val boundary = state.boundaryAlarm
        if (boundary != null) {
            assertEquals("INV-2 违反：边界闹钟 requestCode 不是 1002", BOUNDARY_CODE, boundary.kind.requestCode)
        }
    }

    /** INV-3：CHARGING / DISABLED / FAULT 时 nextDueAt == null 且无闹钟 */
    private fun inv3(state: GuardState, effects: List<GuardEffect>) {
        if (!isNoAlarmPhase(state.phase)) return
        assertNull("INV-3 违反：${state.phase} 仍有 nextDueAt", state.nextDue)
        assertNull("INV-3 违反：${state.phase} 仍有边界闹钟", state.boundaryAlarm)
        assertFalse("INV-3 违反：${state.phase} 仍在排闹钟", effects.any { it is GuardEffect.ScheduleAlarm })
    }

    /** INV-4：DEFERRED 时绝不播报 */
    private fun inv4(state: GuardState, effects: List<GuardEffect>) {
        if (state.phase != Phase.DEFERRED) return
        assertFalse("INV-4 违反：DEFERRED 时出现 PlayPrompt", effects.any { it is GuardEffect.PlayPrompt })
    }

    /** INV-5：提醒节奏状态（COOLDOWN）的 nextDueAt - now ∈ (0, 31min] */
    private fun inv5(state: GuardState, now: Instant) {
        if (state.phase != Phase.COOLDOWN) return
        val due = state.nextDue
        assertNotNull("INV-5 违反：COOLDOWN 无 nextDueAt", due)
        val delta = Duration.between(now, due!!.at)
        assertTrue("INV-5 违反：nextDueAt 不晚于 now", delta.toMillis() > 0)
        assertTrue("INV-5 违反：nextDueAt 超过 31 分钟", delta.toMillis() <= THIRTY_ONE_MINUTES)
    }

    /** INV-6：免打扰期间所有闹钟落在 quietEnd 之后，且不落在静默区间内 */
    private fun inv6(state: GuardState, now: Instant, zone: ZoneId) {
        if (!QuietHoursPolicy.inQuiet(now, state.settings, zone)) return
        val due = state.nextDue ?: return
        val quietEnd = QuietHoursPolicy.quietEndAt(now, state.settings, zone)
        assertFalse("INV-6 违反：免打扰期间的闹钟早于 quietEnd", due.at.isBefore(quietEnd))
        assertFalse("INV-6 违反：免打扰期间的闹钟落在静默区间内", QuietHoursPolicy.inQuiet(due.at, state.settings, zone))
        assertNull("INV-6 违反：免打扰期间仍挂着安静开始的边界闹钟", state.boundaryAlarm)
    }

    /** INV-7：播报不重叠（一次转移最多一个 PlayPrompt） */
    private fun inv7(effects: List<GuardEffect>) {
        assertTrue("INV-7 违反：一次转移出现多个 PlayPrompt", effects.count { it is GuardEffect.PlayPrompt } <= 1)
    }

    /** INV-8：每次状态变化都产生 UpdateNotification */
    private fun inv8(previous: GuardState, next: GuardState, effects: List<GuardEffect>) {
        if (next == previous) return
        assertTrue(
            "INV-8 违反：状态从 ${previous.phase} 变为 ${next.phase} 却没有 UpdateNotification",
            effects.any { it is GuardEffect.UpdateNotification }
        )
    }

    /** INV-9：DEFERRED 必有闹钟，到期时刻 = quietEndAt 或「静默结束后 60 秒」，且不落在静默区间内 */
    private fun inv9(state: GuardState, now: Instant, zone: ZoneId) {
        if (state.phase != Phase.DEFERRED) return
        val due = state.nextDue
        val quietUntil = state.quietUntil
        assertNotNull("INV-9 违反：DEFERRED 无闹钟", due)
        assertNotNull("INV-9 违反：DEFERRED 无 quietUntil", quietUntil)
        val at = due!!.at
        val quiet = quietUntil!!
        val settleAt = quiet.plusSeconds(QUIET_SETTLE_SECONDS)
        assertTrue(
            "INV-9 违反：DEFERRED 到期时刻既不是 quietEnd 也不是 quietEnd+60s（at=$at quiet=$quiet）",
            at == quiet || at == settleAt
        )
        assertFalse("INV-9 违反：DEFERRED 的闹钟落在静默区间内", QuietHoursPolicy.inQuiet(at, state.settings, zone))
        assertTrue("INV-9 违反：DEFERRED 的闹钟必须晚于当前时刻", at.isAfter(now))
    }

    /** INV-10：任何 PlayPrompt 的播报窗口 [now, now+8s] 与静默区间不相交 */
    private fun inv10(state: GuardState, effects: List<GuardEffect>, now: Instant, zone: ZoneId) {
        if (effects.none { it is GuardEffect.PlayPrompt }) return
        val windowEnd = now.plusSeconds(ALERT_WINDOW_SECONDS)
        assertFalse(
            "INV-10 违反：播报窗口起点落在静默区间",
            QuietHoursPolicy.inQuiet(now, state.settings, zone)
        )
        assertFalse(
            "INV-10 违反：播报窗口终点落在静默区间",
            QuietHoursPolicy.inQuiet(windowEnd, state.settings, zone)
        )
    }

    private fun isNoAlarmPhase(phase: Phase): Boolean =
        phase == Phase.CHARGING || phase == Phase.DISABLED || phase == Phase.FAULT

    private const val REMIND_CODE = 1001
    private const val BOUNDARY_CODE = 1002
    private const val ALERT_WINDOW_SECONDS = 8L
    private const val QUIET_SETTLE_SECONDS = 60L
    private const val THIRTY_ONE_MINUTES = 31L * 60L * 1000L
}