package com.chargeguard.platform

import android.app.NotificationManager
import android.content.Context
import android.os.Build

enum class AlarmDndStatus { ALLOWED, BLOCKED, CHECK_SETTINGS }

/** 只读系统勿扰状态，供试听和设置页提示。 */
fun readAlarmDndStatus(context: Context): AlarmDndStatus {
    val manager = context.getSystemService(NotificationManager::class.java)
        ?: return AlarmDndStatus.ALLOWED
    val filter = runCatching { manager.currentInterruptionFilter }
        .getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)

    return when (filter) {
        NotificationManager.INTERRUPTION_FILTER_NONE -> AlarmDndStatus.BLOCKED
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> {
            // Android 8 的优先模式默认允许闹钟。Android 10 起，自动规则可覆盖默认策略。
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return AlarmDndStatus.ALLOWED
            val policy = runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> manager.consolidatedNotificationPolicy
                    Build.VERSION.SDK_INT == Build.VERSION_CODES.P -> manager.notificationPolicy
                    else -> null
                }
            }.getOrNull() ?: return AlarmDndStatus.CHECK_SETTINGS
            if ((policy.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS) != 0) {
                AlarmDndStatus.ALLOWED
            } else {
                AlarmDndStatus.BLOCKED
            }
        }
        else -> AlarmDndStatus.ALLOWED
    }
}
