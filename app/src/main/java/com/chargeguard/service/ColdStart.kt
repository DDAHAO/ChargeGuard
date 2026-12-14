package com.chargeguard.service

/**
 * 冷启动顺序（P6 契约第 3 条）：**先** `startForeground`，**再**读任何设置。
 *
 * 前台服务有 5 秒启动时限，而 DataStore 首次 IO 可能很慢；把它排在 `startForeground` 之前
 * 等于自找 ANR。因此冷启动先用内存默认值渲染通知、起前台服务，随后才在独立协程里读设置。
 *
 * 抽成独立类是为了让 JVM（L2）能断言调用顺序——[GuardService] 本身在 JVM 上跑不起来。
 */
class ColdStart(
    private val startForeground: () -> Boolean,
    private val readSettings: () -> Unit
) {

    /**
     * @return `false` = 系统不允许起前台服务；此时**不读设置**、不继续业务（由调用方 stopSelf）
     */
    fun run(): Boolean {
        if (!startForeground()) return false
        readSettings()
        return true
    }
}