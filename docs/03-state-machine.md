# 03 状态机

状态机是产品行为的唯一裁决者。所有播报、闹钟、通知都由 `GuardEngine.reduce(state, event, now)` 派生，禁止在服务或 UI 里另写 `if` 判断。

## 1. 状态定义

| 状态 | 含义 | 是否可能播报 | 是否有待发闹钟 |
| --- | --- | --- | --- |
| `DISABLED` | 守护开关关闭 | 否 | 否 |
| `MONITORING` | 正常运行，电量高于阈值（或电量未知待定） | 否 | 否 |
| `DEFERRED` | 已低于阈值但当前不可播报：身处免打扰时段，或免打扰刚结束的 60 秒稳定延时 | 否（绝不） | 是（指向免打扰结束或稳定延时到期） |
| `ALERTING` | 正在播报（连播 2 遍，≤8 秒） | 是 | 否（播报结束才排下一次） |
| `COOLDOWN` | 两次播报之间等待 | 否 | 是（指向 `nextDueAt`） |
| `CHARGING` | 已接入电源 | 否 | 否 |
| `FAULT` | 关键能力持续不可用（见 08） | 否 | 否 |

`degradeReasons`（精确闹钟不可用、通知权限缺失、厂商未放行）不是状态，而是附着在任意状态上的标记，只影响调度实现与提示，不改变状态机走向。

## 2. 事件

| 事件 | 来源 | 载荷 |
| --- | --- | --- |
| `Boot` | `BootReceiver` | — |
| `ServiceStart` / `ServiceDestroy` | `GuardService` | — |
| `UserEnable` / `UserDisable` | 设置页开关 | — |
| `BatteryChanged` | 粘性广播 `ACTION_BATTERY_CHANGED` / 轮询 | `level`, `plugged` |
| `PowerConnected` / `PowerDisconnected` | `ACTION_POWER_CONNECTED/DISCONNECTED` | — |
| `AlarmDue` | `AlarmReceiver` | `kind`（REMIND / QUIET_END / QUIET_START） |
| `AlertFinished` | 音频播放器回调 | `tier` |
| `Tick` | 服务内 60/120 秒节拍 | `now` |
| `SettingsChanged` | `SettingsRepository` | 新 `Settings` |
| `QuietEnter` / `QuietExit` | 由 `Tick`（60/120 秒）或 `AlarmDue(QUIET_START / QUIET_END)` 派生 | — |
| `AudioFailed` / `LevelUnavailable` | 平台层 | 原因码 |

## 3. 判定公式（纯函数）

```
tier(level, threshold):
    if level > threshold        -> null
    else if level <= 5          -> T5      // 间隔 5 分钟
    else if level <= 10         -> T10     // 间隔 15 分钟
    else                        -> T30     // 间隔 30 分钟

interval(T30)=30min, interval(T10)=15min, interval(T5)=5min

inQuiet(t, start, end):
    if !quietEnabled || start == end -> false        // 起止相同视为关闭（D-06）
    if start < end                   -> t >= start && t < end
    else                             -> t >= start || t < end
    // 22:00–08:00 即第二种：23:59 与 00:01 都在静默内

quietEndAt(t): 从 t 开始向后第一个等于 end 的时刻
nextDue(now, tier): now + interval(tier)
```

## 4. 转移表

| 当前 | 事件 | 守卫条件 | 动作（副作用） | 次态 |
| --- | --- | --- | --- | --- |
| 任意 | `UserDisable` | — | 停播报、取消闹钟、`UpdateNotification` | `DISABLED` |
| `DISABLED` | `UserEnable` / `Boot` / `ServiceStart` | — | 读电量、按下方规则排程、`UpdateNotification` | 按电量落到 `MONITORING`/`DEFERRED`/`CHARGING` |
| `MONITORING` | `BatteryChanged` | `level > threshold` 或 `plugged` | 无闹钟保持、`UpdateNotification` | `MONITORING` / `CHARGING` |
| `MONITORING` | `BatteryChanged` | `level <= threshold && !plugged && inQuiet` | `ScheduleAlarm(quietEndAt)` | `DEFERRED` |
| `MONITORING` | `BatteryChanged` | `level <= threshold && !plugged && !inQuiet` | `PlayPrompt(tier)`、`StopAudio` 若已在播 | `ALERTING` |
| `MONITORING` | `PowerConnected` | — | 取消闹钟 | `CHARGING` |
| `COOLDOWN` | `AlarmDue(REMIND)` | `!plugged && !inQuiet && level <= threshold` | `PlayPrompt(tier)` | `ALERTING` |
| `COOLDOWN` | `AlarmDue(REMIND)` | `inQuiet` | `ScheduleAlarm(quietEndAt)` | `DEFERRED` |
| `COOLDOWN` | `AlarmDue(REMIND)` | `plugged` | 取消闹钟 | `CHARGING` |
| `COOLDOWN` | `BatteryChanged` | 档位变得更紧急（如 T30→T10） | 取消旧闹钟、`PlayPrompt(新档)` | `ALERTING` |
| `COOLDOWN` | `BatteryChanged` | 同档或更缓和 | 保持 `nextDueAt` | `COOLDOWN` |
| `ALERTING` | `AlertFinished` | `!plugged` | `ScheduleAlarm(nextDue(tier))` | `COOLDOWN` |
| `ALERTING` | `AlertFinished` | `plugged` | 取消闹钟 | `CHARGING` |
| `ALERTING` | `PowerConnected` | — | `StopAudio`、取消闹钟 | `CHARGING` |
| `ALERTING` | `QuietEnter` | — | `StopAudio`（静默开始即刻止声）、`ScheduleAlarm(quietEndAt)` | `DEFERRED` |
| `ALERTING` | `BatteryChanged` | `level > threshold`（异常回升） | `StopAudio` | `MONITORING` |
| `DEFERRED` | `QuietExit` | `level <= threshold && !plugged` | `ScheduleAlarm(now + 60s, QUIET_END)` | `DEFERRED` |
| `DEFERRED` | `QuietExit` | 否则 | 取消闹钟 | `MONITORING` |
| `DEFERRED` | `AlarmDue(QUIET_END)` | `level <= threshold && !plugged` | `PlayPrompt(tier)` | `ALERTING` |
| `DEFERRED` | `PowerConnected` | — | 取消闹钟 | `CHARGING` |
| `DEFERRED` | `BatteryChanged` | `level > threshold` | 取消闹钟 | `MONITORING` |
| `CHARGING` | `PowerDisconnected` | `level <= threshold && inQuiet` | `ScheduleAlarm(quietEndAt)` | `DEFERRED` |
| `CHARGING` | `PowerDisconnected` | 低电、非静默、距上次播报 ≥5 分钟 | `PlayPrompt(tier)` | `ALERTING` |
| `CHARGING` | `PowerDisconnected` | 低电、非静默、距上次播报 <5 分钟 | `ScheduleAlarm(lastAlert + interval)` | `COOLDOWN` |
| `CHARGING` | `PowerDisconnected` | 电量高于阈值 | — | `MONITORING` |
| 任意 | `SettingsChanged` | 阈值变严致当前已低于新阈值，且 `!plugged && !inQuiet` | 立即 `PlayPrompt(tier)` | `ALERTING` |
| 任意 | `SettingsChanged` | 阈值变严但 `plugged` 或 `inQuiet` | 停播报（若在播）、按落位条件排程或取消闹钟 | `CHARGING` / `DEFERRED` |
| 任意 | `SettingsChanged` | 其他（音量、免打扰等） | 重算 `nextDueAt` 与静默归属 | 对应状态 |
| 任意 | `LevelUnavailable` 连续 5 次 | — | `Log`、`UpdateNotification` | `FAULT` |
| `FAULT` | `BatteryChanged` 恢复 | — | 清除标记 | 按电量落到对应状态 |
| 任意 | `Boot` | — | 丢弃运行时状态（保留 `lastAlertAt` 防连播）、读电量、60 秒稳定延时后落位（D-05）；落 `DEFERRED` 时排 `quietEndAt` | `MONITORING`/`DEFERRED`/`CHARGING` |
| 任意 | `ServiceStart`（进程被重建） | 无 `Boot` | 同 `Boot`，稳定延时 15 秒；落 `DEFERRED` 时排 `quietEndAt` | 同上 |

**优先级**：`plugged` > `inQuiet` > 电量档位。即插电永远最先判定，静默永远压过播报。

### 4.1 静默边界守卫（必做，防夜间误播）

`Tick` 最长 120 秒一次，只靠节拍无法保证 22:00:00 精确止声。因此进入低电后必须同时满足两条：

1. **边界闹钟**：排下一次提醒时，若「静默开始时刻」早于 `nextDueAt`，额外排一个 `AlarmDue(QUIET_START)` 闹钟（独立 `requestCode`=1002）。到期即产生 `QuietEnter`：立即止声、转 `DEFERRED`、排 `quietEndAt`。
2. **8 秒播报窗口守卫**：任何 `PlayPrompt` 前判断 `[now, now + 8s]` 是否与静默区间相交；相交则不播报，直接转 `DEFERRED` 并排 `quietEndAt`，记 `ALERT_SKIPPED_QUIET`。

允许的偏差：若恰好在静默开始前不足 8 秒进入低电，则本次不播，等到 `quietEndAt` 之后（宁可少播一次，也不在 22:00 之后出声）。

3. **`QuietExit` 早到守卫**：`QuietExit` 早到（仍处静默）时按 `QuietEnter` 处理并丢弃该事件，避免排出落在静默区间的闹钟（INV-6）。

## 5. 不变量

| 编号 | 不变量 | 检查方式 |
| --- | --- | --- |
| INV-1 | `ALERTING` 时必有 `tier != null` 且 `level <= threshold` | 单测断言 |
| INV-2 | 全局最多一个提醒闹钟（`requestCode`=1001）与至多一个静默边界闹钟（1002），二者互不覆盖 | `AlarmScheduler` 内部断言 |
| INV-3 | `CHARGING` / `DISABLED` / `FAULT` 时 `nextDueAt == null` 且无闹钟 | 单测 |
| INV-4 | `DEFERRED` 时绝不调用 `PlayPrompt` | 单测 + 服务层断言 |
| INV-5 | `COOLDOWN` 的 `nextDueAt - now ∈ (0, 31 分钟]`（仅约束提醒节奏状态，不约束 `DEFERRED` 的静默等待） | 单测 |
| INV-6 | 免打扰期间所有闹钟落在 `quietEnd` 之后 | 单测（跨午夜） |
| INV-7 | 播报不重叠，`AudioAnnouncer` 单实例 | 断言 `isPlaying` |
| INV-8 | 每次状态变化都产生 `UpdateNotification` | 单测统计副作用 |
| INV-9 | `DEFERRED` 时必有闹钟，到期时刻 = `quietEndAt` 或「静默结束后 60 秒」，且不落在静默区间内 | 单测（覆盖所有进入 `DEFERRED` 的路径） |
| INV-10 | 任何 `PlayPrompt` 的播报窗口 `[now, now+8s]` 与静默区间不相交 | 单测 + 服务层断言 |

## 6. 重启与进程重建

- 关机重启：`BOOT_COMPLETED` → 启动服务 → 丢弃运行时状态（保留 `lastAlertAt` 防连播），按当前电量/电源/静默重新落位；若 `level <= threshold` 且非静默，经 60 秒稳定延时后播报一次（D-05），随后按档位继续；若落在静默内则直接 `DEFERRED` 并排 `quietEndAt`（INV-9）。
- 进程被回收后由系统重建：`START_STICKY` 触发 `onStartCommand(null)`，15 秒稳定延时后同 `Boot` 处理。
- `lastAlertAt` 落盘并配合开机计数校验，避免重启瞬间连播两次。
- 稳定延时用 `COOLDOWN + REMIND(1001)` 表达（重启 60 秒、进程重建 15 秒），不新增事件种类。
- 被用户"强行停止"或"清除数据"后，系统不再派发广播，任何方案都无法自恢复——这是唯一需要人工重新打开的边界，写进权限引导与验收说明。

## 7. 边界样例（必须全部有单测）

| # | 场景 | 期望 |
| --- | --- | --- |
| E1 | 21%→20%，非静默，未充电 | 立即 `ALERTING`（≤10s），T30 |
| E2 | T30 播报后 10 分钟，19% | 保持 `COOLDOWN`，不播报 |
| E3 | 播报后 31 分钟仍未充电，18% | `AlarmDue` → 再次播报 |
| E4 | 20% 播报后 5 分钟降到 9% | 档位升级 → 立即播报，重置为 T10 |
| E5 | 21:59 播报中，22:00 到 | 立即止声，`DEFERRED`，闹钟指向 08:00 |
| E6 | 静默中 3% 持续 6 小时 | 全程 0 次播报、0 次响铃 |
| E7 | 07:59 静默中，08:00 仍 3% | 08:01 播报一次，随后 T5 节奏 |
| E8 | 播报中插电 | ≤5 秒止声，`CHARGING`，无闹钟 |
| E9 | 充电中 3% | 不播报 |
| E10 | 拔电，3%，距上次播报 8 分钟 | 立即播报 |
| E11 | 拔电，3%，距上次播报 1 分钟 | 不立即播报，5 分钟后播报 |
| E12 | 重启，5%，非静默 | 60 秒后播报一次，T5 |
| E13 | 阈值改为 30%，当前 25% | 立即播报，T30 |
| E14 | 阈值改为 10%，当前 15% | 立即退出低电，取消闹钟 |
| E15 | 免打扰起止设为相同时间 | 视为无免打扰，按普通节奏播报 |
| E16 | 23:59 与 00:01 | 两者均 `inQuiet == true` |
| E17 | 电量读不到连续 5 次 | `FAULT`，恢复后自动回到监测 |
| E18 | `DISABLED` 期间到达旧闹钟 | 忽略并清除闹钟 |
| E19 | 21:59:55 低电，准备播报（需 8 秒） | 守卫判定将跨入静默 → 不播报，`DEFERRED`，闹钟指向 08:00 |
| E20 | `COOLDOWN` 下次 22:20 到期，静默 22:00 开始 | 入 `COOLDOWN` 时即排 `QUIET_START` 边界闹钟；22:00 转 `DEFERRED` 并取消提醒闹钟 |
| E21 | 静默期间重启（05:00 低电） | 落 `DEFERRED` 且排 `quietEndAt`（INV-9）；08:00 后经 60 秒延时报一次 |
| E22 | 音频二次失败 | 进入 FAULT，通知显示「监测异常」，5 分钟后自愈重试 |
| E23 | 进程重建（ServiceStart） | 15 秒稳定延时后落位；距 lastAlertAt 不足 5 分钟不连播 |

## 8. 伪代码

```kotlin
fun reduce(s: GuardState, e: GuardEvent, now: Instant): Transition = when (e) {
    is GuardEvent.BatteryChanged -> battery(s, e, now)
    is GuardEvent.PowerConnected   -> charging(s)
    is GuardEvent.PowerDisconnected-> unplugged(s, now)
    is GuardEvent.AlarmDue         -> alarmDue(s, e, now)
    is GuardEvent.AlertFinished    -> finished(s, now)
    is GuardEvent.QuietEnter       -> quietEnter(s, now)
    is GuardEvent.QuietExit        -> quietExit(s, now)
    is GuardEvent.SettingsChanged  -> reevaluate(s, e.settings, now)
    is GuardEvent.UserDisable      -> disabled(s)
    else                           -> Transition(s, listOf(GuardEffect.UpdateNotification))
}
// 关键实现要求：任何分支都必须 (1) 显式给出 nextDueAt (2) 产出 UpdateNotification
// (3) phase 变为 CHARGING/DISABLED/FAULT 时清空 nextDueAt 并产出 CancelAlarm；
//     phase 变为 DEFERRED 时必须新排或保留指向 quietEndAt 的闹钟（INV-9）
```