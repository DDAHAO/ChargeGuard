package com.chargeguard.platform

import kotlin.math.ceil

/**
 * 播报计划（12 文档 P3 契约「可测切分」）：零 `android.*` 依赖，纯 Kotlin，JVM 全分支可测。
 * [AndroidAudioAnnouncer] 只做 Android 绑定，所有判定都从这里取。
 *
 * 口径来源：05 文档 §3/§5/§7、12 文档 P3 契约第 2、3 条。
 */
object AudioPlan {

    /** 真实提醒连播遍数（05 文档 §7） */
    const val REPEAT_COUNT: Int = 2

    /** 两遍之间的静默（05 文档 §7） */
    const val REPEAT_GAP_MILLIS: Long = 1_500L

    /** 播完后延时恢复系统闹钟音量（P3 契约：延时 3 秒 + 双条件守卫） */
    const val RESTORE_DELAY_MILLIS: Long = 3_000L

    /** 播报期间 CPU 保持上限（P3 契约：PARTIAL_WAKE_LOCK 15 秒超时） */
    const val WAKE_LOCK_TIMEOUT_MILLIS: Long = 15_000L

    /** 焦点被拒后的重试延时（P3 契约：30 秒后重试 1 次） */
    const val FOCUS_RETRY_DELAY_MILLIS: Long = 30_000L

    /** 焦点最多重试次数 */
    const val FOCUS_MAX_RETRIES: Int = 1

    /** 音量滑块下限（05 文档 §5、D-03：下限 10 防止误设静音） */
    const val VOLUME_MIN: Int = 10

    /** 音量滑块上限 */
    const val VOLUME_MAX: Int = 100

    /** 默认音量（05 文档 §5） */
    const val VOLUME_DEFAULT: Int = 70

    /** 失败分支选择（P3 契约：首次失败换系统铃声，二次失败交给 Engine） */
    enum class FailureBranch {
        PLAY_RINGTONE_FALLBACK,
        GIVE_UP
    }

    /** 音量入参夹到 10–100，越界值不报错、按边界处理 */
    fun clampVolume(volume: Int): Int = volume.coerceIn(VOLUME_MIN, VOLUME_MAX)

    /**
     * 精确目标档位（浮点）：`pct/100 × maxIndex`。
     * `maxIndex <= 0`（设备不暴露音量档）时返回 0。
     */
    fun exactIndex(volume: Int, maxIndex: Int): Double =
        if (maxIndex <= 0) 0.0 else clampVolume(volume) / 100.0 * maxIndex

    /**
     * 系统闹钟流目标档位：`ceil(pct/100 × maxIndex)`（05 文档 §5）。
     *
     * 向上取整有两个原因：
     * 1. 让 [playerGain] 恒 ≤ 1（增益只能衰减，不能放大）；
     * 2. 结果必然落在 `[1, maxIndex]`——入参已夹到 10–100，`exactIndex` ∈ `[0.1×maxIndex, maxIndex]`，
     *    所以既不会写成 0（静音）也不需要再截断（避免不可达分支）。
     *
     * 用 `round` 时，7 档机型上 10 与 20、50 与 60、80 与 90 会落到同一档，滑块动了声音不变。
     */
    fun targetIndex(volume: Int, maxIndex: Int): Int {
        if (maxIndex <= 0) return 0
        return ceil(exactIndex(volume, maxIndex)).toInt()
    }

    /**
     * 播放器增益：把系统档位取整丢掉的余量用增益补回来，使响度严格正比于滑块百分比。
     *
     * `targetIndex = ceil(exact)` 保证 `exact / targetIndex ≤ 1`；设备不暴露音量档时返回 1f（沿用原行为）。
     */
    fun playerGain(volume: Int, maxIndex: Int): Float {
        if (maxIndex <= 0) return 1f
        val index = targetIndex(volume, maxIndex)
        return (exactIndex(volume, maxIndex) / index).toFloat()
    }

    /**
     * 允许降低（D-09 修正）：目标值只要与当前不同就写系统音量，含降低。
     * 只升不降会让「系统闹钟音量高于滑块」时滑块失效，与 AC-F11 冲突。
     */
    fun shouldWrite(currentIndex: Int, targetIndex: Int): Boolean = targetIndex != currentIndex

    /** 恢复判定（双条件之一）：当前值仍等于我们写过的值才允许恢复，否则用户中途手调过，放弃 */
    fun shouldRestore(currentIndex: Int, writtenIndex: Int): Boolean =
        writtenIndex >= 0 && currentIndex == writtenIndex

    /** 连播总时长（含[totalPasses]遍与遍间静默） */
    fun totalPlaybackMillis(promptDurationMillis: Long, totalPasses: Int = REPEAT_COUNT): Long {
        if (totalPasses <= 0) return 0L
        return totalPasses * promptDurationMillis + (totalPasses - 1) * REPEAT_GAP_MILLIS
    }

    /** 单次播报是否落在 8 秒窗口内（INV-10） */
    fun fitsAlertWindow(promptDurationMillis: Long, windowMillis: Long): Boolean =
        totalPlaybackMillis(promptDurationMillis) <= windowMillis

    /** 已播完 [completedPasses] 遍后是否还要再播；返回 null 表示本次播报结束 */
    fun nextPass(completedPasses: Int, totalPasses: Int = REPEAT_COUNT): Int? =
        if (completedPasses < totalPasses) completedPasses + 1 else null

    /** 失败分支：第 1 次失败换系统铃声，第 2 次放弃并交给 Engine（E22） */
    fun failureBranch(failureCount: Int): FailureBranch =
        if (failureCount <= 1) FailureBranch.PLAY_RINGTONE_FALLBACK else FailureBranch.GIVE_UP

    /** 焦点被拒后是否还能再试一次 */
    fun mayRetryFocus(retries: Int): Boolean = retries < FOCUS_MAX_RETRIES
}