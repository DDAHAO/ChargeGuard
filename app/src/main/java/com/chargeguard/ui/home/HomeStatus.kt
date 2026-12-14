package com.chargeguard.ui.home

import com.chargeguard.domain.format.GuardFormat
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Phase
import java.time.ZoneId

/**
 * 首页状态句映射（06 文档 §3 S1 表格），与常驻通知共用同一份状态判定口径，
 * 保证 AC-U06「首页与通知状态一致」。
 *
 * 纯 Kotlin（无 `android.*`），映射结果由 UI 层取 `strings.xml` 文案。
 */
enum class HomeStatusKind {
    MONITORING,
    NEXT_REMINDER,
    ALERTING,
    DEFERRED,
    SOON,
    CHARGING,
    DISABLED,
    FAULT,
    READING
}

data class HomeStatus(
    val kind: HomeStatusKind,
    /** 下次提醒 / 免打扰至的 `HH:mm`，其余为 null */
    val clock: String? = null
)

/**
 * 与 [com.chargeguard.service.NotificationMapper] 同序判定：
 * 电量未知 → READING；DEFERRED 分「仍等静默结束」与「即将提醒」两种。
 */
object HomeStatusMapper {

    fun of(state: GuardState, zone: ZoneId): HomeStatus {
        if (state.level < 0) return HomeStatus(HomeStatusKind.READING)
        val kind = when (state.phase) {
            Phase.MONITORING -> HomeStatusKind.MONITORING
            Phase.COOLDOWN -> HomeStatusKind.NEXT_REMINDER
            Phase.ALERTING -> HomeStatusKind.ALERTING
            Phase.DEFERRED -> if (state.awaitingQuietEnd) HomeStatusKind.DEFERRED else HomeStatusKind.SOON
            Phase.CHARGING -> HomeStatusKind.CHARGING
            Phase.DISABLED -> HomeStatusKind.DISABLED
            Phase.FAULT -> HomeStatusKind.FAULT
        }
        val clock = when (kind) {
            HomeStatusKind.NEXT_REMINDER, HomeStatusKind.DEFERRED ->
                state.nextDueAt?.let { GuardFormat.clockText(it, zone) }
            else -> null
        }
        return HomeStatus(kind, clock)
    }
}