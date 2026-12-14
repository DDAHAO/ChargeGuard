package com.chargeguard.domain.model

import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * 电量档位（03 文档 §3）：T5 最紧急，序号越小越紧急。
 * ceilingLevel 仅用于公式自证，实际判定见 TierPolicy。
 */
enum class Tier(val ceilingLevel: Int, val interval: Duration) {
    T5(ceilingLevel = 5, interval = 5.minutes),
    T10(ceilingLevel = 10, interval = 15.minutes),
    T30(ceilingLevel = 30, interval = 30.minutes);

    fun moreUrgentThan(other: Tier): Boolean = ordinal < other.ordinal
}

/**
 * 闹钟种类与 requestCode 固定映射（P1 裁定 AL-1）：
 * REMIND / QUIET_END 走提醒通道 1001，QUIET_START 走边界通道 1002，靠 requestCode 保证 INV-2 互不覆盖。
 */
enum class AlarmKind(val requestCode: Int) {
    REMIND(GuardConstants.REMIND_REQUEST_CODE),
    QUIET_END(GuardConstants.REMIND_REQUEST_CODE),
    QUIET_START(GuardConstants.QUIET_BOUNDARY_REQUEST_CODE)
}

/** 已排定的闹钟（时刻 + 种类成对出现，避免 nextDueAt/nextDueKind 半空状态） */
data class PendingAlarm(val at: Instant, val kind: AlarmKind)

/** 降级原因标记：附着在任意状态上，不改变状态机走向（03 文档 §1） */
enum class DegradeReason {
    EXACT_ALARM_UNAVAILABLE,
    NOTIFICATIONS_DISABLED,
    OEM_UNRESTRICTED_MISSING,
    LEVEL_UNREADABLE,
    AUDIO_FAILED
}