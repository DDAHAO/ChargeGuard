package com.chargeguard.platform

/**
 * `vol_pending` 迁移（P5 契约第 2 条）：P3.1 的 SharedPreferences 记录 → DataStore 键。
 *
 * 纯 Kotlin、零 `android.*`：解码、旧记录映射与迁移分支（[VolumePendingMigration]）都能在 JVM 断言。
 * 旧 SP 文件名/键名固定为 P3.1 实现（`vol_pending` / `original_index` / `written_index` / `epoch_ms`），
 * 迁移成功后由 Android 层删除旧 SP。
 */
object VolumePendingCodec {

    const val KEY_ORIGINAL: String = "vol_pending_original"
    const val KEY_WRITTEN: String = "vol_pending_written"
    const val KEY_EPOCH: String = "vol_pending_epoch"

    val KEYS: List<String> = listOf(KEY_ORIGINAL, KEY_WRITTEN, KEY_EPOCH)

    const val LEGACY_PREFS_NAME: String = "vol_pending"
    const val LEGACY_KEY_ORIGINAL: String = "original_index"
    const val LEGACY_KEY_WRITTEN: String = "written_index"
    const val LEGACY_KEY_EPOCH: String = "epoch_ms"

    fun encode(pending: PendingVolumeRestore): Map<String, String> = linkedMapOf(
        KEY_ORIGINAL to pending.originalIndex.toString(),
        KEY_WRITTEN to pending.writtenIndex.toString(),
        KEY_EPOCH to pending.epochMs.toString()
    )

    /** 解码：三个键必须齐全且为非负整数，否则视为「无记录」（不拿残缺值去改系统音量） */
    fun decode(map: Map<String, String?>): PendingVolumeRestore? {
        val original = map[KEY_ORIGINAL]?.trim()?.toIntOrNull() ?: return null
        val written = map[KEY_WRITTEN]?.trim()?.toIntOrNull() ?: return null
        val epoch = map[KEY_EPOCH]?.trim()?.toLongOrNull() ?: return null
        if (original < 0 || written < 0) return null
        return PendingVolumeRestore(original, written, epoch)
    }

    /** 旧 SharedPreferences 记录（`all` 的 Map）→ 待恢复记录；缺 `written` 或值非法时返回 null */
    fun migrate(legacy: Map<String, Any?>): PendingVolumeRestore? {
        val original = legacy[LEGACY_KEY_ORIGINAL] as? Number ?: return null
        val written = legacy[LEGACY_KEY_WRITTEN] as? Number ?: return null
        val epoch = legacy[LEGACY_KEY_EPOCH] as? Number ?: return null
        if (original.toInt() < 0 || written.toInt() < 0) return null
        return PendingVolumeRestore(original.toInt(), written.toInt(), epoch.toLong())
    }
}

/**
 * 迁移决策（纯函数，P5 验收「`vol_pending` 迁移」用例）：
 * - DataStore 已有记录（升级后新代码写过）→ 旧记录作废，避免用陈旧记录覆盖；
 * - 旧记录可解析 → 导入；
 * - 旧记录缺失/残缺 → 丢弃（不拿半张记录去改音量）。
 */
object VolumePendingMigration {

    sealed interface Plan {
        /** 无需导入（可能本来就没有记录，或已有新记录） */
        data object Drop : Plan

        /** 导入这一条旧记录 */
        data class Import(val pending: PendingVolumeRestore) : Plan
    }

    fun plan(legacy: Map<String, Any?>, existing: PendingVolumeRestore?): Plan =
        if (existing != null) {
            Plan.Drop
        } else {
            VolumePendingCodec.migrate(legacy)?.let { Plan.Import(it) } ?: Plan.Drop
        }
}