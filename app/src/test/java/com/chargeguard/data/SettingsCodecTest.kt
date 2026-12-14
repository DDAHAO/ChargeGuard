package com.chargeguard.data

import com.chargeguard.domain.model.Settings
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 验收：`SettingsCodec` 全分支 JVM（默认值、越界 clamp、步长取整、时间解析失败、起止相同、损坏回退）。
 */
class SettingsCodecTest {

    // ---------------------------------------------------------------- 默认值

    @Test
    fun `empty map falls back to defaults`() {
        assertEquals(Settings(), SettingsCodec.decode(emptyMap()))
    }

    @Test
    fun `missing keys fall back per key and keep decodable ones`() {
        val decoded = SettingsCodec.decode(
            mapOf(
                SettingsCodec.KEY_THRESHOLD to "35",
                SettingsCodec.KEY_GUARD_ENABLED to "false"
            )
        )
        assertEquals(35, decoded.threshold)
        assertFalse(decoded.guardEnabled)
        // 其余键回落默认值
        assertEquals(Settings().volume, decoded.volume)
        assertEquals(Settings().quietStart, decoded.quietStart)
        assertEquals(Settings().quietEnd, decoded.quietEnd)
        assertEquals(Settings().quietEnabled, decoded.quietEnabled)
    }

    // ---------------------------------------------------------------- 阈值

    @Test
    fun `threshold clamps to 5-50 and rounds to nearest 5`() {
        val cases = mapOf(
            "-3" to 5,
            "0" to 5,
            "4" to 5,
            "5" to 5,
            "7" to 5,
            "8" to 10,
            "12" to 10,
            "13" to 15,
            "33" to 35,
            "48" to 50,
            "50" to 50,
            "99" to 50
        )
        cases.forEach { (raw, expected) ->
            val decoded = SettingsCodec.decode(mapOf(SettingsCodec.KEY_THRESHOLD to raw))
            assertEquals("threshold=$raw", expected, decoded.threshold)
        }
    }

    @Test
    fun `threshold not an integer falls back to default`() {
        assertEquals(
            Settings.DEFAULT_THRESHOLD,
            SettingsCodec.decode(mapOf(SettingsCodec.KEY_THRESHOLD to "abc")).threshold
        )
        assertEquals(
            Settings.DEFAULT_THRESHOLD,
            SettingsCodec.decode(mapOf(SettingsCodec.KEY_THRESHOLD to "")).threshold
        )
        assertEquals(
            Settings.DEFAULT_THRESHOLD,
            SettingsCodec.decode(mapOf(SettingsCodec.KEY_THRESHOLD to null)).threshold
        )
    }

    // ---------------------------------------------------------------- 音量

    @Test
    fun `volume clamps to 10-100`() {
        val cases = mapOf(
            "-1" to 10,
            "0" to 10,
            "5" to 10,
            "10" to 10,
            "70" to 70,
            "100" to 100,
            "101" to 100,
            "999" to 100
        )
        cases.forEach { (raw, expected) ->
            val decoded = SettingsCodec.decode(mapOf(SettingsCodec.KEY_VOLUME to raw))
            assertEquals("volume=$raw", expected, decoded.volume)
        }
        assertEquals(
            Settings.DEFAULT_VOLUME,
            SettingsCodec.decode(mapOf(SettingsCodec.KEY_VOLUME to "x")).volume
        )
    }

    // ---------------------------------------------------------------- 布尔

    @Test
    fun `invalid boolean falls back to default`() {
        assertEquals(
            Settings().guardEnabled,
            SettingsCodec.decode(mapOf(SettingsCodec.KEY_GUARD_ENABLED to "yes")).guardEnabled
        )
        assertFalse(
            SettingsCodec.decode(mapOf(SettingsCodec.KEY_GUARD_ENABLED to "false")).guardEnabled
        )
        assertTrue(
            "TRUE 与大小写无关",
            SettingsCodec.decode(mapOf(SettingsCodec.KEY_GUARD_ENABLED to " TRUE ")).guardEnabled
        )
    }

    // ---------------------------------------------------------------- 时间

    @Test
    fun `time parse failure falls back to that key's default`() {
        val invalid = listOf("8:00", "25:00", "07:60", "", "abc", null)
        invalid.forEach { raw ->
            val decoded = SettingsCodec.decode(mapOf(SettingsCodec.KEY_QUIET_START to raw))
            assertEquals("quietStart=$raw", Settings().quietStart, decoded.quietStart)
        }
        val decoded = SettingsCodec.decode(
            mapOf(
                SettingsCodec.KEY_QUIET_START to "12:00",
                SettingsCodec.KEY_QUIET_END to "bad"
            )
        )
        assertEquals(LocalTime.of(12, 0), decoded.quietStart)
        assertEquals(Settings().quietEnd, decoded.quietEnd)
    }

    @Test
    fun `same start and end disables quiet (D-06)`() {
        val decoded = SettingsCodec.decode(
            mapOf(
                SettingsCodec.KEY_QUIET_ENABLED to "true",
                SettingsCodec.KEY_QUIET_START to "08:00",
                SettingsCodec.KEY_QUIET_END to "08:00"
            )
        )
        assertFalse(decoded.quietEnabled)
        assertEquals(LocalTime.of(8, 0), decoded.quietStart)
        assertEquals(LocalTime.of(8, 0), decoded.quietEnd)
    }

    // ---------------------------------------------------------------- 编码与归一

    @Test
    fun `encode uses fixed keys and HH mm`() {
        val encoded = SettingsCodec.encode(
            Settings(
                guardEnabled = false,
                threshold = 35,
                quietEnabled = true,
                quietStart = LocalTime.of(21, 5),
                quietEnd = LocalTime.of(7, 30),
                volume = 40
            )
        )
        assertEquals(SettingsCodec.KEYS.toSet(), encoded.keys)
        assertEquals("false", encoded[SettingsCodec.KEY_GUARD_ENABLED])
        assertEquals("35", encoded[SettingsCodec.KEY_THRESHOLD])
        assertEquals("21:05", encoded[SettingsCodec.KEY_QUIET_START])
        assertEquals("07:30", encoded[SettingsCodec.KEY_QUIET_END])
        assertEquals("40", encoded[SettingsCodec.KEY_VOLUME])
    }

    @Test
    fun `encode normalizes out-of-range values before writing`() {
        val encoded = SettingsCodec.encode(Settings(threshold = 33, volume = 0))
        assertEquals("35", encoded[SettingsCodec.KEY_THRESHOLD])
        assertEquals("10", encoded[SettingsCodec.KEY_VOLUME])
    }

    @Test
    fun `encode then decode round trips`() {
        val original = Settings(
            guardEnabled = false,
            threshold = 45,
            quietEnabled = false,
            quietStart = LocalTime.of(23, 30),
            quietEnd = LocalTime.of(6, 15),
            volume = 20
        )
        assertEquals(original, SettingsCodec.decode(SettingsCodec.encode(original)))
    }

    @Test
    fun `encode with same quiet times writes quiet disabled`() {
        val encoded = SettingsCodec.encode(Settings(quietEnabled = true, quietStart = LocalTime.of(9, 0), quietEnd = LocalTime.of(9, 0)))
        assertEquals("false", encoded[SettingsCodec.KEY_QUIET_ENABLED])
    }
}