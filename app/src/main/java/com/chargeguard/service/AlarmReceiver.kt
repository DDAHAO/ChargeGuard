package com.chargeguard.service

import android.app.ForegroundServiceStartNotAllowedException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.chargeguard.app.ChargeGuardApp
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.platform.AlarmPlan

/**
 * 闹钟触发（12 文档 P4 契约第 2 条）：最容易被漏掉的冷启动路径。
 *
 * 1. 无论哪条路径，先显式 cancel 自己：`setAlarmClock` 触发后状态栏图标可能残留；
 * 2. runtime 存活（常驻前台服务的常态）→ 直接 dispatch `AlarmDue`（内部先读一次电量）；
 * 3. runtime 不存在（进程被系统杀）→ `startForegroundService` 带 kind extra，由服务先落位再 dispatch；
 * 4. 后台启动被拒（`ForegroundServiceStartNotAllowedException`）只记日志，不崩溃。
 *
 * 本类不读电量：电量读取统一在 [GuardRuntime.onAlarmDue] / 服务落位里，保证顺序一致。
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val kind = intent.getStringExtra(AlarmPlan.EXTRA_ALARM_KIND)
            ?.let { name -> runCatching { AlarmKind.valueOf(name) }.getOrNull() }
            ?: return
        val app = context.applicationContext as? ChargeGuardApp ?: return
        val graph = app.graph
        graph.alarmScheduler.cancel(kind)

        if (graph.runtime.isActive) {
            graph.runtime.onAlarmDue(kind)
            return
        }

        val serviceIntent = Intent(context, GuardService::class.java)
            .putExtra(GuardService.EXTRA_ALARM_KIND, kind.name)
        try {
            context.startForegroundService(serviceIntent)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                // 后台启动限制：不崩溃、不重试；常驻通知仍在，用户下次打开 App 会重新排闹钟
                graph.log("FGS_START_DENIED", "alarm:${e.message}")
            } else {
                throw e
            }
        }
    }
}