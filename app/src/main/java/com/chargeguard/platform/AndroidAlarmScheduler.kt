package com.chargeguard.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.Tier
import com.chargeguard.service.AlarmPort
import com.chargeguard.service.AlarmReceiver
import com.chargeguard.ui.MainActivity
import java.time.Instant

/**
 * AlarmManager 实现（12 文档 P4 契约第 1、2 条）：只做 Android 绑定，选型在 [AlarmPlan]。
 *
 * - 每次 set 前先 cancel 同 requestCode（INV-2，显式 cancel 再 set，不是覆盖）；
 * - requestCode 1001（REMIND / QUIET_END）/ 1002（QUIET_START），各自固定 action，
 *   Intent 里只放 kind extra，保证 `Intent.filterEquals` 稳定、cancel 能命中；
 * - 统一 `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`；
 * - T5 走 `setAlarmClock`，showIntent 指向 MainActivity，触发后由 AlarmReceiver 显式 cancel 防图标残留；
 * - 无精确闹钟权限时全部降级 `setAndAllowWhileIdle` 并记 `EXACT_ALARM_DENIED`。
 */
class AndroidAlarmScheduler(
    private val context: Context,
    private val log: (code: String, detail: String?) -> Unit,
    private val alarmManager: AlarmManager? = context.getSystemService(AlarmManager::class.java)
) : AlarmPort {

    override fun schedule(at: Instant, kind: AlarmKind, tier: Tier?) {
        val manager = alarmManager ?: return
        // 显式 cancel 再 set：保证 INV-2「任一时刻每档只有一个闹钟」
        cancel(kind)
        val canExact = canScheduleExactAlarms()
        val api = AlarmPlan.chooseApi(tier, canExact)
        AlarmPlan.degradeCode(canExact)?.let { log(it, kind.name) }
        val pending = broadcastPendingIntent(kind)
        val triggerAt = AlarmPlan.triggerAtMillis(at.toEpochMilli(), System.currentTimeMillis())
        try {
            when (api) {
                AlarmApi.EXACT_WHILE_IDLE ->
                    manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                AlarmApi.ALARM_CLOCK ->
                    manager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent()), pending)
                AlarmApi.INEXACT_WHILE_IDLE ->
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
            log("ALARM_SET", "${kind.name}/${api.name}/requestCode=${kind.requestCode}")
        } catch (e: SecurityException) {
            // 进程仍运行且精确调用被拒时，尝试不精确调度。
            log(AlarmPlan.CODE_EXACT_ALARM_DENIED, "security:${e.message}")
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    override fun cancel(kind: AlarmKind) {
        alarmManager?.cancel(broadcastPendingIntent(kind))
    }

    override fun cancelAll() {
        cancel(AlarmKind.REMIND)
        cancel(AlarmKind.QUIET_END)
        cancel(AlarmKind.QUIET_START)
    }

    /** 精确闹钟权限检测（API 31+ 可被用户/系统收回；26–30 默认允许） */
    fun canScheduleExactAlarms(): Boolean =
        if (Build.VERSION.SDK_INT >= 31) {
            alarmManager?.canScheduleExactAlarms() ?: false
        } else {
            true
        }

    private fun broadcastPendingIntent(kind: AlarmKind): PendingIntent {
        val intent = Intent(AlarmPlan.actionOf(kind))
            .setClass(context, AlarmReceiver::class.java)
            .putExtra(AlarmPlan.EXTRA_ALARM_KIND, kind.name)
        return PendingIntent.getBroadcast(
            context,
            kind.requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun showIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            AlarmPlan.SHOW_INTENT_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_IMMUTABLE
        )
    }
}
