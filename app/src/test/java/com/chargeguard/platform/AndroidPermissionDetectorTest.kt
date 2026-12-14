package com.chargeguard.platform

import android.content.Context
import com.chargeguard.platform.PermItem.AUTOSTART
import com.chargeguard.platform.PermItem.BATTERY
import com.chargeguard.platform.PermItem.EXACT_ALARM
import com.chargeguard.platform.PermItem.NOTIFICATION
import com.chargeguard.platform.PermItem.POWER
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * P7 契约第 1 条（Android 检测器烟雾测试）：
 * 五项齐全、厂商两项恒 MANUAL、检测过程不抛异常（异常已在探针内转 MANUAL）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidPermissionDetectorTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun `snapshot covers five items and keeps oem manual`() {
        val snapshot = AndroidPermissionDetector(context).snapshot()

        assertEquals(PermissionSnapshot.ORDER, snapshot.entries.map { it.item })
        assertEquals(PermState.MANUAL, snapshot.stateOf(AUTOSTART))
        assertEquals(PermState.MANUAL, snapshot.stateOf(POWER))
        // 可检测项只允许出现 READY/MISSING/MANUAL 三种值，且不会抛异常
        listOf(NOTIFICATION, EXACT_ALARM, BATTERY).forEach { item ->
            assert(PermState.entries.contains(snapshot.stateOf(item)))
        }
    }

    @Test
    fun `repeated detection is stable`() {
        val detector = AndroidPermissionDetector(context)
        assertEquals(detector.snapshot(), detector.snapshot())
    }
}