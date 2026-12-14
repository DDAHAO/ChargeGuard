package com.chargeguard.domain.policy

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import java.time.Instant
import java.time.ZoneId

/**
 * 下次到期时刻计算（03 文档 §3）。
 * 提醒节奏一律「播报结束 + 档位间隔」，只有 DEFERRED 用 quietEndAt 顺延（E20 走边界闹钟，不在此处顺延）。
 */
object NextDueCalculator {
    fun afterAlert(finishedAt: Instant, tier: Tier): PendingAlarm =
        PendingAlarm(finishedAt.plusSeconds(tier.interval.inWholeSeconds), AlarmKind.REMIND)

    fun afterQuiet(quietEndAt: Instant): PendingAlarm =
        PendingAlarm(quietEndAt, AlarmKind.QUIET_END)

    /** 进入 DEFERRED 时指向 quietEndAt 的闹钟（INV-9） */
    fun quietEnd(now: Instant, settings: Settings, zone: ZoneId): PendingAlarm =
        afterQuiet(QuietHoursPolicy.quietEndAt(now, settings, zone))

    /** 排下次提醒时，若静默开始早于到期时刻，额外排静默边界闹钟（03 文档 4.1、E20） */
    fun boundaryFor(now: Instant, pending: PendingAlarm, settings: Settings, zone: ZoneId): PendingAlarm? {
        val startAt = QuietHoursPolicy.nextQuietStart(now, settings, zone)
        if (startAt == null) return null
        return if (startAt.isBefore(pending.at)) PendingAlarm(startAt, AlarmKind.QUIET_START) else null
    }
}