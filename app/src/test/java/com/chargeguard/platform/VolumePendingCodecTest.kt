package com.chargeguard.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 验收：`vol_pending` 从 SharedPreferences 迁到 DataStore 的映射与迁移分支（纯 JVM）。
 */
class VolumePendingCodecTest {

    @Test
    fun `encode and decode round trip`() {
        val pending = PendingVolumeRestore(originalIndex = 4, writtenIndex = 9, epochMs = 1_800_000_000_000L)
        val map = VolumePendingCodec.encode(pending)
        assertEquals(VolumePendingCodec.KEYS.toSet(), map.keys)
        assertEquals(pending, VolumePendingCodec.decode(map))
    }

    @Test
    fun `decode rejects incomplete or malformed records`() {
        assertNull(VolumePendingCodec.decode(emptyMap()))
        assertNull(
            "缺 written 视为无记录",
            VolumePendingCodec.decode(
                mapOf(
                    VolumePendingCodec.KEY_ORIGINAL to "1",
                    VolumePendingCodec.KEY_EPOCH to "100"
                )
            )
        )
        assertNull(
            "非法整数视为无记录",
            VolumePendingCodec.decode(
                mapOf(
                    VolumePendingCodec.KEY_ORIGINAL to "x",
                    VolumePendingCodec.KEY_WRITTEN to "2",
                    VolumePendingCodec.KEY_EPOCH to "100"
                )
            )
        )
        assertNull(
            "负数视为无记录",
            VolumePendingCodec.decode(
                mapOf(
                    VolumePendingCodec.KEY_ORIGINAL to "-1",
                    VolumePendingCodec.KEY_WRITTEN to "2",
                    VolumePendingCodec.KEY_EPOCH to "100"
                )
            )
        )
    }

    @Test
    fun `legacy SharedPreferences map is migrated with the same values`() {
        val legacy = mapOf(
            VolumePendingCodec.LEGACY_KEY_ORIGINAL to 4,
            VolumePendingCodec.LEGACY_KEY_WRITTEN to 9,
            VolumePendingCodec.LEGACY_KEY_EPOCH to 1_800_000_000_000L
        )
        assertEquals(PendingVolumeRestore(4, 9, 1_800_000_000_000L), VolumePendingCodec.migrate(legacy))
    }

    @Test
    fun `legacy record missing written or with negative values is dropped`() {
        assertNull(VolumePendingCodec.migrate(emptyMap()))
        assertNull(
            VolumePendingCodec.migrate(
                mapOf(
                    VolumePendingCodec.LEGACY_KEY_ORIGINAL to 4,
                    VolumePendingCodec.LEGACY_KEY_EPOCH to 100L
                )
            )
        )
        assertNull(
            VolumePendingCodec.migrate(
                mapOf(
                    VolumePendingCodec.LEGACY_KEY_ORIGINAL to -4,
                    VolumePendingCodec.LEGACY_KEY_WRITTEN to 9,
                    VolumePendingCodec.LEGACY_KEY_EPOCH to 100L
                )
            )
        )
    }

    @Test
    fun `migration plans import when DataStore has no record`() {
        val legacy = mapOf(
            VolumePendingCodec.LEGACY_KEY_ORIGINAL to 4,
            VolumePendingCodec.LEGACY_KEY_WRITTEN to 9,
            VolumePendingCodec.LEGACY_KEY_EPOCH to 100L
        )
        val plan = VolumePendingMigration.plan(legacy, existing = null)
        assertTrue(plan is VolumePendingMigration.Plan.Import)
        assertEquals(PendingVolumeRestore(4, 9, 100L), (plan as VolumePendingMigration.Plan.Import).pending)
    }

    @Test
    fun `migration drops legacy record when DataStore already has one`() {
        val plan = VolumePendingMigration.plan(
            mapOf(
                VolumePendingCodec.LEGACY_KEY_ORIGINAL to 4,
                VolumePendingCodec.LEGACY_KEY_WRITTEN to 9,
                VolumePendingCodec.LEGACY_KEY_EPOCH to 100L
            ),
            existing = PendingVolumeRestore(1, 2, 200L)
        )
        assertEquals(VolumePendingMigration.Plan.Drop, plan)
    }

    @Test
    fun `migration drops corrupt legacy record`() {
        assertEquals(VolumePendingMigration.Plan.Drop, VolumePendingMigration.plan(emptyMap(), existing = null))
        assertEquals(
            VolumePendingMigration.Plan.Drop,
            VolumePendingMigration.plan(
                mapOf(VolumePendingCodec.LEGACY_KEY_ORIGINAL to 4),
                existing = null
            )
        )
    }
}