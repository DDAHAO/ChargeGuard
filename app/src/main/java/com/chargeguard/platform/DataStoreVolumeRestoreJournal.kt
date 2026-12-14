package com.chargeguard.platform

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 待恢复音量记录的 DataStore 实现（P5 契约第 2 条；替换 P3.1 的 SharedPreferences）。
 *
 * [VolumeRestoreJournal] 是同步接口：播报写前必须落盘，因此这里用 `runBlocking(io)` 完成一次
 * 小体积写入（三键、数十字节），仅在每次播报/恢复时各一次，不会形成持续阻塞；读路径首次访问
 * 读一次盘后缓存。写入失败不抛给播报链路（记 `VOL_PENDING_WRITE_FAILED`），由启动兜底与
 * 正常恢复路径各自兜住。
 */
class DataStoreVolumeRestoreJournal(
    private val dataStore: DataStore<Preferences>,
    private val log: (code: String, detail: String?) -> Unit = { _, _ -> },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : VolumeRestoreJournal {

    private val lock = Any()

    @Volatile
    private var cached: PendingVolumeRestore? = null

    @Volatile
    private var loaded: Boolean = false

    override fun save(pending: PendingVolumeRestore) {
        synchronized(lock) {
            cached = pending
            loaded = true
            runCatching {
                runBlocking(ioDispatcher) {
                    dataStore.edit { preferences -> write(preferences, pending) }
                }
            }.onFailure { log(CODE_WRITE_FAILED, it.message) }
        }
    }

    override fun load(): PendingVolumeRestore? {
        ensureLoaded()
        return cached
    }

    override fun clear() {
        synchronized(lock) {
            cached = null
            loaded = true
            runCatching {
                runBlocking(ioDispatcher) {
                    dataStore.edit { preferences ->
                        VolumePendingCodec.KEYS.forEach { preferences.remove(stringPreferencesKey(it)) }
                    }
                }
            }.onFailure { log(CODE_CLEAR_FAILED, it.message) }
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val pending = runCatching {
                runBlocking(ioDispatcher) {
                    VolumePendingCodec.decode(preferencesToMap(dataStore.data.first()))
                }
            }.getOrElse { error ->
                log(CODE_READ_FAILED, error.message)
                null
            }
            cached = pending
            loaded = true
        }
    }

    private fun write(preferences: MutablePreferences, pending: PendingVolumeRestore) {
        VolumePendingCodec.encode(pending).forEach { (key, value) ->
            preferences[stringPreferencesKey(key)] = value
        }
    }

    private fun preferencesToMap(preferences: Preferences): Map<String, String> =
        preferences.asMap().entries.associate { (key, value) -> key.name to value.toString() }

    private companion object {
        const val CODE_READ_FAILED = "VOL_PENDING_READ_FAILED"
        const val CODE_WRITE_FAILED = "VOL_PENDING_WRITE_FAILED"
        const val CODE_CLEAR_FAILED = "VOL_PENDING_CLEAR_FAILED"
    }
}

/**
 * 旧 SharedPreferences → DataStore 迁移（P5 契约第 2 条）。
 *
 * - 旧记录有效且 DataStore 尚无记录 → 写入；写入成功后才删除旧 SP；
 * - 旧记录残缺/非法 → 直接丢弃旧 SP（不拿半张记录去改系统音量）；
 * - 写入失败 → 保留旧 SP，下次启动再试（不阻断启动）。
 *
 * 分支判断放在纯函数 [VolumePendingMigration.plan] 上，JVM 可测；本函数只做 Android IO。
 */
object VolumeJournalMigration {

    /** @return 迁移完成（含「无记录而无需迁移」）；false 表示写入失败、旧 SP 已保留待下次重试 */
    fun migrate(context: Context, dataStore: DataStore<Preferences>, log: (String, String?) -> Unit): Boolean {
        val legacyPreferences = context.getSharedPreferences(
            VolumePendingCodec.LEGACY_PREFS_NAME,
            Context.MODE_PRIVATE
        )
        val legacy = legacyPreferences.all
        if (legacy.isEmpty()) {
            deleteLegacy(context, log)
            return true
        }
        val existing = runCatching {
            runBlocking(Dispatchers.IO) {
                VolumePendingCodec.decode(
                    dataStore.data.first().asMap().entries.associate { (key, value) -> key.name to value.toString() }
                )
            }
        }.getOrNull()
        val plan = VolumePendingMigration.plan(legacy, existing)
        if (plan is VolumePendingMigration.Plan.Import) {
            val written = runCatching {
                runBlocking(Dispatchers.IO) {
                    dataStore.edit { preferences ->
                        VolumePendingCodec.encode(plan.pending).forEach { (key, value) ->
                            preferences[stringPreferencesKey(key)] = value
                        }
                    }
                }
            }.isSuccess
            if (!written) {
                log(CODE_MIGRATION_FAILED, "legacy 已保留，下次启动重试")
                return false
            }
            log(CODE_MIGRATED, "original=${plan.pending.originalIndex} written=${plan.pending.writtenIndex}")
        }
        deleteLegacy(context, log)
        return true
    }

    private fun deleteLegacy(context: Context, log: (String, String?) -> Unit) {
        val deleted = runCatching {
            context.deleteSharedPreferences(VolumePendingCodec.LEGACY_PREFS_NAME)
        }.getOrDefault(false)
        if (!deleted) log(CODE_LEGACY_DELETE_FAILED, VolumePendingCodec.LEGACY_PREFS_NAME)
    }

    private const val CODE_MIGRATED = "VOL_PENDING_MIGRATED"
    private const val CODE_MIGRATION_FAILED = "VOL_PENDING_MIGRATION_FAILED"
    private const val CODE_LEGACY_DELETE_FAILED = "VOL_PENDING_LEGACY_DELETE_FAILED"
}