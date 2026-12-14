package com.chargeguard.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.chargeguard.app.AppGraph
import com.chargeguard.app.ChargeGuardApp
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.platform.AlarmPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 前台服务（04 文档 §4、12 文档 P2）：只做 Android 绑定。
 * 业务判断全在 [GuardRuntime]；本类负责 startForeground、广播订阅、生命周期。
 */
class GuardService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var graph: AppGraph

    override fun onCreate() {
        super.onCreate()
        graph = (application as ChargeGuardApp).graph
        // P3.1：进程被杀导致 3 秒音量恢复未执行时，服务启动兜底校正（D-09 修正）。
        // P6 契约：VolumeRestoreJournal 的同步写盘（runBlocking(IO)）只能在后台线程调用，
        // 因此这条路径整体放到 IO 协程里，不占主线程。
        scope.launch(Dispatchers.IO) { graph.volumeRestoreOnStart.recover() }
        graph.batterySource.start()
        scope.launch {
            graph.batterySource.events().collect { event ->
                graph.runtime.onBatterySnapshot(event.snapshot)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // P6 契约第 3 条：startForeground 必须先于任何设置读取（ColdStart 固定顺序，L2 有断言）
        val coldStart = ColdStart(startForeground = ::startForegroundSafely, readSettings = graph::startSettings)
        if (!coldStart.run()) {
            // 系统不允许启动前台服务（后台启动限制）：不留在后台空转，交给 START_STICKY 等下次时机
            stopSelf()
            return START_STICKY
        }
        val reason = when {
            intent == null -> StartReason.SERVICE_RESTART
            intent.getBooleanExtra(EXTRA_BOOT, false) -> StartReason.BOOT
            else -> StartReason.SERVICE_START
        }
        // 撤销权限会停止进程。重开时先按当前能力落位，再重排闹钟。
        graph.runtime.start(reason, canExact = graph.alarmScheduler.canScheduleExactAlarms())
        // 闹钟冷启动：**先落位（上面的 start）再 dispatch AlarmDue**，顺序反了会用空状态算下一次
        intent?.getStringExtra(EXTRA_ALARM_KIND)
            ?.let { name -> runCatching { AlarmKind.valueOf(name) }.getOrNull() }
            ?.let { kind -> graph.runtime.onAlarmDue(kind) }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 不 stopSelf：拒绝被划掉任务卡顺带杀掉（04 文档 §4）
        graph.log("TASK_REMOVED", null)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        // onDestroy 只记日志，状态迁移由 ServiceDestroy 事件表达（R-SD-1）
        graph.log("SERVICE_DESTROY_ONLY_LOG", null)
        graph.runtime.onServiceDestroy()
        graph.runtime.stop()
        graph.batterySource.stop()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely(): Boolean {
        val view = NotificationMapper.map(graph.runtime.state.value, graph.clock.zone())
        val notification = graph.notifications.build(view)
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(FOREGROUND_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(FOREGROUND_ID, notification)
            }
            true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                graph.log("FGS_START_DENIED", e.message)
                false
            } else {
                throw e
            }
        }
    }

    companion object {
        const val EXTRA_BOOT = "com.chargeguard.extra.BOOT"

        /** 冷启动闹钟类型（[com.chargeguard.platform.AlarmPlan.EXTRA_ALARM_KIND] 的值） */
        const val EXTRA_ALARM_KIND = AlarmPlan.EXTRA_ALARM_KIND
        const val FOREGROUND_ID = 1001
    }
}
