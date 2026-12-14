package com.chargeguard.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import com.chargeguard.domain.model.GuardConstants
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.math.roundToInt

/**
 * Android 电量来源（04 文档第 3 节采集层）：
 * - 主：粘性 `ACTION_BATTERY_CHANGED`（注册即拿到当前值，零成本）
 * - 主：`ACTION_POWER_CONNECTED` / `ACTION_POWER_DISCONNECTED`（充电即停，零延迟）
 * - 兜底：服务节拍调用 [read] 直接读 `BATTERY_PROPERTY_CAPACITY`
 */
class AndroidBatterySource(private val context: Context) : BatterySource {

    private val manager: BatteryManager? = context.getSystemService(BatteryManager::class.java)

    private val flow = MutableSharedFlow<PowerEvent>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private var registered = false

    @Volatile
    private var cachedPlugged = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> publish(snapshotOf(intent))
                Intent.ACTION_POWER_CONNECTED -> publish(BatterySnapshot(readLevel(), true))
                Intent.ACTION_POWER_DISCONNECTED -> publish(BatterySnapshot(readLevel(), false))
            }
        }
    }

    /** 注册广播（粘性广播返回当前电量，注册即发布一次，通知不必等首次变化） */
    fun start() {
        if (registered) return
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val sticky = if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        registered = true
        if (sticky != null) publish(snapshotOf(sticky))
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }

    override fun read(): BatterySnapshot = BatterySnapshot(readLevel(), cachedPlugged)

    override fun events(): Flow<PowerEvent> = flow.asSharedFlow()

    private fun readLevel(): Int {
        val capacity = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?: return GuardConstants.LEVEL_UNKNOWN
        return if (capacity in 0..100) capacity else GuardConstants.LEVEL_UNKNOWN
    }

    private fun snapshotOf(intent: Intent): BatterySnapshot {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) (level * 100f / scale).roundToInt() else GuardConstants.LEVEL_UNKNOWN
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return BatterySnapshot(if (percent in 0..100) percent else readLevel(), plugged)
    }

    private fun publish(snapshot: BatterySnapshot) {
        cachedPlugged = snapshot.plugged
        flow.tryEmit(PowerEvent(snapshot))
    }
}