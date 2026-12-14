package com.chargeguard.platform

import com.chargeguard.domain.model.GuardConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AudioPlan 纯逻辑全分支（12 文档 P3 契约第 3 条）。
 * 覆盖：音量目标映射、只升不降判定、双条件恢复、连播时间线与 8 秒窗口、失败分支、焦点重试。
 */
class AudioPlanTest {

    // ------------------------------------------------------------ 音量映射

    @Test
    fun `volume clamps below min above max and keeps in range`() {
        assertEquals(AudioPlan.VOLUME_MIN, AudioPlan.clampVolume(0))
        assertEquals(AudioPlan.VOLUME_MIN, AudioPlan.clampVolume(9))
        assertEquals(AudioPlan.VOLUME_MAX, AudioPlan.clampVolume(150))
        assertEquals(70, AudioPlan.clampVolume(70))
    }

    @Test
    fun `target index ceilings percent of max index`() {
        assertEquals(5, AudioPlan.targetIndex(70, 7))
        assertEquals(7, AudioPlan.targetIndex(100, 7))
        assertEquals(1, AudioPlan.targetIndex(10, 7))
        assertEquals(2, AudioPlan.targetIndex(10, 15))
        assertEquals(10, AudioPlan.targetIndex(100, 10))
    }

    @Test
    fun `target index never writes a silent stream`() {
        // 最低档 10% 在任何档位数的设备上都必须落在 ≥1（D-03：防误设静音）
        listOf(1, 2, 7, 15).forEach { maxIndex ->
            assertTrue("maxIndex=$maxIndex", AudioPlan.targetIndex(10, maxIndex) >= 1)
        }
    }

    @Test
    fun `every slider step is audibly distinct on a seven step device`() {
        // 7 档机型上 10 个滑块档位必须两两可分：系统档位会重复，靠增益补齐
        val loudness = (10..100 step 10).map { volume ->
            AudioPlan.targetIndex(volume, 7) * AudioPlan.playerGain(volume, 7)
        }
        assertEquals(
            "相邻滑块档位的响度必须严格递增",
            9,
            loudness.zipWithNext().count { (lower, higher) -> higher > lower }
        )
        // 响度严格正比于滑块百分比（与档位数无关）
        (10..100 step 10).forEach { volume ->
            assertEquals(
                volume / 100.0 * 7,
                AudioPlan.targetIndex(volume, 7) * AudioPlan.playerGain(volume, 7).toDouble(),
                1e-4
            )
        }
    }

    @Test
    fun `player gain stays within zero and unity`() {
        listOf(7, 10, 15).forEach { maxIndex ->
            (10..100 step 10).forEach { volume ->
                val gain = AudioPlan.playerGain(volume, maxIndex)
                assertTrue("gain=$gain volume=$volume maxIndex=$maxIndex", gain > 0f && gain <= 1f)
            }
        }
    }

    @Test
    fun `player gain is unity when device exposes no steps`() {
        assertEquals(1f, AudioPlan.playerGain(70, 0), 0f)
        assertEquals(1f, AudioPlan.playerGain(70, -3), 0f)
        assertEquals(0.0, AudioPlan.exactIndex(70, 0), 0.0)
    }

    @Test
    fun `volume beyond range maps to boundaries`() {
        // 0 夹到下限 10 → 10% × 15 = 1.5 → ceil = 2
        assertEquals(2, AudioPlan.targetIndex(0, 15))
        assertEquals(15, AudioPlan.targetIndex(200, 15))
    }

    @Test
    fun `target index is zero when device exposes no steps`() {
        assertEquals(0, AudioPlan.targetIndex(70, 0))
        assertEquals(0, AudioPlan.targetIndex(70, -3))
    }

    // ------------------------------------------------------------ 提升 / 恢复

    @Test
    fun `write volume when target differs raise or lower`() {
        assertTrue("升到更高档", AudioPlan.shouldWrite(currentIndex = 3, targetIndex = 5))
        assertFalse("同档不写", AudioPlan.shouldWrite(currentIndex = 5, targetIndex = 5))
        assertTrue("允许降低：系统闹钟音量高于滑块时也要压到目标值", AudioPlan.shouldWrite(currentIndex = 6, targetIndex = 5))
    }

    @Test
    fun `restore guard hits when current still equals written value`() {
        assertTrue(AudioPlan.shouldRestore(currentIndex = 5, writtenIndex = 5))
    }

    @Test
    fun `restore guard misses when user adjusted volume mid playback`() {
        assertFalse("用户中途手调过音量，不得覆盖", AudioPlan.shouldRestore(currentIndex = 4, writtenIndex = 5))
        assertFalse("未写过音量", AudioPlan.shouldRestore(currentIndex = 5, writtenIndex = -1))
    }

    // ------------------------------------------------------------ 连播时间线

    @Test
    fun `two passes total includes one gap`() {
        assertEquals(7_500L, AudioPlan.totalPlaybackMillis(3_000L))
        assertEquals(3_000L, AudioPlan.totalPlaybackMillis(3_000L, totalPasses = 1))
        assertEquals(0L, AudioPlan.totalPlaybackMillis(3_000L, totalPasses = 0))
    }

    @Test
    fun `real assets fit the eight second alert window`() {
        // 实测资产时长（音频台账）：t20 3.132s / t10 3.240s / t5 3.204s
        val window = GuardConstants.ALERT_WINDOW.inWholeMilliseconds
        assertTrue(AudioPlan.fitsAlertWindow(3_132L, window))
        assertTrue(AudioPlan.fitsAlertWindow(3_204L, window))
        assertFalse("超过 8 秒必须压语速或删字", AudioPlan.fitsAlertWindow(3_400L, window))
    }

    @Test
    fun `next pass walks the repeat count then stops`() {
        assertEquals(2, AudioPlan.nextPass(completedPasses = 1, totalPasses = 2))
        // 走默认参数分支（真机播报即默认 2 遍）
        assertEquals(2, AudioPlan.nextPass(completedPasses = 1))
        assertNull(AudioPlan.nextPass(completedPasses = 2, totalPasses = 2))
        assertEquals(1, AudioPlan.nextPass(completedPasses = 0, totalPasses = 1))
        assertNull(AudioPlan.nextPass(completedPasses = 1, totalPasses = 1))
    }

    // ------------------------------------------------------------ 失败与焦点

    @Test
    fun `first failure falls back to ringtone second gives up`() {
        assertEquals(AudioPlan.FailureBranch.PLAY_RINGTONE_FALLBACK, AudioPlan.failureBranch(1))
        assertEquals(AudioPlan.FailureBranch.GIVE_UP, AudioPlan.failureBranch(2))
    }

    @Test
    fun `focus retry allowed once`() {
        assertTrue(AudioPlan.mayRetryFocus(0))
        assertFalse(AudioPlan.mayRetryFocus(AudioPlan.FOCUS_MAX_RETRIES))
    }

    @Test
    fun `delay constants match the agreed contract`() {
        assertEquals(3_000L, AudioPlan.RESTORE_DELAY_MILLIS)
        assertEquals(15_000L, AudioPlan.WAKE_LOCK_TIMEOUT_MILLIS)
        assertEquals(30_000L, AudioPlan.FOCUS_RETRY_DELAY_MILLIS)
        assertEquals(1_500L, AudioPlan.REPEAT_GAP_MILLIS)
        assertEquals(2, AudioPlan.REPEAT_COUNT)
        assertEquals(70, AudioPlan.VOLUME_DEFAULT)
    }
}