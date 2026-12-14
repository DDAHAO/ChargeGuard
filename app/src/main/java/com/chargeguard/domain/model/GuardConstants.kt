package com.chargeguard.domain.model

import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * 纯逻辑层共用的数值口径（03 文档 4.1、P1 裁定 AL-1/AL-2）。
 * 守卫逻辑与单元测试必须引用同一常量，不允许写裸数字。
 */
object GuardConstants {
    /** 单次播报窗口上限（INV-10 守卫用） */
    val ALERT_WINDOW: Duration = 8.seconds

    /** 重启/拔电后「距上次播报过近」的判定间隔（R-B2） */
    val RECENT_ALERT_GAP: Duration = 5.minutes

    /** 开机稳定延时（D-05、R-B1） */
    val BOOT_SETTLE: Duration = 60.seconds

    /** 进程重建稳定延时（03 文档 §6） */
    val SERVICE_SETTLE: Duration = 15.seconds

    /** 免打扰结束后首次播报的稳定延时（E7/E21） */
    val QUIET_SETTLE: Duration = 60.seconds

    /** 电量连续读取失败达到该次数进入 FAULT（E17） */
    const val LEVEL_FAILURE_LIMIT: Int = 5

    /** 音频连续失败达到该次数进入 FAULT（AU-1、E22） */
    const val AUDIO_FAILURE_LIMIT: Int = 2

    /** 未知电量 */
    const val LEVEL_UNKNOWN: Int = -1

    /** 提醒通道 requestCode（REMIND / QUIET_END 共用） */
    const val REMIND_REQUEST_CODE: Int = 1001

    /** 免打扰边界通道 requestCode */
    const val QUIET_BOUNDARY_REQUEST_CODE: Int = 1002
}

/** 以整秒为单位推进时间（domain 内不使用毫秒精度） */
internal fun Instant.advance(span: Duration): Instant = plusSeconds(span.inWholeSeconds)