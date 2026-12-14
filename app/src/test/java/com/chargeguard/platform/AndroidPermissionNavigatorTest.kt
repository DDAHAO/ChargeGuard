package com.chargeguard.platform

import com.chargeguard.platform.PermItem.AUTOSTART
import com.chargeguard.platform.PermItem.POWER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7 契约第 3、7 条（跳转失败记账，纯逻辑）：
 * 连续失败 2 次后不再自动尝试；成功一次即清零；无候选可解析直接转文案。
 */
class JumpSessionTest {

    private var attempts = 0
    private var nextStartSucceeds = false

    private fun session(
        resolvable: (JumpTarget) -> Boolean = { true }
    ) = JumpSession(
        resolvable = resolvable,
        start = {
            attempts++
            nextStartSucceeds
        }
    )

    @Test
    fun `two consecutive failures exhaust an item and stop attempts`() {
        val session = session()
        nextStartSucceeds = false

        assertFalse(session.jump(AUTOSTART))
        assertTrue("首次失败仍允许再试", session.exhaustedItems().isEmpty())
        assertEquals(1, attempts)

        assertFalse(session.jump(AUTOSTART))
        assertEquals(2, attempts)
        assertTrue("连续失败 2 次后转文案", session.exhaustedItems().contains(AUTOSTART))

        // 第三次直接转 Manual，不再调用 start
        assertFalse(session.jump(AUTOSTART))
        assertEquals(2, attempts)
        assertTrue(session.decision(AUTOSTART) is JumpDecision.Manual)
    }

    @Test
    fun `a success resets the failure counter`() {
        val session = session()
        nextStartSucceeds = false
        assertFalse(session.jump(AUTOSTART))

        nextStartSucceeds = true
        assertTrue(session.jump(AUTOSTART))
        assertTrue(session.exhaustedItems().isEmpty())

        // 清零后再失败一次不应被判为 exhausted
        nextStartSucceeds = false
        assertFalse(session.jump(AUTOSTART))
        assertFalse(session.exhaustedItems().contains(AUTOSTART))
    }

    @Test
    fun `unresolvable item goes manual without starting anything`() {
        val session = session(resolvable = { false })
        nextStartSucceeds = true

        assertFalse(session.jump(POWER))
        assertEquals(0, attempts)
        assertTrue(session.exhaustedItems().contains(POWER))
        assertEquals(JumpDecision.Manual(POWER), session.decision(POWER))
    }

    @Test
    fun `items are tracked independently`() {
        val session = session()
        nextStartSucceeds = false
        session.jump(AUTOSTART)
        session.jump(AUTOSTART)
        session.jump(POWER)

        assertTrue(session.exhaustedItems().contains(AUTOSTART))
        assertFalse(session.exhaustedItems().contains(POWER))
    }
}