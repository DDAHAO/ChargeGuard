package com.chargeguard.domain.model

import java.time.LocalTime

/**
 * 用户设置（02 文档 §4）。
 * 越界值 clamp 口径同时用于「设置损坏」降级（08 文档降级矩阵）与设置页校验（P5）。
 */
data class Settings(
    val guardEnabled: Boolean = true,
    val threshold: Int = DEFAULT_THRESHOLD,
    val quietEnabled: Boolean = true,
    val quietStart: LocalTime = LocalTime.of(22, 0),
    val quietEnd: LocalTime = LocalTime.of(8, 0),
    val volume: Int = DEFAULT_VOLUME
) {
    /** 阈值 5–50 步长 5、音量 10–100，非法值 clamp；其余字段原样保留 */
    fun normalized(): Settings = copy(
        threshold = clampThreshold(threshold),
        volume = volume.coerceIn(VOLUME_MIN, VOLUME_MAX)
    )

    companion object {
        const val THRESHOLD_MIN: Int = 5
        const val THRESHOLD_MAX: Int = 50
        const val THRESHOLD_STEP: Int = 5
        const val VOLUME_MIN: Int = 10
        const val VOLUME_MAX: Int = 100
        const val DEFAULT_THRESHOLD: Int = 20
        const val DEFAULT_VOLUME: Int = 70

        /** 先夹到 5–50，再就近取 5 的整数倍（7→5、8→10、33→35） */
        fun clampThreshold(value: Int): Int {
            val bounded = value.coerceIn(THRESHOLD_MIN, THRESHOLD_MAX)
            val rounded = (bounded + THRESHOLD_STEP / 2) / THRESHOLD_STEP * THRESHOLD_STEP
            return rounded.coerceIn(THRESHOLD_MIN, THRESHOLD_MAX)
        }
    }
}