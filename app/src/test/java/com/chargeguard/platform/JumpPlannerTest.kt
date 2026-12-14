package com.chargeguard.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7 契约第 3、7 条（纯逻辑）：
 * 候选链顺序按契约表；输入「各候选是否可解析」，输出选中项或「转文案」；
 * 同一项连续失败 2 次后不再自动尝试。
 */
class JumpPlannerTest {

    private val noneResolvable: (JumpTarget) -> Boolean = { false }
    private val allResolvable: (JumpTarget) -> Boolean = { true }

    @Test
    fun `candidate chains follow the contract table`() {
        assertEquals(
            listOf(JumpTarget.NOTIFICATION_SETTINGS, JumpTarget.APP_DETAILS),
            JumpPlanner.candidatesFor(PermItem.NOTIFICATION)
        )
        assertEquals(
            listOf(JumpTarget.EXACT_ALARM_SETTINGS, JumpTarget.APP_DETAILS),
            JumpPlanner.candidatesFor(PermItem.EXACT_ALARM)
        )
        assertEquals(
            listOf(
                JumpTarget.BATTERY_OPTIMIZATION_SETTINGS,
                JumpTarget.APP_DETAILS
            ),
            JumpPlanner.candidatesFor(PermItem.BATTERY)
        )
        assertEquals(
            listOf(JumpTarget.MIUI_AUTOSTART, JumpTarget.APP_DETAILS),
            JumpPlanner.candidatesFor(PermItem.AUTOSTART)
        )
        assertEquals(
            listOf(JumpTarget.MIUI_POWER, JumpTarget.APP_DETAILS),
            JumpPlanner.candidatesFor(PermItem.POWER)
        )
    }

    @Test
    fun `picks first resolvable candidate`() {
        assertEquals(
            JumpDecision.Jump(JumpTarget.NOTIFICATION_SETTINGS),
            JumpPlanner.decide(PermItem.NOTIFICATION, 0, allResolvable)
        )
        assertEquals(
            JumpDecision.Jump(JumpTarget.BATTERY_OPTIMIZATION_SETTINGS),
            JumpPlanner.decide(PermItem.BATTERY, 0, allResolvable)
        )
    }

    @Test
    fun `skips unresolvable candidates in order`() {
        val onlyDetails: (JumpTarget) -> Boolean = { it == JumpTarget.APP_DETAILS }
        assertEquals(
            JumpDecision.Jump(JumpTarget.APP_DETAILS),
            JumpPlanner.decide(PermItem.NOTIFICATION, 0, onlyDetails)
        )

        // P7.1：电池优化只有「白名单列表页 → 应用详情」，不再有 request-ignore 候选
        assertEquals(
            JumpDecision.Jump(JumpTarget.APP_DETAILS),
            JumpPlanner.decide(PermItem.BATTERY, 1, onlyDetails)
        )
        assertEquals(
            JumpDecision.Manual(PermItem.BATTERY),
            JumpPlanner.decide(PermItem.BATTERY, 0, noneResolvable)
        )
    }

    @Test
    fun `falls back to manual when nothing resolves`() {
        assertEquals(
            JumpDecision.Manual(PermItem.EXACT_ALARM),
            JumpPlanner.decide(PermItem.EXACT_ALARM, 0, noneResolvable)
        )
    }

    @Test
    fun `stops auto attempts after two consecutive failures`() {
        // 第 1 次失败后仍允许再试一次
        assertEquals(
            JumpDecision.Jump(JumpTarget.MIUI_POWER),
            JumpPlanner.decide(PermItem.POWER, 1, allResolvable)
        )
        // 连续失败 2 次：即使有可解析候选也不再自动尝试
        assertEquals(
            JumpDecision.Manual(PermItem.POWER),
            JumpPlanner.decide(PermItem.POWER, JumpPlanner.MAX_CONSECUTIVE_FAILURES, allResolvable)
        )
        assertTrue(JumpPlanner.MAX_CONSECUTIVE_FAILURES == 2)
    }
}