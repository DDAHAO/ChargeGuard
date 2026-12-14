package com.chargeguard.data

import com.chargeguard.domain.model.Settings
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * 设置序列化（P5 契约第 1 条）：`Map<String, String>` ↔ [Settings]。
 *
 * 纯 Kotlin、零 `android.*`，DataStore 只负责搬运这份 Map，因此默认值、clamp、时间解析、
 * 损坏回退全部可在 JVM 上逐分支断言（不依赖 DataStore 或 Robolectric）。
 *
 * 口径（P5 契约）：
 * - 键名固定六个（[KEYS]），时间存 `"HH:mm"`；
 * - `threshold` 取最近 5 并夹 5–50，`volume` 夹 10–100；
 * - 单个键缺失/解析失败 → 该键回默认值，其余键保留（08 文档「保留可解析字段」）；
 * - 整份 Map 不可读时由 [SettingsRepository] 回落全量默认值并记 `SETTINGS_CORRUPT`；
 * - 免打扰起止相同 → `quietEnabled` 视为 false（D-06）。
 */
object SettingsCodec {

    const val KEY_GUARD_ENABLED: String = "guard_enabled"
    const val KEY_THRESHOLD: String = "threshold"
    const val KEY_QUIET_ENABLED: String = "quiet_enabled"
    const val KEY_QUIET_START: String = "quiet_start"
    const val KEY_QUIET_END: String = "quiet_end"
    const val KEY_VOLUME: String = "volume"

    /** 首次启动写入的六个键（顺序固定，便于断言与迁移） */
    val KEYS: List<String> = listOf(
        KEY_GUARD_ENABLED,
        KEY_THRESHOLD,
        KEY_QUIET_ENABLED,
        KEY_QUIET_START,
        KEY_QUIET_END,
        KEY_VOLUME
    )

    val DEFAULT: Settings = Settings()

    private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    /**
     * 解码：永不抛异常。单键损坏只回落该键，缺失键用默认值，最后统一 clamp + D-06 归一。
     */
    fun decode(map: Map<String, String?>): Settings {
        val defaults = DEFAULT
        val threshold = parseInt(map[KEY_THRESHOLD])?.let(Settings::clampThreshold) ?: defaults.threshold
        val volume = parseInt(map[KEY_VOLUME])?.coerceIn(Settings.VOLUME_MIN, Settings.VOLUME_MAX)
            ?: defaults.volume
        return normalize(
            Settings(
                guardEnabled = parseBoolean(map[KEY_GUARD_ENABLED]) ?: defaults.guardEnabled,
                threshold = threshold,
                quietEnabled = parseBoolean(map[KEY_QUIET_ENABLED]) ?: defaults.quietEnabled,
                quietStart = parseTime(map[KEY_QUIET_START]) ?: defaults.quietStart,
                quietEnd = parseTime(map[KEY_QUIET_END]) ?: defaults.quietEnd,
                volume = volume
            )
        )
    }

    /** 编码：先 [normalize]，保证落盘值与运行时看到的值一致（不把越界值写进 DataStore） */
    fun encode(settings: Settings): Map<String, String> {
        val value = normalize(settings)
        return linkedMapOf(
            KEY_GUARD_ENABLED to value.guardEnabled.toString(),
            KEY_THRESHOLD to value.threshold.toString(),
            KEY_QUIET_ENABLED to value.quietEnabled.toString(),
            KEY_QUIET_START to value.quietStart.format(TIME_FORMAT),
            KEY_QUIET_END to value.quietEnd.format(TIME_FORMAT),
            KEY_VOLUME to value.volume.toString()
        )
    }

    /** 运行时归一：domain 的 clamp + D-06（起止相同视为关闭） */
    fun normalize(settings: Settings): Settings {
        val clamped = settings.normalized()
        return if (clamped.quietStart == clamped.quietEnd) {
            clamped.copy(quietEnabled = false)
        } else {
            clamped
        }
    }

    private fun parseBoolean(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }

    private fun parseInt(raw: String?): Int? = raw?.trim()?.toIntOrNull()

    private fun parseTime(raw: String?): LocalTime? {
        val text = raw?.trim() ?: return null
        return runCatching { LocalTime.parse(text, TIME_FORMAT) }.getOrNull()
    }
}