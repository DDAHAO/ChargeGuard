package com.chargeguard.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 06 文档 §2 字号令牌（P6 契约第 1 条）：
 * 大数字 64sp(tabular) / 页面标题 24sp·600 / 设置项 17sp / 状态句 17sp·500 / 辅助 13sp。
 * 字重仅 400、500、600。
 *
 * M3 角色映射：
 * - [displayLarge] 电量数字（tabular，避免跳动）；
 * - [titleLarge] 页面标题；
 * - [bodyLarge] 设置项（400）；
 * - [labelLarge] 状态句与按钮文案（500）；
 * - [bodyMedium] 只读信息行；
 * - [labelSmall] 辅助文字（13sp）。
 */
internal val ChargeGuardTypography = Typography(
    displayLarge = TextStyle(
        fontSize = 64.sp,
        lineHeight = 68.sp,
        fontWeight = FontWeight.Normal,
        fontFeatureSettings = "tnum"
    ),
    titleLarge = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold
    ),
    titleMedium = TextStyle(
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium
    ),
    bodyLarge = TextStyle(
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal
    )
)

/**
 * 字号放大到该比例时，横向排布的控件改上下布局（06 §6：200% 不截断）。
 * 首页设置入口同用此阈值：≥150% 时退回纯图标，避免窄屏横向溢出。
 */
internal const val STACKED_FONT_SCALE = 1.5f