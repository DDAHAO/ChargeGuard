package com.chargeguard.platform

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.Tier

/**
 * 闹钟选型与 PendingIntent 口径（12 文档 P4 契约第 1、2 条）：零 `android.*`，JVM 全分支可测。
 *
 * 口径：T30/T10 → `setExactAndAllowWhileIdle`；T5 → `setAlarmClock`（Doze 下精确闹钟有 9 分钟上限，
 * 满足不了 5 分钟档，D-15）；`canExact == false` → 全部降级 `setAndAllowWhileIdle` 并记 `EXACT_ALARM_DENIED`。
 */
enum class AlarmApi {
    /** `setExactAndAllowWhileIdle(RTC_WAKEUP)` */
    EXACT_WHILE_IDLE,

    /** `setAlarmClock(AlarmClockInfo)`：状态栏出现闹钟图标，触发后必须显式 cancel */
    ALARM_CLOCK,

    /** `setAndAllowWhileIdle(RTC_WAKEUP)`：无精确闹钟权限时的降级路径 */
    INEXACT_WHILE_IDLE
}

object AlarmPlan {

    /** 闹钟 PendingIntent 的固定 action（cancel 是否生效取决于 `Intent.filterEquals`） */
    const val ACTION_REMIND: String = "com.chargeguard.action.ALARM.REMIND"
    const val ACTION_QUIET_START: String = "com.chargeguard.action.ALARM.QUIET_START"

    /** 闹钟 Intent 里只放这一个 extra（kind），其余字段保持常量以保证 filterEquals 稳定 */
    const val EXTRA_ALARM_KIND: String = "com.chargeguard.extra.ALARM_KIND"

    /** `setAlarmClock` 的 showIntent 请求码（与两个闹钟通道 1001/1002 区分） */
    const val SHOW_INTENT_REQUEST_CODE: Int = 1003

    /** 触发时刻至少留 1 秒，避免「到期重算 → 立即再次触发」形成循环 */
    const val MIN_TRIGGER_DELAY_MILLIS: Long = 1_000L

    /** 降级原因标记（日志/台账用词，落库映射见 [degradeReasonOf]） */
    const val CODE_EXACT_ALARM_DENIED: String = "EXACT_ALARM_DENIED"

    /** 选型纯函数：先看权限，再看档位（T5 最紧急走 alarm clock） */
    fun chooseApi(tier: Tier?, canExact: Boolean): AlarmApi = when {
        !canExact -> AlarmApi.INEXACT_WHILE_IDLE
        tier == Tier.T5 -> AlarmApi.ALARM_CLOCK
        else -> AlarmApi.EXACT_WHILE_IDLE
    }

    /** requestCode ↔ 固定 action：REMIND / QUIET_END 共用 1001，QUIET_START 独占 1002 */
    fun actionOf(kind: AlarmKind): String = when (kind) {
        AlarmKind.REMIND, AlarmKind.QUIET_END -> ACTION_REMIND
        AlarmKind.QUIET_START -> ACTION_QUIET_START
    }

    /** 只有 ALARM_CLOCK 需要 showIntent（点击状态栏闹钟图标回到首页） */
    fun needsShowIntent(api: AlarmApi): Boolean = api == AlarmApi.ALARM_CLOCK

    /** 实际提交给 AlarmManager 的触发时刻（不早于 now + 1 秒） */
    fun triggerAtMillis(atMillis: Long, nowMillis: Long): Long =
        maxOf(atMillis, nowMillis + MIN_TRIGGER_DELAY_MILLIS)

    /** 无精确闹钟权限时返回降级码，供日志与通知降级提示使用 */
    fun degradeCode(canExact: Boolean): String? = if (canExact) null else CODE_EXACT_ALARM_DENIED
}