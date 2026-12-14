package com.chargeguard.service

/**
 * 开机 / 升级广播的动作名（避免在纯逻辑里引用 android.content.Intent）
 */
object BootActions {
    const val BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED"
    const val MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED"
}

/** 启动服务的抽象（实现只允许 startForegroundService） */
fun interface GuardServiceStarter {
    fun startGuardService()
}

/**
 * 开机广播的唯一处理逻辑（纯 Kotlin，可 JVM 测）：
 * 只启动前台服务，绝不在 receiver 里读电量（12 文档 P2 契约）。
 */
class BootStartHandler(private val starter: GuardServiceStarter) {

    /** @return 是否命中受支持的开机广播 */
    fun onBootBroadcast(action: String?): Boolean {
        if (action != BootActions.BOOT_COMPLETED && action != BootActions.MY_PACKAGE_REPLACED) return false
        starter.startGuardService()
        return true
    }
}