package com.chargeguard.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L2 时序断言（P6 契约第 3 条）：`startForeground` 调用必须发生在任何设置读取之前。
 *
 * [ColdStart] 是 [GuardService] 真实使用的入口；这里用可观察的假实现断言顺序，
 * 而不是靠注释承诺——FGS 5 秒时限一旦被首次 DataStore IO 挡住就是 ANR。
 */
class ColdStartTest {

    @Test
    fun `startForeground runs before any settings read`() {
        val order = mutableListOf<String>()
        val coldStart = ColdStart(
            startForeground = {
                order += STEP_FOREGROUND
                true
            },
            readSettings = { order += STEP_SETTINGS }
        )

        assertTrue(coldStart.run())
        assertEquals(listOf(STEP_FOREGROUND, STEP_SETTINGS), order)
    }

    @Test
    fun `denied foreground never reads settings`() {
        val order = mutableListOf<String>()
        val coldStart = ColdStart(
            startForeground = {
                order += STEP_FOREGROUND
                false
            },
            readSettings = { order += STEP_SETTINGS }
        )

        assertFalse("系统不允许起前台服务时不得继续读设置", coldStart.run())
        assertEquals(listOf(STEP_FOREGROUND), order)
    }

    private companion object {
        const val STEP_FOREGROUND = "startForeground"
        const val STEP_SETTINGS = "settings.first"
    }
}