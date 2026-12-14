package com.chargeguard.domain.policy

import com.chargeguard.domain.model.Settings
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.Duration

/**
 * 免打扰判定（03 文档 §3）：一律用 [LocalTime] 比较，时区由调用方经 zone 参数注入。
 * 起止相同视为关闭（D-06、E15）。
 */
object QuietHoursPolicy {
    fun enabled(settings: Settings): Boolean = settings.quietEnabled && settings.quietStart != settings.quietEnd

    fun inQuiet(now: Instant, settings: Settings, zone: ZoneId): Boolean {
        if (!enabled(settings)) return false
        return inRange(now.atZone(zone).toLocalTime(), settings.quietStart, settings.quietEnd)
    }

    /** 从 now 起向后第一个等于 quietEnd 的时刻；免打扰关闭时返回 now（表示"无需等待"） */
    fun quietEndAt(now: Instant, settings: Settings, zone: ZoneId): Instant {
        if (!enabled(settings)) return now
        val zoned = now.atZone(zone)
        val candidate = zoned.with(settings.quietEnd).toInstant()
        return if (candidate.isAfter(now)) candidate else zoned.plusDays(1).with(settings.quietEnd).toInstant()
    }

    /** 从 now 起向后第一个等于 quietStart 的时刻；免打扰关闭时返回 null */
    fun nextQuietStart(now: Instant, settings: Settings, zone: ZoneId): Instant? {
        if (!enabled(settings)) return null
        val zoned = now.atZone(zone)
        val candidate = zoned.with(settings.quietStart).toInstant()
        return if (candidate.isAfter(now)) candidate else zoned.plusDays(1).with(settings.quietStart).toInstant()
    }

    /** [now, now+window] 是否与静默区间相交（INV-10 播报窗口守卫，03 文档 4.1） */
    fun intersectsQuiet(now: Instant, window: Duration, settings: Settings, zone: ZoneId): Boolean {
        if (!enabled(settings)) return false
        return inQuiet(now, settings, zone) || inQuiet(now.plusSeconds(window.inWholeSeconds), settings, zone)
    }

    /** 跨午夜与非跨午夜两种区间的归属规则 */
    private fun inRange(time: LocalTime, start: LocalTime, end: LocalTime): Boolean =
        if (start.isBefore(end)) {
            !time.isBefore(start) && time.isBefore(end)
        } else {
            !time.isBefore(start) || time.isBefore(end)
        }
}