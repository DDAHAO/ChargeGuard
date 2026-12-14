package com.chargeguard.domain.format

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 时间与电量格式化纯函数（02 文档 §2）。
 * 不含任何中文字面量：文案由 UI 层 strings.xml 拼接（02 文档 §7「文案集中」）。
 */
object GuardFormat {
    const val UNKNOWN_LEVEL: String = "--"

    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun levelText(level: Int): String = if (level < 0) UNKNOWN_LEVEL else "$level%"

    fun clockText(at: Instant, zone: ZoneId): String = CLOCK.format(at.atZone(zone))
}