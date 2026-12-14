package com.chargeguard.domain.model

import java.time.Instant

/**
 * 状态机状态（02 文档 §4 + P1 裁定）。
 *
 * 相对 02 文档的补充（P1 偏差，已记入 docs/progress.md）：
 * - settings：纯函数需要阈值/免打扰/音量上下文，只能随状态传入；
 * - nextDue/boundaryAlarm 用 [PendingAlarm] 成对表达，避免「时刻有、种类无」的半空状态；
 * - consecutiveLevelFailures / audioFailureCount / degradeReasons / bootCount / lastAlertAt 为后续阶段预留并已在 P1 生效。
 */
data class GuardState(
    val phase: Phase = Phase.DISABLED,
    val settings: Settings = Settings(),
    val level: Int = GuardConstants.LEVEL_UNKNOWN,
    val plugged: Boolean = false,
    val tier: Tier? = null,
    val nextDue: PendingAlarm? = null,
    val boundaryAlarm: PendingAlarm? = null,
    val lastAlertAt: Instant? = null,
    val quietUntil: Instant? = null,
    val degradeReasons: Set<DegradeReason> = emptySet(),
    val bootCount: Long = 0L,
    val consecutiveLevelFailures: Int = 0,
    val audioFailureCount: Int = 0
) {
    /** 下次提醒时刻（无待发闹钟时为 null） */
    val nextDueAt: Instant? get() = nextDue?.at

    /** 下次提醒种类 */
    val nextDueKind: AlarmKind? get() = nextDue?.kind

    /** DEFERRED 且闹钟仍指向 quietEndAt 本身（区别于「静默结束后 60 秒」延时窗） */
    val awaitingQuietEnd: Boolean get() = phase == Phase.DEFERRED && nextDueAt == quietUntil

    companion object {
        /** 初始状态：按守护开关落到 MONITORING 或 DISABLED */
        fun initial(settings: Settings = Settings()): GuardState = GuardState(
            phase = if (settings.guardEnabled) Phase.MONITORING else Phase.DISABLED,
            settings = settings
        )
    }
}