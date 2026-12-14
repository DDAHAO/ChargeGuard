# 04 后台运行机制与厂商兼容

目标：在红米 Note 系列上做到"锁屏数天、系统休眠、进程回收、手机重启"四种情况下监测不中断，同时把额外耗电压在 1%/天以内。

## 1. 必须先接受的系统事实

| 事实 | 影响 | 来源 |
| --- | --- | --- |
| Doze 下普通 `AlarmManager` 闹钟（`setExact`/`setWindow`）被推迟到维护窗口 | 不能用普通闹钟做定时提醒 | [Optimize for Doze](https://developer.android.com/training/monitoring-device-state/doze-standby) |
| `setAndAllowWhileIdle` / `setExactAndAllowWhileIdle` 每应用最多每 9 分钟触发一次 | 30/15 分钟档无影响，**5 分钟档无法用它们实现** | 同上 |
| `setAlarmClock()` 精确且会退出 Doze，但系统状态栏会显示闹钟图标 | 只用于最紧急的 ≤5% 档 | 同上 |
| 精确闹钟需要 `SCHEDULE_EXACT_ALARM` 特殊权限；Android 14 起，targetSdk ≥33 的新安装应用该权限默认拒绝 | 必须检测并优雅降级 | [Android 14 变更](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms) |
| Android 14 起前台服务必须声明类型并申请对应权限，否则 `startForeground()` 抛 `MissingForegroundServiceTypeException` | 必须声明 `specialUse` + 权限 + 用途 property | [前台服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types) |
| Android 15 起 `BOOT_COMPLETED` 接收器不得启动 `dataSync`/`camera`/`mediaPlayback`/`phoneCall`/`mediaProjection`/`microphone` 类型前台服务 | `specialUse` 不在禁列，开机自启可行 | [Android 15 变更](https://developer.android.com/about/versions/15/behavior-changes-15) |
| WorkManager/JobScheduler 在 Doze 下被推迟到维护窗口，最小周期 15 分钟 | 不能作为主调度 | 同 Doze 文档 |
| 用户"强行停止"后应用不再收到广播，直到手动打开 | 无解，只能靠引导避免 | 平台行为 |

## 2. 方案对比与选型

| 方案 | 锁屏/Doze | 5 分钟精度 | 常驻性 | 耗电 | 结论 |
| --- | --- | --- | --- | --- | --- |
| WorkManager 周期任务 | 受限（Doze 不执行） | 否 | 弱 | 低 | 仅作辅助 |
| 普通 `setRepeating` | Doze 被推迟 | 否 | 弱 | 低 | 不采用 |
| `setExactAndAllowWhileIdle` | 可唤醒 | 否（≥9 min） | 中 | 很低 | 30/15 分钟档主用 |
| `setAlarmClock` | 可唤醒并退出 Doze | 是 | 强 | 低 | 仅 ≤5% 档 |
| 前台服务 + Handler 循环 | 可存活，但 CPU 会休眠 | 需 wakelock | 强 | 高（持续 wakelock） | 仅播报期间短持有 |
| 前台服务常驻（无 wakelock） | 进程优先级高，不被冻结 | 依靠闹钟唤醒 | 强 | 很低 | **底座** |

**选型**：前台服务做底座保活与状态承载，AlarmManager 做定时唤醒，二者互补。不用持续 wakelock。

## 3. 三层结构

1. **保活层**：`GuardService` 前台服务（`specialUse`），低优先级常驻通知，`START_STICKY`，进程被回收后由系统重建并自行恢复状态。
2. **唤醒层**：`AlarmScheduler` 按档位选择闹钟类型：
   - T30 / T10 → `setExactAndAllowWhileIdle`（间隔 30/15 分钟 > 9 分钟上限，无冲突）
   - T5 → `setAlarmClock`（唯一能满足 5 分钟精度且能穿透 Doze 的公开 API）
   - 服务在无精确闹钟权限时使用 `setAndAllowWhileIdle`，并在 UI 标注“提醒可能延迟”。
3. **采集层**：`BatterySource` 事件驱动 + 兜底轮询。
   - 主：粘性广播 `ACTION_BATTERY_CHANGED`（系统在电量变化时发出，成本为零）
   - 主：`ACTION_POWER_CONNECTED` / `ACTION_POWER_DISCONNECTED`（充电即停，零延迟）
   - 兜底：服务内节拍，低电窗口 60 秒、常规 120 秒，只读 `BatteryManager.BATTERY_PROPERTY_CAPACITY`（一次轻量系统读取，微秒级）

## 4. 前台服务配置

```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE"/>
<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED"/>
<uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM"/>
<uses-permission android:name="android.permission.WAKE_LOCK"/>
<uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS"/>
<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"/>

<service
    android:name=".service.GuardService"
    android:exported="false"
    android:foregroundServiceType="specialUse"
    android:stopWithTask="false">
    <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
        android:value="continuous_battery_level_monitoring_and_low_battery_voice_reminder"/>
</service>
```

- `startForeground` 必须传 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE`（API 34+）。
- 通知渠道：`IMPORTANCE_LOW`，无声、无震动、不亮屏；内容 = 当前状态 + 电量 + 下次提醒，随状态更新（见 06）。
- `onTaskRemoved`：不 `stopSelf`，拒绝被划掉任务卡顺带杀掉（部分 ROM 会杀，见第 7 节）。
- `onDestroy`：写日志后 `START_STICKY` 由系统重建；不要在此播报。
- 不申请 `USE_EXACT_ALARM`（Play 政策限定闹钟/日历类应用），走 `SCHEDULE_EXACT_ALARM` + 引导。

## 5. 闹钟策略细节

| 档位 | API | 权限 | Doze 行为 | 最差偏差 |
| --- | --- | --- | --- | --- |
| T30 | `setExactAndAllowWhileIdle(RTC_WAKEUP)` | `SCHEDULE_EXACT_ALARM` | 唤醒触发 | 秒级（非 Doze）/≤9 min 内可达 |
| T10 | 同上 | 同上 | 同上 | 同上 |
| T5 | `setAlarmClock()`，`AlarmClockInfo` 的 showIntent 指向首页 | 同上 | 退出 Doze 精确触发 | 秒级 |
| 降级 | `setAndAllowWhileIdle` | 无 | 维护窗口内触发 | 可达数十分钟 |

- `PendingIntent` 统一 `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`；提醒闹钟 requestCode = 1001，静默边界闹钟 = 1002（见 03 文档 4.1）。
- 每次重排前先 `cancel()`，保证 INV-2。
- Android 12+ 在撤销精确闹钟权限时会停止应用并删除已安排的精确闹钟。用户从系统设置返回或重新打开应用后，服务按当前权限恢复，缺少权限时使用不精确闹钟。
- `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 只在授予权限时发送。收到后重新查询能力，服务在运行则重排精确闹钟，服务未启动则尝试通过该广播启动前台服务。系统拒绝启动时，用户可重新打开应用恢复。 [Android 闹钟权限](https://developer.android.com/develop/background-work/services/alarms#exact-permission-declare) · [授权广播](https://developer.android.com/reference/android/app/AlarmManager#ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
- `setAlarmClock` 会让状态栏出现闹钟图标，属于用户可见的强提醒，仅在 ≤5% 时短暂出现，播报后即取消。

## 6. 进程回收、重启与升级

| 场景 | 处理 |
| --- | --- |
| 系统内存回收 | `START_STICKY` 重建 → `onStartCommand(null)` → 15 秒稳定延时后重新判定 |
| 用户划掉最近任务 | `stopWithTask=false` + `onTaskRemoved` 不停止；MIUI 仍需"后台锁定"配合 |
| 手机重启 | `BOOT_COMPLETED` → 启动服务 → 60 秒后重新判定（D-05） |
| 应用升级 | `MY_PACKAGE_REPLACED` → 重启服务 |
| 用户强行停止 | 无法恢复，诊断页明确提示"需手动打开一次" |
| 系统省电模式 | 服务继续运行，闹钟按降级策略；UI 提示"省电模式可能延迟提醒" |

`BootReceiver` 只做一件事：`startForegroundService`，把判断全部交给服务，避免在广播里读电量做决策（广播有 10 秒执行预算）。

不做 Direct Boot（`LOCKED_BOOT_COMPLETED` + device-protected storage）：`BOOT_COMPLETED` 在用户解锁后送达，对"老人手机"场景足够，省掉一套双存储逻辑。

```xml
<receiver android:name=".service.BootReceiver" android:exported="true" android:directBootAware="false">
    <intent-filter>
        <action android:name="android.intent.action.BOOT_COMPLETED"/>
        <action android:name="android.intent.action.MY_PACKAGE_REPLACED"/>
    </intent-filter>
</receiver>
<receiver android:name=".service.AlarmReceiver" android:exported="false"/>
```

## 7. 红米 Note / MIUI / HyperOS 适配

厂商层有三道额外闸门，任一未放行都会导致"看着在跑、实际被杀"：

| 闸门 | 表现 | 应用内引导 | 系统路径（随版本略有差异） |
| --- | --- | --- | --- |
| 自启动 | 开机后服务起不来 | 权限页一键跳转 | 设置 → 应用 → 应用管理 → 记得充电 → 权限 → 后台自启动（MIUI 13 及更早：手机管家 → 应用管理 → 权限 → 自启动管理） |
| 省电策略 | 后台被冻结、闹钟不触发 | 一键跳转"电池优化" | 设置 → 应用 → 应用管理 → 记得充电 → 省电策略 → 无限制 |
| 锁屏清理 | 锁屏 1 分钟后被杀 | 文案引导关闭 | 设置 → 省电与电池 → 应用智能省电 → 关闭"锁屏后清理内存"（或对本应用设为无限制） |
| 后台锁定 | 清理任务时被划掉 | 图示引导 | 最近任务 → 长按本应用卡片 → 锁定 |
| 通知 | 常驻通知不可见，无法判断存活 | 通知权限引导 | 设置 → 通知管理 → 记得充电 → 允许通知、设为低重要性（不响铃、不震动） |

跳转实现：电池优化首选 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`（系统白名单列表页，无需受限权限），仅在需要直接弹授权框时才用 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（其 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 属 Play 受限权限，本项目侧载不受审核约束，但仍以列表页为主路径）；应用详情用 `ACTION_APPLICATION_DETAILS_SETTINGS`（`package:` URI）；厂商专有页面用 `ComponentName` 显式跳转并 `try/catch`，失败则显示路径文案 + 图示，绝不因跳转失败崩溃。

**不做**：不尝试利用系统漏洞、不守护其他应用、不申请无障碍/设备管理员、不做"互相拉活"。这些会带来审核与安全风险，且超出范围。

## 8. 耗电预算

| 来源 | 估算 | 说明 |
| --- | --- | --- |
| 前台服务常驻（无 wakelock） | 0.2–0.5%/天 | 仅进程驻留与通知刷新 |
| 电池广播回调 | <0.1%/天 | 系统本就发出，回调只读整数 |
| 兜底轮询 120s（低电窗口 60s） | 0.1–0.3%/天 | 每次 <1 ms CPU |
| 精确闹钟唤醒（T30 约 48 次/天） | <0.1%/天 | 每次唤醒 ≤200 ms |
| 播报 8 秒 × 若干次 | 可忽略 | 音频解码功耗 |
| 合计目标 | **≤1%/天** | P9 用 `dumpsys batterystats` 实测校准 |

对齐原则：不持有长时 wakelock；播报期间仅持 15 秒 `PARTIAL_WAKE_LOCK` 保证音频不断，播完立即释放；不用 `FLAG_KEEP_SCREEN_ON`；不唤醒屏幕。

## 9. 可靠性验收指标

| 指标 | 目标 |
| --- | --- |
| 锁屏 8 小时监测连续性 | 电量读数更新间隔 ≤120 秒，无 >5 分钟空档 |
| Doze 中 30 分钟档实际间隔 | 30–40 分钟 |
| Doze 中 5 分钟档实际间隔 | 5–7 分钟（依赖精确闹钟权限） |
| 进程被杀后自恢复 | ≤60 秒 |
| 重启后恢复 | ≤90 秒（从解锁完成算起） |
| 充电停止延迟 | ≤5 秒 |
| 24 小时额外耗电 | ≤1%（默认档，灭屏待机） |
