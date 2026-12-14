package com.chargeguard.data

import java.io.File
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** L2-7：EventLog 写满 300 条仍可解析，第 301 条覆盖最旧（12 文档 P2 契约） */
class EventLogTest {

    @Test
    fun `L2-7 event log keeps newest 300 lines and writes parsable jsonl`() {
        val file = File.createTempFile("chargeguard-events", ".jsonl")
        val log = EventLog(file = file, capacity = 300, zone = ZoneId.of("Asia/Shanghai"))
        try {
            val start = Instant.parse("2026-12-09T10:00:00Z")
            repeat(301) { index ->
                log.append(start.plusSeconds(index.toLong()), "E${index + 1}", EventLog.Level.INFO, "detail-${index + 1}")
            }
            assertTrue("写盘线程未在超时内完成", log.awaitIdle())

            val entries = log.snapshot()
            assertEquals(300, entries.size)
            assertEquals("E2", entries.first().code)
            assertEquals("E301", entries.last().code)

            val lines = file.readLines()
            assertEquals(300, lines.size)
            assertTrue(lines.first().contains("\"code\":\"E2\""))
            assertTrue(lines.last().contains("\"code\":\"E301\""))
            lines.forEach { line ->
                assertTrue("每行必须是 JSON 对象：$line", line.startsWith("{\"ts\":\"") && line.endsWith("}"))
                assertTrue("level 必须落盘：$line", line.contains("\"level\":\"info\""))
                assertTrue("detail 必须落盘：$line", line.contains("\"detail\":\"detail-"))
            }
        } finally {
            log.shutdown()
            file.delete()
        }
    }
}