package com.chargeguard.ui.theme

import androidx.compose.ui.unit.dp

// 06 文档 §2：间距 4 / 8 / 12 / 16 / 24 / 32，页面水平边距 24
object Dimens {
    val space4 = 4.dp
    val space8 = 8.dp
    val space12 = 12.dp
    val space16 = 16.dp
    val space24 = 24.dp
    val space32 = 32.dp

    val pageHorizontal = 24.dp

    val cardRadius = 24.dp
    val buttonRadius = 16.dp

    /** 电量环直径 220dp、环宽 12dp（06 §3 S1、P6 契约） */
    val ringDiameter = 220.dp
    val ringStroke = 12.dp

    /** 环上阈值刻度线宽（06 §3 S1；2dp 才在 12dp 环宽上看得清） */
    val ringNotch = 2.dp

    /** 1dp hairline 描边 */
    val hairline = 1.dp

    /** 触控目标下限 48dp（06 §6） */
    val touchTarget = 48.dp

    /** 滑块在 48dp 基础上再外扩 ±8dp（P6 契约无障碍第 2 条） */
    val sliderTouchHeight = 64.dp

    /** 只读信息行行高（06 §3 S2：不可点的行不做成 48dp 可点击行的样子） */
    val infoRowHeight = 36.dp

    /** 设置图标上的通知权限红点 */
    val badgeDot = 8.dp
}