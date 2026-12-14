package com.chargeguard.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 06 文档 §2 的警示色与 hairline 不属于 M3 语义色角色，单独放进这组令牌。
 * 深浅两套由 [ChargeGuardTheme] 按系统设置切换（D-10：不提供手动切换）。
 */
@Immutable
data class ChargeGuardPalette(
    val card: Color,
    val hairline: Color,
    val track: Color,
    val accent: Color,
    val warningT30: Color,
    val warningT10: Color,
    val warningT5: Color,
    val neutral: Color
)

internal val LightPalette = ChargeGuardPalette(
    card = LightCard,
    hairline = LightHairline,
    track = LightTrack,
    accent = LightAccent,
    warningT30 = LightWarningT30,
    warningT10 = LightWarningT10,
    warningT5 = LightWarningT5,
    neutral = LightTextSecondary
)

internal val DarkPalette = ChargeGuardPalette(
    card = DarkCard,
    hairline = DarkHairline,
    track = DarkTrack,
    accent = DarkAccent,
    warningT30 = DarkWarningT30,
    warningT10 = DarkWarningT10,
    warningT5 = DarkWarningT5,
    neutral = DarkTextSecondary
)

internal val LocalChargeGuardPalette = staticCompositionLocalOf { LightPalette }

/** 系统「移除动画」时全部动效关闭（含 crossfade、spring、脉动） */
internal val LocalMotionEnabled = staticCompositionLocalOf { true }

/** 06 文档 §2 动效参数（P6 契约第 1 条、P6 裁决第 3 条：环进度用 tween） */
object Motion {
    /** 环进度 300ms tween（FastOutSlowInEasing） */
    const val RING_TWEEN_MS: Int = 300

    /** 状态句切换 200ms crossfade */
    const val STATUS_FADE_MS: Int = 200

    /** 播报中环脉动 1.2s 循环，仅 ALERTING */
    const val PULSE_PERIOD_MS: Int = 1200
}