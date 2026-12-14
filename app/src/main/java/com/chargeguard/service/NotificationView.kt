package com.chargeguard.service

import com.chargeguard.domain.format.GuardFormat
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Phase
import java.time.ZoneId

/**
 * 通知内容（纯数据，不含 Android 依赖、不含中文字面量）：
 * Android 层 [Notifications] 按 [NotifBody] 取 strings.xml 文案，因此本映射可在 JVM 上直接断言。
 */
enum class NotifBody {
    READING,
    MONITORING,
    COOLDOWN,
    ALERTING,
    DEFERRED,
    SOON,
    CHARGING,
    DISABLED,
    FAULT
}

data class NotificationView(
    val body: NotifBody,
    /** 电量原值，-1 表示未知（文案层按 %d%% 渲染） */
    val level: Int,
    /** 免打扰至 / 下次提醒的 HH:mm；不需要时为 null */
    val clockText: String?,
    /** 降级原因含「精确闹钟不可用」时追加「提醒可能延迟」 */
    val degraded: Boolean
)

/** 六态映射（06 文档 §3 状态句 + §5 通知文案），降级追加见 07 文档 §5 */
object NotificationMapper {

    fun map(state: GuardState, zone: ZoneId): NotificationView {
        val degraded = DegradeReason.EXACT_ALARM_UNAVAILABLE in state.degradeReasons
        if (state.level < 0) {
            return NotificationView(NotifBody.READING, state.level, null, degraded)
        }
        val body = when (state.phase) {
            Phase.MONITORING -> NotifBody.MONITORING
            Phase.COOLDOWN -> NotifBody.COOLDOWN
            Phase.ALERTING -> NotifBody.ALERTING
            // DEFERRED 分两种：仍等静默结束（免打扰至 HH:mm）/ 已进入静默结束后的 60 秒稳定延时（即将提醒）
            Phase.DEFERRED -> if (state.awaitingQuietEnd) NotifBody.DEFERRED else NotifBody.SOON
            Phase.CHARGING -> NotifBody.CHARGING
            Phase.DISABLED -> NotifBody.DISABLED
            Phase.FAULT -> NotifBody.FAULT
        }
        val clockText = when (body) {
            NotifBody.COOLDOWN, NotifBody.DEFERRED -> state.nextDueAt?.let { GuardFormat.clockText(it, zone) }
            else -> null
        }
        return NotificationView(body, state.level, clockText, degraded)
    }
}