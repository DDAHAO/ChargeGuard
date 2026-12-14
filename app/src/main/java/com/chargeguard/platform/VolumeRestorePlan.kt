package com.chargeguard.platform

/**
 * 音量恢复兜底（P3.1，D-09 修正）：播报期间临时改过 `STREAM_ALARM` 后必须最终恢复原值。
 *
 * 正常路径是播完延时 3 秒的双条件守卫恢复；若进程在窗口内被杀，延时任务不会执行，
 * 因此播放前把 `(originalIndex, writtenIndex, epochMs)` 落到 journal，服务启动（Boot / ServiceStart）
 * 时兜底校正。本文件零 `android.*` 依赖，判定全部 JVM 可测；Android 绑定见 `AndroidVolumeRestore.kt`。
 *
 * // P5 迁移 DataStore（当前实现为 SharedPreferences）
 */
data class PendingVolumeRestore(
    /** 播报前用户的原始音量索引，恢复目标 */
    val originalIndex: Int,
    /** 本次写下去的音量索引，用于双条件守卫 */
    val writtenIndex: Int,
    /** 写入时刻（epoch millis），启动时据此判断是否已超时 */
    val epochMs: Long
)

/** 待恢复记录的存取端口（Android 侧 SharedPreferences 实现，测试用内存实现） */
interface VolumeRestoreJournal {
    fun save(pending: PendingVolumeRestore)
    fun load(): PendingVolumeRestore?
    fun clear()
}

/** 启动兜底的决策结果 */
sealed interface VolumeRecoveryAction {
    /** 记录不存在，无需处理 */
    data object None : VolumeRecoveryAction

    /** 记录还年轻：可能正常恢复窗口未走完，延时到 60 秒后复查 */
    data class Defer(val afterMillis: Long) : VolumeRecoveryAction

    /** 超时且守卫命中：恢复 original */
    data class Apply(val originalIndex: Int) : VolumeRecoveryAction

    /** 超时但当前值已被用户手调：放弃恢复并清记录（不覆盖用户设置） */
    data object Discard : VolumeRecoveryAction
}

object VolumeRestorePlan {

    /** 启动兜底阈值：记录超过 60 秒仍未清除，视为「恢复失败」 */
    const val STALE_MILLIS: Long = 60_000L

    /** 已过期（严格大于 60 秒，与用户裁决原文 `now - epoch > 60s` 一致） */
    fun isStale(pending: PendingVolumeRestore, nowMs: Long): Boolean =
        nowMs - pending.epochMs > STALE_MILLIS

    /** 兜底恢复守卫：当前值仍等于我们写过的值才恢复（与正常路径同一口径） */
    fun shouldRecover(pending: PendingVolumeRestore, currentIndex: Int): Boolean =
        AudioPlan.shouldRestore(currentIndex, pending.writtenIndex)

    /** 恢复目标：守卫命中取 original，否则保持当前位置（即不写） */
    fun recoverTo(pending: PendingVolumeRestore, currentIndex: Int): Int =
        if (shouldRecover(pending, currentIndex)) pending.originalIndex else currentIndex

    /** 启动时对一条待恢复记录的完整决策（三分支全覆盖） */
    fun decide(pending: PendingVolumeRestore, nowMs: Long, currentIndex: Int): VolumeRecoveryAction =
        when {
            !isStale(pending, nowMs) ->
                VolumeRecoveryAction.Defer(STALE_MILLIS - (nowMs - pending.epochMs) + 1L)
            shouldRecover(pending, currentIndex) -> VolumeRecoveryAction.Apply(pending.originalIndex)
            else -> VolumeRecoveryAction.Discard
        }
}