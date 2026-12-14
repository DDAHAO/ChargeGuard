package com.chargeguard.domain.policy

import com.chargeguard.domain.T
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextDueCalculatorTest {

    private val zone = T.ZONE

    @Test
    fun afterAlertUsesTierInterval() {
        val t30 = NextDueCalculator.afterAlert(T.at(21, 0), Tier.T30)
        assertEquals(T.at(21, 30), t30.at)
        assertEquals(AlarmKind.REMIND, t30.kind)
        assertEquals(T.at(21, 15), NextDueCalculator.afterAlert(T.at(21, 0), Tier.T10).at)
        assertEquals(T.at(21, 5), NextDueCalculator.afterAlert(T.at(21, 0), Tier.T5).at)
    }

    @Test
    fun afterQuietUsesQuietEndJumpsToQuietEnd() {
        val pending = NextDueCalculator.quietEnd(T.at(23, 0), Settings(), zone)
        assertEquals(T.nextDay(8, 0), pending.at)
        assertEquals(AlarmKind.QUIET_END, pending.kind)
        assertEquals(T.at(8, 5), NextDueCalculator.afterQuiet(T.at(8, 5)).at)
    }

    @Test
    fun boundaryScheduledWhenQuietStartsBeforeDue() {
        val pending = PendingAlarm(T.at(22, 20, 4), AlarmKind.REMIND)
        val boundary = NextDueCalculator.boundaryFor(T.at(21, 50, 4), pending, Settings(), zone)
        assertEquals(T.at(22, 0), boundary?.at)
        assertEquals(AlarmKind.QUIET_START, boundary?.kind)
    }

    @Test
    fun boundarySkippedWhenDuePrecedesQuietStart() {
        val pending = PendingAlarm(T.at(21, 30, 4), AlarmKind.REMIND)
        assertNull(NextDueCalculator.boundaryFor(T.at(21, 0, 4), pending, Settings(), zone))
    }

    @Test
    fun boundarySkippedWhenQuietDisabled() {
        val pending = PendingAlarm(T.at(23, 0), AlarmKind.REMIND)
        assertNull(NextDueCalculator.boundaryFor(T.at(21, 0), pending, Settings(quietEnabled = false), zone))
    }
}