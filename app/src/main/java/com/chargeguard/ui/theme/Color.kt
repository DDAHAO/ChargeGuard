package com.chargeguard.ui.theme

import androidx.compose.ui.graphics.Color

// 06 文档 §2 设计令牌（P6 契约第 1 条：逐值落地，不许自由发挥）

// ---------------------------------------------------------------- 浅色
internal val LightBackground = Color(0xFFFAFAF8)
internal val LightCard = Color(0xFFFFFFFF)
internal val LightText = Color(0xFF1A1A1A)
internal val LightTextSecondary = Color(0xFF6B6B6B)
internal val LightAccent = Color(0xFF2E7D5B)
internal val LightWarningT30 = Color(0xFFB45309)
internal val LightWarningT10 = Color(0xFFC2410C)
internal val LightWarningT5 = Color(0xFFB3261E)

/** 1dp hairline 描边（12% 黑；原 8% 在弱光下几乎不可辨） */
internal val LightHairline = Color(0x1F000000)

/** 电量环空槽（16% 黑；与 hairline 拆开——环的剩余部分要能被看见，卡片描边只需暗示边界） */
internal val LightTrack = Color(0x29000000)

// ---------------------------------------------------------------- 深色
internal val DarkBackground = Color(0xFF0E0F10)
internal val DarkCard = Color(0xFF1A1B1D)
internal val DarkText = Color(0xFFF2F2F2)
internal val DarkTextSecondary = Color(0xFF9A9A9A)
internal val DarkAccent = Color(0xFF63C79A)

/** 深色警示三色是定死的（P6 契约给定），不由浅色自动推导 */
internal val DarkWarningT30 = Color(0xFFF0B27A)
internal val DarkWarningT10 = Color(0xFFF08A5D)
internal val DarkWarningT5 = Color(0xFFFF8A80)

/** 1dp hairline 描边（12% 白） */
internal val DarkHairline = Color(0x1FFFFFFF)

/** 电量环空槽（16% 白） */
internal val DarkTrack = Color(0x29FFFFFF)