package com.chargeguard.domain.policy

import com.chargeguard.domain.T
import com.chargeguard.domain.model.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import kotlin.time.Duration.Companion.seconds

class QuietHoursPolicyTest {

    private val zone = T.ZONE
    private val quiet = Settings()

    @Test
    fun midnightCrossingBoundaries() {
        assertFalse(QuietHoursPolicy.inQuiet(T.at(21, 59), quiet, zone))
        assertTrue(QuietHoursPolicy.inQuiet(T.at(22, 0), quiet, zone))
        assertTrue(QuietHoursPolicy.inQuiet(T.at(23, 59), quiet, zone))
        assertTrue(QuietHoursPolicy.inQuiet(T.nextDay(0, 0), quiet, zone))
        assertTrue(QuietHoursPolicy.inQuiet(T.nextDay(7, 59), quiet, zone))
        assertFalse(QuietHoursPolicy.inQuiet(T.nextDay(8, 0), quiet, zone))
        assertFalse(QuietHoursPolicy.inQuiet(T.nextDay(8, 1), quiet, zone))
    }

    @Test
    fun daytimeWindowWithoutMidnightCrossing() {
        val daytime = Settings(quietStart = LocalTime.of(12, 0), quietEnd = LocalTime.of(14, 0))
        assertFalse(QuietHoursPolicy.inQuiet(T.at(11, 59), daytime, zone))
        assertTrue(QuietHoursPolicy.inQuiet(T.at(12, 0), daytime, zone))
        assertTrue(QuietHoursPolicy.inQuiet(T.at(13, 59), daytime, zone))
        assertFalse(QuietHoursPolicy.inQuiet(T.at(14, 0), daytime, zone))
    }

    @Test
    fun sameStartAndEndMeansDisabled() {
        val same = Settings(quietStart = LocalTime.of(9, 0), quietEnd = LocalTime.of(9, 0))
        assertFalse(QuietHoursPolicy.enabled(same))
        assertFalse(QuietHoursPolicy.inQuiet(T.at(9, 0), same, zone))
        assertEquals(T.at(9, 0), QuietHoursPolicy.quietEndAt(T.at(9, 0), same, zone))
        assertNull(QuietHoursPolicy.nextQuietStart(T.at(9, 0), same, zone))
        assertFalse(QuietHoursPolicy.intersectsQuiet(T.at(8, 59, 58), 8.seconds, same, zone))
    }

    @Test
    fun quietEnabledFlagOff() {
        val off = Settings(quietEnabled = false)
        assertFalse(QuietHoursPolicy.enabled(off))
        assertFalse(QuietHoursPolicy.inQuiet(T.at(23, 0), off, zone))
        assertEquals(T.at(23, 0), QuietHoursPolicy.quietEndAt(T.at(23, 0), off, zone))
        assertNull(QuietHoursPolicy.nextQuietStart(T.at(21, 0), off, zone))
    }

    @Test
    fun quietEndAtAlwaysMovesForward() {
        // 静默中：次日 08:00
        assertEquals(T.nextDay(8, 0), QuietHoursPolicy.quietEndAt(T.at(23, 0), quiet, zone))
        // 静默末尾之前：当天 08:00
        assertEquals(T.at(8, 0), QuietHoursPolicy.quietEndAt(T.at(7, 0), quiet, zone))
        // 非静默时段：次日 08:00
        assertEquals(T.nextDay(8, 0), QuietHoursPolicy.quietEndAt(T.at(21, 0), quiet, zone))
    }

    @Test
    fun nextQuietStartIsStrictlyInFuture() {
        assertEquals(T.at(22, 0), QuietHoursPolicy.nextQuietStart(T.at(21, 0), quiet, zone))
        assertEquals(T.nextDay(22, 0), QuietHoursPolicy.nextQuietStart(T.at(23, 0), quiet, zone))
    }

    @Test
    fun intersectsQuietCoversEightSecondWindow() {
        // 21:59:55 + 8 秒 = 22:00:03，跨入静默
        assertTrue(QuietHoursPolicy.intersectsQuiet(T.at(21, 59, 55), 8.seconds, quiet, zone))
        // 21:59:50 + 8 秒 = 21:59:58，未跨入
        assertFalse(QuietHoursPolicy.intersectsQuiet(T.at(21, 59, 50), 8.seconds, quiet, zone))
        // 已在静默中
        assertTrue(QuietHoursPolicy.intersectsQuiet(T.at(23, 0), 8.seconds, quiet, zone))
    }

    @Test
    fun enabledRequiresFlagAndDifferentBounds() {
        assertTrue(QuietHoursPolicy.enabled(quiet))
        assertFalse(QuietHoursPolicy.enabled(quiet.copy(quietEnabled = false)))
        assertFalse(QuietHoursPolicy.enabled(quiet.copy(quietEnd = quiet.quietStart)))
    }
}