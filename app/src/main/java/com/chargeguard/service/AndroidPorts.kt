package com.chargeguard.service

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.chargeguard.domain.model.Tier
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 系统时钟（Instant + elapsedRealtime 双口径，节拍一律用 elapsedRealtime） */
class SystemRuntimeClock : RuntimeClock {
    override fun now(): Instant = Instant.now()
    override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

/** 进程内协程定时器：可测、可取消（P2 调度桩，P4 换 AlarmManager） */
class CoroutineRuntimeScheduler(private val scope: CoroutineScope) : RuntimeScheduler {
    override fun schedule(delayMillis: Long, action: () -> Unit): Cancellable {
        val job = scope.launch {
            delay(delayMillis)
            action()
        }
        return object : Cancellable {
            override fun cancel() {
                job.cancel()
            }
        }
    }
}

/** BootReceiver 的落点：只调 startForegroundService，不在 receiver 里读电量 */
class ContextGuardServiceStarter(context: Context) : GuardServiceStarter {
    private val launcher = GuardServiceLauncher(context)

    override fun startGuardService() = launcher.start(fromBoot = true)
}

/**
 * 服务启动的唯一落点（只调 `startForegroundService`，不在启动瞬间读电量）：
 * - 开机/升级广播 → `fromBoot = true`（60 秒稳定延时）；
 * - 用户重新打开应用或系统授予精确闹钟权限 → `fromBoot = false`（15 秒稳定延时）。
 * 系统拒绝后台启动时只记日志，不循环重试（08 §2 FGS 行、AC-R11）。
 */
class GuardServiceLauncher(
    private val context: Context,
    private val log: (code: String, detail: String?) -> Unit = { _, _ -> }
) {
    fun start(fromBoot: Boolean) {
        val intent = Intent(context, GuardService::class.java)
        if (fromBoot) intent.putExtra(GuardService.EXTRA_BOOT, true)
        try {
            context.startForegroundService(intent)
        } catch (e: Exception) {
            log("FGS_START_ATTEMPT_FAILED", e.message)
        }
    }
}
