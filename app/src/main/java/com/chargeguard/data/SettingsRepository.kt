package com.chargeguard.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.chargeguard.domain.model.Settings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 设置持久化（P5 契约第 1 条）：DataStore Preferences + [SettingsCodec]。
 *
 * - **AppGraph 单例**：DataStore 同一文件不能有两个实例，Activity 与服务共用本对象；
 * - [settings] 只读流：UI 与状态机都不直接写 DataStore，写入统一走 [update]；
 * - 首次启动（键缺失）写默认值并等写完再返回首值；读取有 [READ_TIMEOUT_MILLIS] 兜底；
 * - 任何 IO/反序列化异常 → 全量默认值 + 记 `SETTINGS_CORRUPT`，不冒泡到服务。
 */
class SettingsRepository(
    private val dataStore: DataStore<Preferences>,
    private val log: (code: String, detail: String?) -> Unit = { _, _ -> },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    val settings: Flow<Settings> = dataStore.data
        .catch { error ->
            // 读失败（文件损坏/IO 异常）时回落空 Preferences = 全量默认值，绝不让服务崩
            log(CODE_CORRUPT, error.message)
            emit(emptyPreferences())
        }
        .map(::decode)
        .distinctUntilChanged()
        .flowOn(ioDispatcher)

    /**
     * 取首值（Application 启动时调用）：缺失键则先写默认值再返回，保证 runtime 拿到的是落盘后的设置。
     * 超时用内存默认值并记 `SETTINGS_READ_TIMEOUT`，不让服务因首次 IO 卡住。
     */
    suspend fun loadInitial(timeoutMillis: Long = READ_TIMEOUT_MILLIS): Settings = withContext(ioDispatcher) {
        try {
            withTimeout(timeoutMillis) { initialize() }
        } catch (e: TimeoutCancellationException) {
            log(CODE_READ_TIMEOUT, "timeout=${timeoutMillis}ms")
            SettingsCodec.DEFAULT
        } catch (e: Exception) {
            log(CODE_CORRUPT, e.message)
            SettingsCodec.DEFAULT
        }
    }

    /**
     * 原子更新：读当前值 → [transform] → [SettingsCodec.normalize] → 落盘。
     * DataStore 保证同一文件的写入串行，UI 连续拖动只产生有限次写。
     */
    suspend fun update(transform: (Settings) -> Settings) {
        withContext(ioDispatcher) {
            try {
                dataStore.edit { preferences ->
                    write(preferences, SettingsCodec.normalize(transform(decode(preferences))))
                }
            } catch (e: Exception) {
                // 写失败（磁盘满/IO 异常）不回滚到 UI 崩溃：记日志，保留旧值
                log(CODE_WRITE_FAILED, e.message)
            }
        }
    }

    private suspend fun initialize(): Settings {
        val preferences = dataStore.data.first()
        val present = preferences.asMap().keys.map { it.name }.toSet()
        val decoded = decode(preferences)
        if (!present.containsAll(SettingsCodec.KEYS)) {
            // 首次启动或键残缺：补齐默认值（不覆盖已有可解析键），写完再返回
            dataStore.edit { write(it, decoded) }
        }
        return decoded
    }

    private fun decode(preferences: Preferences): Settings {
        val map = preferences.asMap().entries.associate { (key, value) -> key.name to value.toString() }
        return SettingsCodec.decode(map)
    }

    private fun write(preferences: MutablePreferences, settings: Settings) {
        SettingsCodec.encode(settings).forEach { (key, value) ->
            preferences[stringPreferencesKey(key)] = value
        }
    }

    companion object {
        /**
         * 首次读取超时（P6 裁决：2 s 太长，改 800 ms）。
         * 首次 IO 只会发生在 `startForeground` 之后的独立协程里，超时即回落内存默认值并记日志。
         */
        const val READ_TIMEOUT_MILLIS: Long = 800L

        const val CODE_CORRUPT: String = "SETTINGS_CORRUPT"
        const val CODE_READ_TIMEOUT: String = "SETTINGS_READ_TIMEOUT"
        const val CODE_WRITE_FAILED: String = "SETTINGS_WRITE_FAILED"
    }
}