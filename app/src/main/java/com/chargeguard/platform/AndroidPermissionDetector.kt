package com.chargeguard.platform

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat

/**
 * 真实权限检测（P7 契约第 1 条；07 §2）：
 * - 通知：`NotificationManagerCompat.areNotificationsEnabled()`；
 * - 精确闹钟：API ≥31 用 `AlarmManager.canScheduleExactAlarms()`，以下恒 true；
 * - 电池优化：`PowerManager.isIgnoringBatteryOptimizations(packageName)`；
 * - 自启动/省电策略：无公开 API，恒 `MANUAL`。
 *
 * 每项都经 [PermissionProbe.toState] 包 try/catch：ROM 拒绝查询或抛异常 → MANUAL，不崩。
 */
class AndroidPermissionDetector(private val context: Context) {

    fun snapshot(): PermissionSnapshot = PermissionSnapshot.of(
        mapOf(
            PermItem.NOTIFICATION to PermissionProbe.toState { notificationsEnabled() },
            PermItem.EXACT_ALARM to PermissionProbe.toState { canScheduleExactAlarms() },
            PermItem.BATTERY to PermissionProbe.toState { ignoresBatteryOptimizations() },
            PermItem.AUTOSTART to PermissionProbe.oemState(),
            PermItem.POWER to PermissionProbe.oemState()
        )
    )

    fun notificationsEnabled(): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun canScheduleExactAlarms(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = context.getSystemService(AlarmManager::class.java)
            ?: throw IllegalStateException("AlarmManager unavailable")
        return manager.canScheduleExactAlarms()
    }

    private fun ignoresBatteryOptimizations(): Boolean {
        val power = context.getSystemService(PowerManager::class.java)
            ?: throw IllegalStateException("PowerManager unavailable")
        return power.isIgnoringBatteryOptimizations(context.packageName)
    }
}