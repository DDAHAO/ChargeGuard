package com.chargeguard.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.chargeguard.R
import com.chargeguard.ui.MainActivity

/**
 * 常驻通知（04 文档 §4、06 文档 §3/§5）：
 * `IMPORTANCE_LOW` + 无声 + `ongoing` + `onlyAlertOnce` + `category=SERVICE`，点击回首页。
 * 全部文案取 `strings.xml`；同一秒内的多次状态变化由 [GuardRuntime] 合并成一次 [show]。
 */
class Notifications(private val context: Context) : NotificationPort {

    private val manager: NotificationManager? = context.getSystemService(NotificationManager::class.java)

    fun ensureChannel() {
        val notificationManager = manager ?: return
        if (notificationManager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        notificationManager.createNotificationChannel(channel)
    }

    fun build(view: NotificationView): Notification {
        // P3 起改用 NotificationCompat：`setSilent(true)` 由 AndroidX 提供（android.jar 的
        // Notification.Builder 无该方法）。渠道仍是 `IMPORTANCE_LOW` + 无声，双保险静默；
        // 渠道属性创建后不可改，因此 CHANNEL_ID 保持 P2 的 `guard_status` 不变。
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle(context.getString(R.string.notif_title))
            .setContentText(textOf(view))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentIntent())
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    override fun show(view: NotificationView) {
        manager?.notify(GuardService.FOREGROUND_ID, build(view))
    }

    private fun textOf(view: NotificationView): String {
        val clock = view.clockText ?: UNKNOWN_CLOCK
        val base = when (view.body) {
            NotifBody.READING -> context.getString(R.string.notif_reading)
            NotifBody.MONITORING -> context.getString(R.string.notif_monitoring, view.level)
            NotifBody.COOLDOWN -> context.getString(R.string.notif_cooldown, view.level, clock)
            NotifBody.ALERTING -> context.getString(R.string.notif_alerting, view.level)
            NotifBody.DEFERRED -> context.getString(R.string.notif_deferred, view.level, clock)
            NotifBody.SOON -> context.getString(R.string.notif_soon, view.level)
            NotifBody.CHARGING -> context.getString(R.string.notif_charging, view.level)
            NotifBody.DISABLED -> context.getString(R.string.notif_disabled)
            NotifBody.FAULT -> context.getString(R.string.notif_fault, view.level)
        }
        return if (view.degraded) base + SEPARATOR + context.getString(R.string.notif_degraded) else base
    }

    private fun contentIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        const val CHANNEL_ID = "guard_status"
        private const val UNKNOWN_CLOCK = "--"
        private const val SEPARATOR = " · "
    }
}