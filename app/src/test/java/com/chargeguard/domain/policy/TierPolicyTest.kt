package com.chargeguard.domain.policy

import com.chargeguard.domain.T
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TierPolicyTest {

    @Test
    fun tierPointsAroundThreshold20() {
        assertNull(TierPolicy.tierFor(21, 20))
        assertEquals(Tier.T30, TierPolicy.tierFor(20, 20))
        assertEquals(Tier.T30, TierPolicy.tierFor(15, 20))
        assertEquals(Tier.T30, TierPolicy.tierFor(11, 20))
        assertEquals(Tier.T10, TierPolicy.tierFor(10, 20))
        assertEquals(Tier.T10, TierPolicy.tierFor(6, 20))
        assertEquals(Tier.T5, TierPolicy.tierFor(5, 20))
        assertEquals(Tier.T5, TierPolicy.tierFor(1, 20))
        assertEquals(Tier.T5, TierPolicy.tierFor(0, 20))
    }

    @Test
    fun thresholdBoundaries5And30And50() {
        assertEquals(Tier.T5, TierPolicy.tierFor(5, 5))
        assertNull(TierPolicy.tierFor(6, 5))
        assertEquals(Tier.T30, TierPolicy.tierFor(30, 30))
        assertEquals(Tier.T30, TierPolicy.tierFor(30, 50))
        assertNull(TierPolicy.tierFor(51, 50))
    }

    @Test
    fun unknownLevelIsNotLowBattery() {
        assertNull(TierPolicy.tierFor(-1, 20))
        assertTrue(TierPolicy.isUnknown(-1))
        assertFalse(TierPolicy.isUnknown(0))
    }

    @Test
    fun intervalsMatchDocumented30_15_5() {
        assertEquals(30 * 60L, Tier.T30.interval.inWholeSeconds)
        assertEquals(15 * 60L, Tier.T10.interval.inWholeSeconds)
        assertEquals(5 * 60L, Tier.T5.interval.inWholeSeconds)
    }

    @Test
    fun urgencyOrdering() {
        assertTrue(Tier.T5.moreUrgentThan(Tier.T10))
        assertTrue(Tier.T10.moreUrgentThan(Tier.T30))
        assertFalse(Tier.T30.moreUrgentThan(Tier.T10))
        assertFalse(Tier.T10.moreUrgentThan(Tier.T10))
    }

    @Test
    fun defaultSettingsThresholdIs20() {
        assertEquals(20, Settings().threshold)
        assertEquals(Tier.T30, TierPolicy.tierFor(20, Settings().threshold))
    }
}