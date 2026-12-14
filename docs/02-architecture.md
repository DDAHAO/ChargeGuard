# 02 技术架构

## 1. 技术栈

| 项 | 选型 | 理由 |
| --- | --- | --- |
| 语言 | Kotlin 2.0+ | 协程、密封类适合状态机 |
| UI | Jetpack Compose + Material 3 | 声明式、深浅色天然支持 |
| 状态 | ViewModel + StateFlow；服务侧用进程内单例 + `MutableStateFlow` | 单一数据源，UI 只读 |
| 持久化 | DataStore(Preferences) + kotlinx.serialization(JSON) | 键值少，无需 Room |
| 后台 | 前台服务（`specialUse`）+ AlarmManager + 广播接收器 | 见 04 |
| 音频 | MediaPlayer + `AudioAttributes(USAGE_ALARM, CONTENT_TYPE_SPEECH)` | 避开媒体流被静音 |
| 依赖注入 | 手写 `AppGraph`（无 Hilt） | 降体积、降启动成本 |
| 测试 | JUnit4 + kotlinx-coroutines-test + Compose UI Test | 纯逻辑内核可在 JVM 全测 |
| 构建 | AGP 8.x，`compileSdk 35` / `targetSdk 35` / `minSdk 26` | 覆盖红米 Note 老机型；按较新平台要求编写（本项目侧载，不受商店 targetSdk 时限约束） |

第三方运行时依赖仅限 AndroidX 与 Compose 官方库；不引入网络、统计、崩溃上报 SDK。

## 2. 分层与包结构

```
com.chargeguard
├── app/            ChargeGuardApp（Application）、AppGraph、通知渠道初始化
├── domain/         纯 Kotlin，无 android.* 依赖
│   ├── GuardEngine.kt        状态机 reduce(state, event, now) -> Transition(state, effects)
│   ├── model/                GuardState、Tier、Trigger、Effect、Event、Settings
│   ├── policy/               TierPolicy、QuietHoursPolicy、NextDueCalculator
│   └── format/               时间/电量格式化（纯函数）
├── data/
│   ├── SettingsRepository.kt DataStore 读写 + 默认值 + 校验
│   └── EventLog.kt           环形缓冲（300 条），落盘 JSONL
├── platform/
│   ├── BatterySource.kt      BatteryManager 读取 + 粘性广播 + 电源事件
│   ├── AlarmScheduler.kt     exact / allowWhileIdle / alarmClock 三档 + 取消 + 权限检查
│   ├── AudioAnnouncer.kt     MediaPlayer 封装、音量设置（含降低）与恢复、播报队列
│   ├── Notifications.kt      常驻通知与（可选的）状态通知
│   ├── PermissionStatus.kt   权限与厂商能力探测
│   └── OemGuides.kt          MIUI/HyperOS 设置页 Intent 与兜底文案
├── service/
│   ├── GuardService.kt       前台服务，装配 Engine 与各 Platform 实现
│   ├── GuardRuntime.kt       事件→Engine→副作用协调；AlarmPort 排闹钟、reconcileAlarms
│   ├── BootReceiver.kt       BOOT_COMPLETED / MY_PACKAGE_REPLACED（不做 Direct Boot）
│   ├── AlarmReceiver.kt      精确闹钟到期 → runtime 存活直接 dispatch，否则冷启动服务
│   ├── SystemChangeReceiver.kt TIME_SET / TIMEZONE_CHANGED / 精确闹钟权限变化 → reconcile
│   └── AlarmPort.kt          闹钟调度接口（schedule/cancel/cancelAll），Android 实现见 platform/
└── ui/
    ├── theme/                Color/Type/Shape/Dimens，深色映射
    ├── home/                 首页
    ├── settings/             设置
    ├── permission/           权限引导
    ├── diagnostics/          诊断（长按标题进入）
    └── components/           共用组件（卡片、数值环、滑块行、状态点）
```

依赖方向单向：`ui → domain`、`service → domain + platform + data`、`platform → domain`（仅类型）。`domain` 不依赖任何其他层。

P7 注：`platform/PermissionStatus.kt`、`platform/JumpPlan.kt` 的三态模型、计数规则与候选选择为纯 Kotlin（无 `android.*`），可被 `ui` 只读引用（权限页三态、设置页 N 计数）；Android 检测器/跳转执行器仍只在 `platform`，由 `app` 层装配。

P8 注：`data/LogExport.kt`（导出与脱敏）、`data/DiagnosticsData.kt`（诊断快照与纯格式化）为纯 Kotlin（无 `android.*`）；`service/TimeReconcile.kt`（回拨/时区重算）只依赖 `domain` 类型，不改 Engine。诊断页只读 `app` 层组装的快照，系统版本/机型由 `app` 注入，不写进日志导出。

## 3. 组件职责与关键接口

```kotlin
// 纯逻辑内核：输入状态与事件，输出新状态与副作用，无副作用、可测
// 时间与时区一律入参（domain 内禁止访问系统时钟，见 tools/check-domain-purity.sh）
interface GuardEngine {
    fun reduce(state: GuardState, event: GuardEvent, now: Instant, zone: ZoneId): Transition
}
data class Transition(val state: GuardState, val effects: List<GuardEffect>)

sealed interface GuardEffect {
    data class ScheduleAlarm(val at: Instant, val kind: AlarmKind) : GuardEffect
    data class CancelAlarm(val kind: AlarmKind) : GuardEffect
    data class PlayPrompt(val tier: Tier) : GuardEffect
    data object StopAudio : GuardEffect
    data object UpdateNotification : GuardEffect
    data class Log(val code: String, val detail: String?) : GuardEffect
}

interface BatterySource { fun read(): BatterySnapshot; fun events(): Flow<PowerEvent> }
interface AlarmScheduler { fun canScheduleExact(): Boolean; fun schedule(...); fun cancel() }
interface AudioAnnouncer { suspend fun play(tier: Tier, volume: Int); fun stop(); val isPlaying: Boolean }
```

`CancelAlarm` 需带 `kind` 才能定位 requestCode，因此是 `data class CancelAlarm(kind: AlarmKind)`。`AlarmKind`：`REMIND` / `QUIET_END` → 1001，`QUIET_START` → 1002。

`GuardService` 只做三件事：把平台事件翻译成 `GuardEvent` 交给 `GuardEngine`、执行返回的 `GuardEffect`、把最新状态写入 `StateFlow` 供通知与 UI 读取。

## 4. 数据模型

```kotlin
data class Settings(
    val guardEnabled: Boolean = true,
    val threshold: Int = 20,             // 5..50 step 5
    val quietEnabled: Boolean = true,
    val quietStart: LocalTime = LocalTime.of(22, 0),
    val quietEnd: LocalTime = LocalTime.of(8, 0),
    val volume: Int = 70                 // 10..100，下限防误设静音
)
// DataStore 以键值存储：quietStart/quietEnd 存 "HH:mm" 字符串，读取时解析为 LocalTime

data class GuardState(
    val phase: Phase = Phase.DISABLED,   // DISABLED/MONITORING/DEFERRED/ALERTING/COOLDOWN/CHARGING/FAULT
    val settings: Settings = Settings(), // 纯函数需要阈值/免打扰/音量上下文，随状态传入
    val level: Int = -1,                 // -1 未知
    val plugged: Boolean = false,
    val tier: Tier? = null,              // 当前档位，仅低电时非空
    val nextDue: PendingAlarm? = null,   // 下次提醒（时刻 + 种类成对，避免半空状态）
    val boundaryAlarm: PendingAlarm? = null, // 静默开始边界闹钟（QUIET_START/1002）
    val lastAlertAt: Instant? = null,
    val quietUntil: Instant? = null,
    val degradeReasons: Set<DegradeReason> = emptySet(),
    val bootCount: Long = 0L,
    val consecutiveLevelFailures: Int = 0,
    val audioFailureCount: Int = 0
) {
    val nextDueAt: Instant? get() = nextDue?.at   // 对外派生属性
    val nextDueKind: AlarmKind? get() = nextDue?.kind
}

data class PendingAlarm(val at: Instant, val kind: AlarmKind)
```

持久化键（P5 起固定）：`guard_enabled` / `threshold` / `quiet_enabled` / `quiet_start` / `quiet_end` / `volume`（Settings DataStore），`vol_pending_original` / `vol_pending_written` / `vol_pending_epoch`（音量恢复兜底 DataStore，P3.1 的 SharedPreferences `vol_pending` 启动时迁移并删除）。`runtime.lastAlertAt`、`runtime.bootCount`、`diagnostics.logEnabled` 仍待 P8/P10 接入。运行时状态除 `lastAlertAt` 外不落盘——重启后重新判定，避免陈旧状态导致漏报（见 03 第 6 节）。

**实现注记（P5 偏差，P6 复核接受）**：重开守护统一走 `GuardEvent.SettingsChanged`——`DISABLED` 相位下 Engine 的 `landByPosition` 会立即按当前电量重判，与显式派发 `UserEnable` 行为等价；不额外派发 `UserEnable`，避免同一次 reduce 被触发两遍。Engine 不改。

**冷启动顺序（P6 契约）**：`startForeground` 必须先于任何设置读取。`AppGraph` 构造期不再 `runBlocking` 读 DataStore，运行时先拿内存默认值（`SettingsCodec.DEFAULT`）；服务路径由 `ColdStart` 保证顺序（L2 有断言），首值在 `startForeground` 之后的独立协程里读（超时 800 ms），`Activity` 路径无前台服务时限，同一条异步闸直接触发。

## 5. 关键数据流

```
BatteryManager / 广播 ──► BatterySource ──► GuardEvent.BatteryChanged
用户改设置 ──► SettingsRepository ──► GuardEvent.SettingsChanged
AlarmManager 到期 ──► AlarmReceiver ──► GuardEvent.AlarmDue
服务/系统时机 ──► GuardEvent.Tick / Boot / ServiceStart
                        │
                        ▼
                  GuardEngine.reduce
                        │
        ┌───────────────┼────────────────┐
        ▼               ▼                ▼
   AlarmScheduler   AudioAnnouncer   Notifications
                        │
                        ▼
                 GuardState(StateFlow) ──► 通知 / Compose UI
```

## 6. 构建配置要点

- `applicationId = "com.chargeguard"`；`versionCode/versionName` 由阶段 P10 固定。
- `buildFeatures { compose = true }`；Kotlin 编译器插件 Compose。
- 运行时依赖白名单（评审时校验）：`compose-bom`、`material3`、`activity-compose`、`lifecycle-viewmodel-compose`、`datastore-preferences`、`kotlinx-serialization-json`、`kotlinx-coroutines-android`、`androidx.core:core-ktx`（P3 起：`NotificationCompat.setSilent`）；测试侧 `junit`、`coroutines-test`、`compose-ui-test-junit4`、`robolectric`、`roborazzi`、`roborazzi-compose`（P6 起：无设备截图取证，仅 `testImplementation`；`ui-test-manifest` 为 `debugImplementation`，不进 release）。构建与测试插件（jacoco、ktlint/detekt）不进 APK，不受运行时白名单约束。
- `resConfigs("zh")`，仅中文；不含自研 `.so`；仅含两类传递原生库——`androidx.graphics:graphics-path` 与 `androidx.datastore` 的 `shared-counter`，共 8 个、合计 60,292 B，不排除（`graphics-path` 排除会导致矢量路径绘制崩溃；`shared-counter` 为 DataStore 多进程锁 JNI，随依赖入包）。
- 不使用 `BuildConfig.DEBUG` 分支控制行为，调试入口统一走诊断页（Release 也保留但隐藏）。
- 音频资产放 `res/raw/prompt_t20.mp3` 等三条，均为 16 kHz 单声道，单条 ≤60 KB。

## 7. 工程约束

| 约束 | 说明 |
| --- | --- |
| 无网络 | `AndroidManifest.xml` 不声明 `INTERNET`；CI 脚本 grep 拦截 `http://`/`https://`/`OkHttp`/`Retrofit` 引用 |
| 无第三方统计 | 依赖清单外的库必须经文档评审 |
| 纯逻辑可测 | `domain/**` 禁止 import `android.*`，用 `./gradlew :app:lint` 自定义规则 + 单测在 JVM 运行 |
| 文案集中 | 全部字符串在 `res/values/strings.xml`，代码中禁止中文字面量（语音资产除外） |
| 状态不可双写 | 任何状态变更只能通过 `GuardEngine`；UI 不得直接改服务状态 |