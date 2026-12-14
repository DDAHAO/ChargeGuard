package com.chargeguard.platform

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 闹钟选型全分支（12 文档 P4 契约第 1、2 条）：
 * 档位 × 精确权限、requestCode/action 归属、showIntent 条件、触发时刻下限、降级码。
 */
class AlarmPlanTest {

    @Test
    fun `t30 and t10 use exact while idle when permission granted`() {
        assertEquals(AlarmApi.EXACT_WHILE_IDLE, AlarmPlan.chooseApi(Tier.T30, canExact = true))
        assertEquals(AlarmApi.EXACT_WHILE_IDLE, AlarmPlan.chooseApi(Tier.T10, canExact = true))
    }

    @Test
    fun `t5 uses alarm clock so doze cannot stretch five minutes`() {
        assertEquals(AlarmApi.ALARM_CLOCK, AlarmPlan.chooseApi(Tier.T5, canExact = true))
    }

    @Test
    fun `quiet boundary without tier uses exact while idle`() {
        assertEquals(AlarmApi.EXACT_WHILE_IDLE, AlarmPlan.chooseApi(null, canExact = true))
    }

    @Test
    fun `every tier degrades to inexact without exact permission`() {
        listOf(Tier.T5, Tier.T10, Tier.T30, null).forEach { tier ->
            assertEquals("tier=$tier", AlarmApi.INEXACT_WHILE_IDLE, AlarmPlan.chooseApi(tier, canExact = false))
        }
    }

    @Test
    fun `remind and quiet end share request code 1001 quiet start owns 1002`() {
        assertEquals(1001, AlarmKind.REMIND.requestCode)
        assertEquals(1001, AlarmKind.QUIET_END.requestCode)
        assertEquals(1002, AlarmKind.QUIET_START.requestCode)
        assertEquals(AlarmPlan.ACTION_REMIND, AlarmPlan.actionOf(AlarmKind.REMIND))
        assertEquals(AlarmPlan.ACTION_REMIND, AlarmPlan.actionOf(AlarmKind.QUIET_END))
        assertEquals(AlarmPlan.ACTION_QUIET_START, AlarmPlan.actionOf(AlarmKind.QUIET_START))
        assertTrue("两个通道 action 必须不同，否则 cancel 会串通道", AlarmPlan.ACTION_REMIND != AlarmPlan.ACTION_QUIET_START)
    }

    @Test
    fun `show intent only needed by alarm clock api`() {
        assertTrue(AlarmPlan.needsShowIntent(AlarmApi.ALARM_CLOCK))
        assertFalse(AlarmPlan.needsShowIntent(AlarmApi.EXACT_WHILE_IDLE))
        assertFalse(AlarmPlan.needsShowIntent(AlarmApi.INEXACT_WHILE_IDLE))
    }

    @Test
    fun `trigger time is never earlier than now plus one second`() {
        val now = 1_000_000L
        assertEquals(now + AlarmPlan.MIN_TRIGGER_DELAY_MILLIS, AlarmPlan.triggerAtMillis(now - 5_000L, now))
        assertEquals(now + 60_000L, AlarmPlan.triggerAtMillis(now + 60_000L, now))
    }

    @Test
    fun `degrade code only when exact permission missing`() {
        assertEquals("EXACT_ALARM_DENIED", AlarmPlan.degradeCode(canExact = false))
        assertNull(AlarmPlan.degradeCode(canExact = true))
    }
}