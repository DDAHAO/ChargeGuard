package com.chargeguard.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 音量恢复兜底（P3.1 / D-09 修正）：启动时对 `vol_pending` 记录的决策全分支。
 * 覆盖需求 4 条单测中的「启动兜底恢复」：超时恢复原值、未超时延时复查、用户手调放弃。
 */
class VolumeRestorePlanTest {

    private fun pending(
        original: Int = 7,
        written: Int = 2,
        epochMs: Long = 1_000_000L
    ) = PendingVolumeRestore(original, written, epochMs)

    @Test
    fun `stale after sixty seconds strictly`() {
        assertTrue(VolumeRestorePlan.isStale(pending(epochMs = 1_000_000L), nowMs = 1_060_001L))
        assertFalse("刚好 60 秒不算超时", VolumeRestorePlan.isStale(pending(epochMs = 1_000_000L), nowMs = 1_060_000L))
        assertFalse(VolumeRestorePlan.isStale(pending(epochMs = 1_000_000L), nowMs = 1_059_000L))
    }

    @Test
    fun `startup backfill restores original when guard hits`() {
        val p = pending(original = 7, written = 2, epochMs = 1_000_000L)
        val action = VolumeRestorePlan.decide(p, nowMs = 1_200_000L, currentIndex = 2)
        assertEquals(VolumeRecoveryAction.Apply(7), action)
    }

    @Test
    fun `startup backfill discards when user adjusted volume`() {
        val p = pending(original = 7, written = 2, epochMs = 1_000_000L)
        assertEquals(VolumeRecoveryAction.Discard, VolumeRestorePlan.decide(p, nowMs = 1_200_000L, currentIndex = 4))
    }

    @Test
    fun `startup backfill defers while still inside the restore window`() {
        val p = pending(epochMs = 1_000_000L)
        // 已过 20 秒：还差 40 秒 + 1ms 才到复查点
        assertEquals(VolumeRecoveryAction.Defer(40_001L), VolumeRestorePlan.decide(p, nowMs = 1_020_000L, currentIndex = 2))
    }

    @Test
    fun `recoverTo keeps current value when guard misses`() {
        val p = pending(original = 7, written = 2)
        assertEquals(7, VolumeRestorePlan.recoverTo(p, currentIndex = 2))
        assertEquals(4, VolumeRestorePlan.recoverTo(p, currentIndex = 4))
    }
}