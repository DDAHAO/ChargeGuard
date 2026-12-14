package com.chargeguard.app

import android.app.Application
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.chargeguard.data.DiagnosticsFormat
import com.chargeguard.data.DiagnosticsSnapshot
import com.chargeguard.data.EventLog
import com.chargeguard.data.LogExport
import com.chargeguard.data.SettingsCodec
import com.chargeguard.data.SettingsRepository
import com.chargeguard.domain.PureGuardEngine
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.GuardState
import com.chargeguard.platform.AndroidAlarmScheduler
import com.chargeguard.platform.AndroidAudioAnnouncer
import com.chargeguard.platform.AndroidBatterySource
import com.chargeguard.platform.AndroidPermissionDetector
import com.chargeguard.platform.AndroidPermissionNavigator
import com.chargeguard.platform.AndroidVolumeRestoreOnStart
import com.chargeguard.platform.DataStoreVolumeRestoreJournal
import com.chargeguard.platform.VolumeJournalMigration
import com.chargeguard.platform.VolumeRestoreJournal
import com.chargeguard.service.BootStartHandler
import com.chargeguard.service.ContextGuardServiceStarter
import com.chargeguard.service.CoroutineRuntimeScheduler
import com.chargeguard.service.GuardRuntime
import com.chargeguard.service.GuardServiceLauncher
import com.chargeguard.service.Notifications
import com.chargeguard.service.SystemRuntimeClock
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 手写依赖图（无 Hilt，见 02 文档 §1）。
 * 依赖方向固定为 service → domain + platform + data，domain 不依赖任何其他层（02 文档 §2）。
 *
 * P6 冷启动约束：构造期**不做任何落盘 IO**（不 `runBlocking` 读 DataStore）。
 * 运行时先拿内存默认值，设置首值由 [startSettings] 在 `startForeground` 之后异步补齐。
 */
class AppGraph private constructor(val application: Application) {

    val eventLog: EventLog = EventLog(file = File(application.filesDir, EVENT_LOG_FILE))

    val batterySource: AndroidBatterySource = AndroidBatterySource(application)

    val notifications: Notifications = Notifications(application)

    val clock: SystemRuntimeClock = SystemRuntimeClock()

    private val scheduler: CoroutineRuntimeScheduler = CoroutineRuntimeScheduler(applicationScope)

    /**
     * 设置持久化（P5 契约第 1 条）：**进程内唯一实例**，服务与 Activity 共用。
     * 只建 DataStore 实例，不在此读盘（P6 契约：任何设置读取都必须在 startForeground 之后）。
     */
    private val settingsDataStore: DataStore<Preferences> = createDataStore(
        fileName = SETTINGS_DATASTORE_FILE,
        corruptCode = SettingsRepository.CODE_CORRUPT
    )

    val settingsRepository: SettingsRepository = SettingsRepository(settingsDataStore, ::log)

    /** 待恢复音量记录（P5：由 P3.1 的 SharedPreferences 迁入 DataStore）；播报前落盘 */
    val volumeRestoreJournal: VolumeRestoreJournal = createVolumeJournal()

    /** P3 真实播报（12 文档 P3）：设置页试听与服务播报共用同一实例 */
    val audioAnnouncer: AndroidAudioAnnouncer =
        AndroidAudioAnnouncer(application, ::log, volumeRestoreJournal)

    /** 服务启动（Boot / ServiceStart）时的音量兜底校正（P3.1） */
    val volumeRestoreOnStart: AndroidVolumeRestoreOnStart =
        AndroidVolumeRestoreOnStart(application, volumeRestoreJournal, ::log)

    /** P4 闹钟调度（AlarmManager）：请求码 1001/1002，T5 走 setAlarmClock */
    val alarmScheduler: AndroidAlarmScheduler = AndroidAlarmScheduler(application, ::log)

    /** P7 真实权限检测（通知/精确闹钟/电池优化；厂商两项恒 MANUAL） */
    val permissionDetector: AndroidPermissionDetector = AndroidPermissionDetector(application)

    /** P7 逐项跳转（候选链 + 失败计数 + 路径兜底）；失败计数按进程内存活 */
    val permissionNavigator: AndroidPermissionNavigator = AndroidPermissionNavigator(application, ::log)

    val runtime: GuardRuntime

    @Volatile
    private var settingsStarted: Boolean = false

    init {
        // 冷启动首值 = 内存默认值（P6 契约）：先按默认值渲染通知、起 FGS，DataStore 首值随后到达
        runtime = GuardRuntime(
            engine = PureGuardEngine(),
            clock = clock,
            scheduler = scheduler,
            battery = batterySource,
            audio = audioAnnouncer,
            notifier = notifications,
            eventLog = eventLog,
            alarm = alarmScheduler,
            initialState = GuardState.initial(SettingsCodec.DEFAULT)
        )
        // 媒体/兜底二次失败投回 Engine（E22）；runtime 建好后接线，避免构造期循环依赖
        audioAnnouncer.onAudioFailed = { reason -> runtime.dispatch(GuardEvent.AudioFailed(reason)) }
    }

    /**
     * 设置读取闸（P6 契约第 3 条）：**服务路径必须在 `startForeground` 之后调用**
     * （顺序由 [com.chargeguard.service.ColdStart] 保证）。
     *
     * 首值读取放在独立协程里（`loadInitial` 自带 800 ms 超时 + IO dispatcher），
     * 达标后刷新运行时；随后由同一协程接管 `settingsRepository.settings`，
     * 作为设置变化的唯一派发通道（P5 契约第 3 条）。幂等：一个进程只触发一次。
     */
    fun startSettings() {
        if (settingsStarted) return
        settingsStarted = true
        applicationScope.launch {
            val initial = settingsRepository.loadInitial()
            if (initial != runtime.state.value.settings) runtime.onSettingsChanged(initial)
            settingsRepository.settings.collect { settings ->
                // 只在确与运行时不一致时派发，避免重复 reduce（首值到达前的修改不会被吞掉）
                if (settings != runtime.state.value.settings) runtime.onSettingsChanged(settings)
            }
        }
    }

    val bootStartHandler: BootStartHandler = BootStartHandler(ContextGuardServiceStarter(application))

    /** 用户重新打开应用或系统授予精确闹钟权限时的服务启动路径 */
    val serviceLauncher: GuardServiceLauncher = GuardServiceLauncher(application, ::log)

    /**
     * 诊断页数据快照（P8 契约第 3 条）：四项只读 + 系统信息。
     * 系统信息只用于页面展示，[exportLogText] 不含机型/系统版本。
     */
    fun diagnosticsSnapshot(): DiagnosticsSnapshot {
        val state = runtime.state.value
        val entries = eventLog.snapshot()
        return DiagnosticsSnapshot(
            uptimeMillis = runtime.uptimeMillis(),
            events = DiagnosticsFormat.eventLines(entries, clock.zone()),
            degradeReasons = state.degradeReasons,
            alarmTier = state.tier,
            nextDueAt = state.nextDueAt,
            boundaryAt = state.boundaryAlarm?.at,
            systemInfo = "Android ${Build.VERSION.RELEASE} · ${Build.MODEL}"
        )
    }

    /** 复制到剪贴板的导出文本（脱敏后，仅 ts/code/level/detail） */
    fun exportLogText(): String = LogExport.format(eventLog.snapshot(), clock.zone())

    fun log(code: String, detail: String? = null) {
        eventLog.append(Instant.now(), code, EventLog.Level.INFO, detail)
    }

    private fun createDataStore(fileName: String, corruptCode: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { error ->
                // 文件级损坏（反序列化失败）：整份回落空 Preferences = 默认值，绝不抛给服务
                log(corruptCode, error.message)
                emptyPreferences()
            },
            produceFile = {
                // DataStore 不会替我们建父目录；首次写盘前必须存在，否则会走 IOException 兜底
                val file = File(application.filesDir, fileName)
                file.parentFile?.mkdirs()
                file
            }
        )

    private fun createVolumeJournal(): VolumeRestoreJournal {
        val dataStore = createDataStore(
            fileName = VOLUME_DATASTORE_FILE,
            corruptCode = "VOL_PENDING_CORRUPT"
        )
        // P3.1 旧 SharedPreferences → DataStore；成功后删旧 SP（P5 契约第 2 条）
        VolumeJournalMigration.migrate(application, dataStore, ::log)
        return DataStoreVolumeRestoreJournal(dataStore, ::log)
    }

    companion object {
        private const val EVENT_LOG_FILE = "events.jsonl"
        private const val SETTINGS_DATASTORE_FILE = "datastore/settings.preferences_pb"
        private const val VOLUME_DATASTORE_FILE = "datastore/vol_pending.preferences_pb"

        /** 进程级作用域：服务被重建时桩闹钟/节拍仍按调度继续（P4 换 AlarmManager 后移除） */
        private val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun create(application: Application): AppGraph = AppGraph(application)
    }
}
