package com.chargeguard.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7 契约第 2、7 条（纯逻辑）：
 * - 三态映射与固定展示顺序；
 * - 「需设置 N 项」只统计 MISSING，MANUAL 不计入；
 * - 首页红点只由通知/精确闹钟的 MISSING 触发；
 * - 检测异常 → MANUAL；厂商项恒 MANUAL。
 */
class PermissionStatusTest {

    @Test
    fun `snapshot keeps display order and defaults unknown items to manual`() {
        val snapshot = PermissionSnapshot.of(
            mapOf(PermItem.NOTIFICATION to PermState.READY)
        )

        assertEquals(PermissionSnapshot.ORDER, snapshot.entries.map { it.item })
        assertEquals(PermState.READY, snapshot.stateOf(PermItem.NOTIFICATION))
        // 未提供的项（含厂商项）一律 MANUAL：绝不把查不到当成已就绪
        assertEquals(PermState.MANUAL, snapshot.stateOf(PermItem.BATTERY))
        assertEquals(PermState.MANUAL, snapshot.stateOf(PermItem.AUTOSTART))
        assertEquals(PermState.MANUAL, snapshot.stateOf(PermItem.POWER))
    }

    @Test
    fun `state of an item missing from entries falls back to manual`() {
        val snapshot = PermissionSnapshot(emptyList())
        assertEquals(PermState.MANUAL, snapshot.stateOf(PermItem.NOTIFICATION))
        assertEquals(0, snapshot.missingCount)
        assertFalse(snapshot.setupRequired)
    }

    @Test
    fun `missing count ignores manual items`() {
        // 样例：MISSING=1（通知）、MANUAL=2（厂商两项）→ 需设置 1 项
        val snapshot = PermissionSnapshot.of(
            mapOf(
                PermItem.NOTIFICATION to PermState.MISSING,
                PermItem.EXACT_ALARM to PermState.READY,
                PermItem.BATTERY to PermState.READY,
                PermItem.AUTOSTART to PermState.MANUAL,
                PermItem.POWER to PermState.MANUAL
            )
        )
        assertEquals(1, snapshot.missingCount)
        assertEquals(listOf(PermItem.NOTIFICATION), snapshot.missingItems)
    }

    @Test
    fun `manual items never count as needs setting even when oem only`() {
        val snapshot = PermissionSnapshot.of(
            mapOf(
                PermItem.NOTIFICATION to PermState.READY,
                PermItem.EXACT_ALARM to PermState.READY,
                PermItem.BATTERY to PermState.READY,
                PermItem.AUTOSTART to PermState.MANUAL,
                PermItem.POWER to PermState.MANUAL
            )
        )
        assertEquals(0, snapshot.missingCount)
        assertNull(snapshot.firstMissing)
        assertFalse("MANUAL 不触发红点", snapshot.setupRequired)
        assertNull(snapshot.setupIssue)
    }

    @Test
    fun `red dot only for notification or exact alarm missing`() {
        val batteryOnly = PermissionSnapshot.of(
            mapOf(
                PermItem.NOTIFICATION to PermState.READY,
                PermItem.EXACT_ALARM to PermState.READY,
                PermItem.BATTERY to PermState.MISSING
            )
        )
        assertFalse("电池优化缺失不触发首页红点", batteryOnly.setupRequired)
        assertNull(batteryOnly.setupIssue)

        val notification = PermissionSnapshot.of(
            mapOf(PermItem.NOTIFICATION to PermState.MISSING)
        )
        assertTrue(notification.setupRequired)
        assertEquals(PermItem.NOTIFICATION, notification.setupIssue)

        val exact = PermissionSnapshot.of(
            mapOf(
                PermItem.NOTIFICATION to PermState.READY,
                PermItem.EXACT_ALARM to PermState.MISSING
            )
        )
        assertTrue(exact.setupRequired)
        assertEquals(PermItem.EXACT_ALARM, exact.setupIssue)
    }

    @Test
    fun `setup issue prefers notification when both hard items are missing`() {
        val snapshot = PermissionSnapshot.of(
            mapOf(
                PermItem.EXACT_ALARM to PermState.MISSING,
                PermItem.NOTIFICATION to PermState.MISSING
            )
        )
        assertEquals(PermItem.NOTIFICATION, snapshot.setupIssue)
        assertEquals(PermItem.NOTIFICATION, snapshot.firstMissing)
    }

    @Test
    fun `first missing follows display order not map order`() {
        val snapshot = PermissionSnapshot.of(
            mapOf(
                PermItem.POWER to PermState.MISSING,
                PermItem.BATTERY to PermState.MISSING
            )
        )
        assertEquals(PermItem.BATTERY, snapshot.firstMissing)
        assertEquals(listOf(PermItem.BATTERY, PermItem.POWER), snapshot.missingItems)
    }

    @Test
    fun `probe maps boolean to ready or missing`() {
        assertEquals(PermState.READY, PermissionProbe.toState { true })
        assertEquals(PermState.MISSING, PermissionProbe.toState { false })
    }

    @Test
    fun `probe maps any detector exception to manual`() {
        assertEquals(PermState.MANUAL, PermissionProbe.toState { throw SecurityException("rom") })
        assertEquals(PermState.MANUAL, PermissionProbe.toState { throw IllegalStateException("no service") })
    }

    @Test
    fun `oem state is always manual`() {
        assertEquals(PermState.MANUAL, PermissionProbe.oemState())
        assertTrue(PermissionSnapshot.OEM_ITEMS.containsAll(listOf(PermItem.AUTOSTART, PermItem.POWER)))
        assertEquals(setOf(PermItem.NOTIFICATION, PermItem.EXACT_ALARM), PermissionSnapshot.HARD_ITEMS)
    }
}