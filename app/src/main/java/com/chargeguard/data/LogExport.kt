package com.chargeguard.data

import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 日志导出与脱敏（P8 契约第 4 条、08 §5）。
 *
 * 导出内容**只有** `ts`（导出为 `HH:mm:ss`）/`code`/`level`/`detail` 四项；
 * 机型与系统版本只在诊断页展示，绝不进入导出文本。
 *
 * 导出前统一过 [redact]：IP、手机号、IMEI/序列号形态串、路径中的用户名一律替换为标记。
 * 这是最后一道防线——即使某条 detail 意外带上了这类串，也不会被复制出去。
 */
object LogExport {

    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    /** 单行：`HH:mm:ss  CODE  level  detail`（纯 ASCII 结构，避免把中文写进数据层） */
    fun line(entry: EventLog.Entry, zone: ZoneId): String = buildString {
        append(TIME.format(entry.at.atZone(zone)))
        append("  ").append(entry.code)
        append("  ").append(entry.level.wire)
        val detail = entry.detail?.takeIf { it.isNotBlank() }
        if (detail != null) append("  ").append(redact(detail))
    }

    /** 整段导出文本（每行一条，环形缓冲的最旧在前） */
    fun format(entries: List<EventLog.Entry>, zone: ZoneId): String =
        entries.joinToString(separator = "\n") { line(it, zone) }

    fun redact(text: String): String {
        var result = text
        result = IPV4.replace(result, REDACTED_IP)
        result = IPV6.replace(result, REDACTED_IP)
        result = WINDOWS_USER_PATH.replace(result, REDACTED_PATH)
        result = POSIX_USER_PATH.replace(result, REDACTED_PATH)
        result = PHONE.replace(result, REDACTED_PHONE)
        result = SERIAL.replace(result, REDACTED_SERIAL)
        return result
    }

    private const val REDACTED_IP = "[ip]"
    private const val REDACTED_PATH = "/[user]"
    private const val REDACTED_PHONE = "[phone]"
    private const val REDACTED_SERIAL = "[serial]"

    private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

    /** 至少 3 个冒号才算 IPv6，避免把 `HH:mm:ss` 这类时间误伤 */
    private val IPV6 = Regex("""\b(?:[0-9a-fA-F]{1,4}:){3,7}[0-9a-fA-F]{0,4}\b""")

    private val WINDOWS_USER_PATH = Regex("""[A-Za-z]:\\Users\\[^\\\s]+""")

    private val POSIX_USER_PATH = Regex("""(?:/Users|/home)/[^/\s]+""")

    /** 中国大陆手机号形态（11 位、1[3-9] 开头） */
    private val PHONE = Regex("""\b1[3-9]\d{9}\b""")

    /** IMEI / 序列号形态（14–16 位连续数字） */
    private val SERIAL = Regex("""\b\d{14,16}\b""")
}