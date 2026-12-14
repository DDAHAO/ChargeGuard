package com.chargeguard.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class SettingsTest {

    @Test
    fun thresholdClampedAndRoundedToStep5() {
        assertEquals(5, Settings.clampThreshold(4))
        assertEquals(5, Settings.clampThreshold(5))
        assertEquals(5, Settings.clampThreshold(7))
        assertEquals(10, Settings.clampThreshold(8))
        assertEquals(20, Settings.clampThreshold(20))
        assertEquals(35, Settings.clampThreshold(33))
        assertEquals(50, Settings.clampThreshold(49))
        assertEquals(50, Settings.clampThreshold(50))
        assertEquals(50, Settings.clampThreshold(51))
        assertEquals(50, Settings.clampThreshold(999))
        assertEquals(5, Settings.clampThreshold(-100))
    }

    @Test
    fun volumeClampedTo10Through100() {
        assertEquals(10, Settings(volume = 0).normalized().volume)
        assertEquals(10, Settings(volume = 9).normalized().volume)
        assertEquals(70, Settings(volume = 70).normalized().volume)
        assertEquals(100, Settings(volume = 100).normalized().volume)
        assertEquals(100, Settings(volume = 101).normalized().volume)
    }

    @Test
    fun invalidThresholdNormalizedButOtherFieldsKept() {
        val dirty = Settings(
            guardEnabled = false,
            threshold = 7,
            quietEnabled = false,
            quietStart = LocalTime.of(23, 30),
            quietEnd = LocalTime.of(6, 15),
            volume = 200
        )
        val clean = dirty.normalized()
        assertEquals(5, clean.threshold)
        assertEquals(100, clean.volume)
        assertEquals(false, clean.guardEnabled)
        assertEquals(false, clean.quietEnabled)
        assertEquals(LocalTime.of(23, 30), clean.quietStart)
        assertEquals(LocalTime.of(6, 15), clean.quietEnd)
    }

    @Test
    fun defaultsMatchDocumentedProductValues() {
        val defaults = Settings()
        assertEquals(true, defaults.guardEnabled)
        assertEquals(20, defaults.threshold)
        assertEquals(true, defaults.quietEnabled)
        assertEquals(LocalTime.of(22, 0), defaults.quietStart)
        assertEquals(LocalTime.of(8, 0), defaults.quietEnd)
        assertEquals(70, defaults.volume)
    }

    @Test
    fun normalizedIsIdempotent() {
        val once = Settings(threshold = 8, volume = 5).normalized()
        assertEquals(once, once.normalized())
        assertTrue(once.threshold % Settings.THRESHOLD_STEP == 0)
    }
}