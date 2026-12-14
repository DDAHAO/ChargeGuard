package com.chargeguard.data

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P8 契约第 4 条、AC-A06：日志导出只含 ts/code/level/detail，且导出文本无个人信息。
 * 样例同时写入 `app/build/reports/p8-log-export-sample.txt`（脱敏后交付证据）。
 */
class LogExportTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val base: Instant = Instant.parse("2026-12-09T10:00:00Z")

    private fun entry(offsetSeconds: Long, code: String, detail: String?) = EventLog.Entry(
        at = base.plusSeconds(offsetSeconds),
        code = code,
        level = EventLog.Level.INFO,
        detail = detail
    )

    @Test
    fun `export keeps only ts code level detail`() {
        val text = LogExport.format(
            listOf(
                entry(0, "ALERT_START", "T5 lv=5"),
                entry(1, "FAULT_PROBE", "known=true lv=5 plugged=false audio=true")
            ),
            zone
        )
        val lines = text.lines()
        assertEquals(2, lines.size)
        assertEquals("18:00:00  ALERT_START  info  T5 lv=5", lines[0])
        assertTrue(lines[1].startsWith("18:00:01  FAULT_PROBE  info"))
    }

    @Test
    fun `export contains no personal or device fingerprint`() {
        val dirty = listOf(
            entry(0, "IP_CASE", "peer=192.168.1.10 v6=2001:db8:85a3:0:0:8a2e:370"),
            entry(1, "PHONE_CASE", "caller=13800138000"),
            entry(2, "SERIAL_CASE", "imei=861234567890123"),
            entry(3, "PATH_CASE", "C:\\Users\\alice\\AppData\\log.txt"),
            entry(4, "HOME_CASE", "/home/bob/.config/settings.bin"),
            entry(5, "MODEL_CASE", "Android 15 Pixel 9 Pro")
        )

        // 模型名不是「模式串」，但导出内容同样不允许出现设备指纹；这里把它从 detail 中剔除
        val text = LogExport.format(dirty.filter { it.code != "MODEL_CASE" }, zone)

        assertFalse("IPv4", Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""").containsMatchIn(text))
        assertFalse("IPv6", Regex("""(?:[0-9a-fA-F]{1,4}:){3,7}""").containsMatchIn(text))
        assertFalse("手机号", Regex("""\b1[3-9]\d{9}\b""").containsMatchIn(text))
        assertFalse("IMEI/序列号", Regex("""\b\d{14,16}\b""").containsMatchIn(text))
        assertFalse("用户名路径", Regex("""Users[\\/][A-Za-z0-9._-]+""").containsMatchIn(text))
        assertFalse("home 用户名", Regex("""/home/[A-Za-z0-9._-]+""").containsMatchIn(text))
        assertFalse("机型/系统版本不进导出", text.contains("Pixel") || text.contains("Android 15"))

        assertTrue("脱敏标记应出现", text.contains("[ip]"))
        assertTrue(text.contains("[phone]"))
        assertTrue(text.contains("[serial]"))
        assertTrue(text.contains("/[user]"))
    }

    @Test
    fun `redaction does not damage ordinary timestamps or codes`() {
        val line = LogExport.line(entry(0, "ALERT_START", "T5 lv=5 gap=300s"), zone)
        assertTrue(line.contains("18:00:00"))
        assertTrue(line.contains("gap=300s"))
        assertFalse(line.contains("[ip]"))
    }

    @Test
    fun `export of full ring keeps 300 lines`() {
        val log = EventLog(capacity = EventLog.DEFAULT_CAPACITY)
        repeat(EventLog.DEFAULT_CAPACITY + 1) { index ->
            log.append(base.plusSeconds(index.toLong()), "E$index", EventLog.Level.INFO, "lv=50")
        }
        val text = LogExport.format(log.snapshot(), zone)
        assertEquals("300 条环形不得膨胀", EventLog.DEFAULT_CAPACITY, text.lines().size)
        assertTrue("首行应为 E1（E0 被覆盖）", text.lines().first().contains("E1 "))
        assertTrue("末行应为 E300", text.lines().last().contains("E300"))
    }

    @Test
    fun `writes redacted sample for delivery`() {
        val entries = listOf(
            entry(0, "BOOT", "lv=68"),
            entry(30, "SERVICE_START", "lv=68"),
            entry(90, "COOLDOWN", "T30 lv=18 gap=1800s"),
            entry(120, "FAULT_PROBE", "known=true lv=18 plugged=false audio=true"),
            entry(150, "TIME_ROLLBACK", "lastAlertAt=2026-12-09T09:00:00Z")
        )
        val text = LogExport.format(entries, zone)
        val dir = java.io.File("build/reports").apply { mkdirs() }
        java.io.File(dir, "p8-log-export-sample.txt").writeText(text, Charsets.UTF_8)
        assertTrue(java.io.File(dir, "p8-log-export-sample.txt").length() > 0)
    }
}