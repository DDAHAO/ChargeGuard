package com.chargeguard.domain.format

import com.chargeguard.domain.T
import org.junit.Assert.assertEquals
import org.junit.Test

class GuardFormatTest {

    @Test
    fun levelTextShowsUnknownSentinel() {
        assertEquals("--", GuardFormat.levelText(-1))
        assertEquals("--", GuardFormat.levelText(-5))
    }

    @Test
    fun levelTextAppendsPercent() {
        assertEquals("0%", GuardFormat.levelText(0))
        assertEquals("20%", GuardFormat.levelText(20))
        assertEquals("100%", GuardFormat.levelText(100))
    }

    @Test
    fun clockTextUsesZoneProvidedByCaller() {
        assertEquals("22:00", GuardFormat.clockText(T.at(22, 0), T.ZONE))
        assertEquals("08:05", GuardFormat.clockText(T.at(8, 5), T.ZONE))
        assertEquals("00:00", GuardFormat.clockText(T.nextDay(0, 0), T.ZONE))
    }

    @Test
    fun clockTextFollowsInjectedZone() {
        val shanghai = GuardFormat.clockText(T.at(9, 0), T.ZONE)
        val utc = GuardFormat.clockText(T.at(9, 0), java.time.ZoneId.of("UTC"))
        assertEquals("09:00", shanghai)
        assertEquals("01:00", utc)
    }
}