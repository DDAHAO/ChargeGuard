package com.chargeguard.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.chargeguard.app.ChargeGuardApp

/**
 * 时间 / 时区 / 精确闹钟权限变化（12 文档 P4 契约第 3、4 条）。
 *
 * - `TIME_SET`：闹钟时刻依赖时间，必须全部重排；并补发一个 `Tick` 让 Engine 重判静默归属；
 * - `TIMEZONE_CHANGED`：`LocalTime → Instant` 依赖时区，先重算 DEFERRED/边界时间再重排（P8）。
 * - `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 仅在授权时发送。复查权限后重排闹钟；
 *   服务未运行时，利用该系统广播允许的前台服务启动路径恢复守护。
 * - 服务未运行时忽略时间广播，等下次服务启动统一校正。
 *
 * `exported=false`：只接收系统广播，不接受外部应用伪造。
 */
class SystemChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val graph = (context.applicationContext as? ChargeGuardApp)?.graph ?: return
        if (intent.action == ACTION_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
            if (!graph.alarmScheduler.canScheduleExactAlarms()) return
            if (graph.runtime.isActive) {
                graph.runtime.onExactAlarmPermissionChanged(canExact = true)
            } else {
                graph.serviceLauncher.start(fromBoot = false)
            }
            return
        }

        if (!graph.runtime.isActive) return
        when (intent.action) {
            // 时区变更：先按新时区重算 DEFERRED/边界时间，再补 Tick 重判静默归属（P8 契约第 6 条）
            Intent.ACTION_TIMEZONE_CHANGED -> graph.runtime.onTimeZoneChanged()
            Intent.ACTION_TIME_CHANGED -> graph.runtime.reconcileAlarms(emitTick = true)
            else -> Unit
        }
    }

    companion object {
        /** 系统常量在 API 31 才有；字符串保持一致，低版本设备收不到该广播 */
        const val ACTION_EXACT_ALARM_PERMISSION_STATE_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }
}
