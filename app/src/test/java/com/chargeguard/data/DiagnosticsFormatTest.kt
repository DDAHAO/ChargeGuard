package com.chargeguard.data

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * P8 契约第 3 条（纯格式化）：诊断页运行时长/时钟/事件行的空态与拆分口径。
 */
class DiagnosticsFormatTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun `uptime splits into hours minutes seconds`() {
        val uptime = DiagnosticsFormat.uptime(3_723_000L) // 1h 2m 3s
        assertEquals(1L, uptime.hours)
        assertEquals(2L, uptime.minutes)
        assertEquals(3L, uptime.seconds)

        val short = DiagnosticsFormat.uptime(59_000L)
        assertEquals(0L, short.hours)
        assertEquals(0L, short.minutes)
        assertEquals(59L, short.seconds)

        val negative = DiagnosticsFormat.uptime(-5L)
        assertEquals(0L, negative.hours)
    }

    @Test
    fun `clock is null when no alarm scheduled`() {
        assertNull(DiagnosticsFormat.clock(null, zone))
        assertEquals("21:30", DiagnosticsFormat.clock(Instant.parse("2026-12-09T13:30:00Z"), zone))
    }

    @Test
    fun `event lines keep only the last twenty`() {
        val base = Instant.parse("2026-12-09T10:00:00Z")
        val entries = (0 until 25).map {
            EventLog.Entry(base.plusSeconds(it.toLong()), "E$it", EventLog.Level.INFO, "lv=50")
        }
        val lines = DiagnosticsFormat.eventLines(entries, zone)
        assertEquals(20, lines.size)
        assertEquals("E5", lines.first().substringAfter("  ").substringBefore("  "))
        assertEquals("E24", lines.last().substringAfter("  ").substringBefore("  "))

        assertEquals(0, DiagnosticsFormat.eventLines(emptyList(), zone).size)
    }
}