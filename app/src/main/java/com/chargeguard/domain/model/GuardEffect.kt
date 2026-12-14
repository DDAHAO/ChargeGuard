package com.chargeguard.domain.model

import java.time.Instant

/**
 * 副作用（02 文档 §3）。
 * [CancelAlarm] 需带 [AlarmKind] 才能定位 requestCode（P1 偏差，02 文档记为 data object）。
 */
sealed interface GuardEffect {
    data class ScheduleAlarm(val at: Instant, val kind: AlarmKind) : GuardEffect
    data class CancelAlarm(val kind: AlarmKind) : GuardEffect
    data class PlayPrompt(val tier: Tier) : GuardEffect
    data object StopAudio : GuardEffect
    data object UpdateNotification : GuardEffect
    data class Log(val code: String, val detail: String? = null) : GuardEffect
}

/** reduce 的返回：新状态 + 本次要执行的副作用 */
data class Transition(val state: GuardState, val effects: List<GuardEffect>)