package com.chargeguard.platform

import com.chargeguard.domain.model.GuardConstants
import kotlinx.coroutines.flow.Flow

/**
 * 电量快照（02 文档 §3）。充电判定只认 `plugged != 0`（AC/USB/无线都算），
 * 不用 `status == CHARGING`：充满时系统 status 是 FULL（04 文档第 3 节）。
 */
data class BatterySnapshot(val level: Int, val plugged: Boolean) {

    /** 读数有效（0–100） */
    val known: Boolean get() = level >= 0

    companion object {
        fun unknown(): BatterySnapshot = BatterySnapshot(GuardConstants.LEVEL_UNKNOWN, false)
    }
}

/** 平台电源事件：BATTERY_CHANGED / POWER_CONNECTED / POWER_DISCONNECTED 统一成快照 */
data class PowerEvent(val snapshot: BatterySnapshot)

/**
 * 电量来源（02 文档 §3）：粘性广播 + 电源广播 + 兜底轮询。
 * `events()` 供服务层收集，`read()` 供节拍兜底读取。
 */
interface BatterySource {
    fun read(): BatterySnapshot
    fun events(): Flow<PowerEvent>
}