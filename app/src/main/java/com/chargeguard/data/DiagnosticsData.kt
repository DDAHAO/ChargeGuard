package com.chargeguard.data

import com.chargeguard.domain.format.GuardFormat
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.domain.model.Tier
import java.time.Instant
import java.time.ZoneId

/**
 * 诊断页数据快照（P8 契约第 3 条；06 §3 S4）。
 *
 * 纯数据 + 纯格式化：四项只读（运行时长 / 最近 20 条事件 / 降级原因 / 闹钟档位与下次时间）
 * 加底部系统信息。空值一律为 `null`，由 UI 渲染 `—`，**不放假数据**。
 *
 * [systemInfo] 只用于页面展示；`LogExport` 不接收它，导出文本不含机型/系统版本。
 */
data class DiagnosticsSnapshot(
    /** null = 服务未运行（页面显示「需手动打开」） */
    val uptimeMillis: Long?,
    /** 已格式化的最近 20 条事件行（时间 / 事件码 / 电量，电量在 detail 的 `lv=` 里） */
    val events: List<String>,
    val degradeReasons: Set<DegradeReason>,
    val alarmTier: Tier?,
    val nextDueAt: Instant?,
    val boundaryAt: Instant?,
    /** 仅页面展示：`Android 15 · Pixel 8` */
    val systemInfo: String
) {
    val hasEvents: Boolean get() = events.isNotEmpty()
}

object DiagnosticsFormat {

    /** 运行时长拆分（页面按 时/分、分/秒、秒 三档文案渲染） */
    data class Uptime(val hours: Long, val minutes: Long, val seconds: Long)

    fun uptime(millis: Long): Uptime {
        val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
        return Uptime(
            hours = totalSeconds / 3600L,
            minutes = (totalSeconds % 3600L) / 60L,
            seconds = totalSeconds % 60L
        )
    }

    /** `HH:mm`；无时刻返回 null（UI 渲染 `—`） */
    fun clock(at: Instant?, zone: ZoneId): String? = at?.let { GuardFormat.clockText(it, zone) }

    /** 最近 [limit] 条事件（环形缓冲按时间正序，取末尾） */
    fun eventLines(entries: List<EventLog.Entry>, zone: ZoneId, limit: Int = 20): List<String> =
        entries.takeLast(limit).map { LogExport.line(it, zone) }
}