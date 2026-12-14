# 09 测试方案

## 1. 测试分层

| 层 | 范围 | 工具 | 通过标准 |
| --- | --- | --- | --- |
| L1 单元 | `domain/**` 全部纯逻辑 | JUnit4 + `coroutines-test` | 分支覆盖 100%，E1–E21 全绿 |
| L2 服务集成 | `GuardService` 与平台适配器（假实现） | JUnit + 手工 `FakeClock`/`FakeBattery` | 状态流与副作用序列断言通过 |
| L3 UI | 四个页面渲染与交互 | Compose UI Test | 关键路径与文案断言通过 |
| L4 真机场景 | 系统行为、厂商策略、音频可闻 | 红米 Note 实机 + adb | 场景矩阵全通过 |
| L5 浸泡 | 72 小时连续运行与耗电 | 实机 + `batterystats` | 耗电 ≤1%/24h，0 次误播报 |

L1/L2/L3 必须在每次提交后本地全绿；L4/L5 在每个阶段末与 P9 执行。

## 2. L1 单元用例（必须存在）

| 组 | 用例 |
| --- | --- |
| 档位 | 21/20/15/11/10/6/5/1/0 各点档位；阈值 5/20/30/50 边界；`level > threshold` 返回 null |
| 免打扰 | 22:00–08:00 的 21:59/22:00/23:59/00:00/07:59/08:00/08:01；起止相同；起 < 止（如 12:00–14:00）；关闭状态 |
| 间隔 | T30=30min、T10=15min、T5=5min；`nextDue` 永不早于 now；落入静默时顺延到 `quietEnd` |
| 状态转移 | 03 文档 E1–E21 逐条 |
| 不变量 | INV-1…INV-10 在随机事件序列（1000 次 fuzz）后仍成立 |
| 重启 | `Boot` 丢弃运行时状态；60 秒延时；`lastAlertAt` 防连播 |
| 时间异常 | 时间回拨、时区变更、跨月跨年 |
| 设置 | 阈值越界 clamp；音量越界 clamp；间隔行数值随阈值变化 |

fuzz 测试要求：随机生成 `BatteryChanged/PowerConnected/PowerDisconnected/Tick/QuietEnter/QuietExit/AlarmDue(含 QUIET_START/QUIET_END)/AlertFinished` 序列，断言"静默期间 0 次 `PlayPrompt`、充电期间 0 次 `PlayPrompt`、播报窗口不落在静默区间、任意时刻 ≤1 个提醒闹钟"。

## 3. L4 场景矩阵

| # | 场景 | 操作 | 期望 |
| --- | --- | --- | --- |
| S1 | 首次触发 | `dumpsys battery set level 21` → `set level 20` | ≤10s 播报，通知变 `下次提醒 HH:mm` |
| S2 | 分级切换 | 20% 播报后 `set level 9` | 立即再播报，间隔变 15 分钟 |
| S3 | 充电即停 | 播报中 `set ac 1` | ≤5s 止声，通知 `充电中`，`dumpsys alarm` 无本应用闹钟 |
| S4 | 拔电重判 | `set ac 0` 且 3% | 按冷却规则播报（≥5 分钟后） |
| S5 | 免打扰静默 | 设 22:00–08:00，改系统时间至 23:00，3% | 6 小时内 0 次播报、0 次响铃 |
| S6 | 免打扰结束 | 时间到 08:00，仍 3% | 2 分钟内播报一次 |
| S7 | Doze 中 30 分钟档 | `deviceidle force-idle`，20% | 实际间隔 30–40 分钟 |
| S8 | Doze 中 5 分钟档 | `force-idle`，5% | 实际间隔 5–7 分钟（有精确闹钟权限） |
| S9 | 精确闹钟未授权、撤销及恢复 | 先在未授权状态打开应用。再授予权限，确认服务已排精确闹钟后，从系统设置撤销。记录进程与闹钟，再返回或重新打开应用。最后验证重新授权。 | 初次未授权时以不精确闹钟运行。实际撤销时系统停止应用并取消精确闹钟，回前台后 ≤5 秒恢复降级并保留设置。重新授权后恢复精确调度（AC-R04、AC-A04）。 |
| S10 | 锁屏长时 | 灭屏 8 小时 | 电量读数空档 ≤5 分钟，无 ANR |
| S11 | 进程被杀 | `am kill com.chargeguard` | ≤60s 服务重建，状态恢复 |
| S12 | 重启 | `adb reboot` | ≤90s 恢复守护，低电时 60 秒后播报一次 |
| S13 | 升级安装 | `adb install -r` | 服务恢复，设置保留 |
| S14 | 强停 | 设置中强行停止 | 记录不可恢复，文档说明 |
| S15 | 静音可闻 | 静音模式 + 媒体音量 0 | 完整听到两遍 |
| S16 | DND | 开启勿扰（允许闹钟） | 仍出声 |
| S17 | DND 屏蔽闹钟 | 开启系统勿扰，关闭“允许闹钟”，返回设置页并点试听。重新允许闹钟后再回到设置页。 | 屏蔽时无声，提醒音量下方提示允许闹钟。重新允许后恢复可闻，确认允许时清除提示。优先策略不可读时保留核对设置的提示（AC-F13）。 |
| S18 | 通话中到期 | 来电期间触发 | 焦点拒绝，30s 后重试 |
| S19 | 时间回拨 | 手动把时间调早 2 小时 | 不连播，重算下次时间 |
| S20 | 时区变更 | 改时区 | 免打扰归属重算，无异常播报 |
| S21 | 低内存 | 后台塞满应用 | 服务优先存活；被杀则自恢复 |
| S22 | 省电模式 | 开启系统省电 | 仍工作；有降级提示 |
| S23 | 电量未知 | 模拟读取失败 | 显示 `--` / `监测异常`，恢复后自动回正常 |
| S24 | 阈值调严 | 25% 时把阈值改为 30% | 立即播报 |
| S25 | 通知权限关闭 | 关闭通知 | 播报照常，状态图标红点 |
| S26 | 静默边界守卫 | 21:59:50 降到 20%，静默 22:00 开始 | 播报在 22:00 前结束或直接不播；22:00–08:00 之间 0 次出声 |

## 4. adb 命令备忘（`tools/scenarios/` 下按 S 编号落成脚本）

```bash
# 电量与电源
adb shell dumpsys battery set level 20
adb shell dumpsys battery set ac 1        # 插电；0 为拔电
adb shell dumpsys battery reset

# Doze / 待机桶（前置：灭屏、未充电，否则 force-idle 不生效）
adb shell dumpsys deviceidle force-idle
adb shell dumpsys deviceidle unforce
adb shell am set-standby-bucket com.chargeguard rare

# 闹钟与权限
adb shell dumpsys alarm | grep -i chargeguard
adb shell pidof com.chargeguard
adb shell dumpsys activity services com.chargeguard
# S9 的开启和撤销从系统设置操作，采集撤销前、撤销后、重开后及重新授权后的证据。

# 开机与 Android 15 FGS 限制
adb reboot                                   # 开机场景以真实重启为准
# BOOT_COMPLETED 属 protected broadcast，普通 adb shell 发送会被 SecurityException 拒绝；
# 下面这条仅在工程机/root 环境可用，不作为开机验证手段
adb shell am broadcast -a android.intent.action.BOOT_COMPLETED -p com.chargeguard
adb shell am compat enable FGS_BOOT_COMPLETED_RESTRICTIONS com.chargeguard

# 进程与耗电
adb shell am kill com.chargeguard
adb shell dumpsys batterystats --charged com.chargeguard | head -80
```

时间相关场景（S5/S6/S19/S20）需在系统设置里手动改时间/时区，脚本只负责记录。

## 5. 真机矩阵（P9 必测）

| 机型 | 系统 | 关键验证 |
| --- | --- | --- |
| Redmi Note 9 | Android 10 / MIUI 12 | 无 FGS 类型要求、旧版自启动路径 |
| Redmi Note 11 | Android 12 / MIUI 13 | 精确闹钟权限引导、FGS 启动限制（12 起） |
| Redmi Note 12 | Android 13 / HyperOS 1 | 通知运行时权限、specialUse 类型 |
| Redmi Note 13 | Android 14 / HyperOS 2 | 精确闹钟默认拒绝、FGS 类型强制 |
| Redmi Note 14（或同级） | Android 15 / HyperOS 3 | `BOOT_COMPLETED` FGS 限制、specialUse |

每台记录：是否需手动放行三项厂商设置、进程存活时长、实际提醒间隔、静音可闻与否。

## 6. 72 小时浸泡

- 条件：满电、灭屏、锁屏、不充电、不开省电模式、正常插卡待机（不飞行）。
- 每日固定时刻截图电量、导出 `batterystats` 片段、检查日志有无异常码。
- 夜间 22:00–08:00 段必须 0 次播报（用日志与录音核对）。
- 允许在浸泡中插入一次"降到 20% 触发播报"与一次"插电停止"的人为事件，其余保持静止。

## 7. 耗电测量方法

1. 基线：关闭守护（`guardEnabled=false`）静置 8 小时，记录电量差 `ΔA`。
2. 实验：开启守护并把阈值设为最小值 5%（满电静置 8 小时不会掉到 5%，因此不触发播报，排除音频干扰）静置 8 小时，记录 `ΔB`。
3. 额外耗电 = `ΔB − ΔA`，换算到 24 小时。
4. 同时用 `batterystats` 核对：本应用 `Wake lock` 总时长 ≤ max(10 分钟, 播报次数×15 秒 + 60 秒)/24h（每次播报固定持锁 15 秒）、`Alarm` 唤醒次数 ≤60/24h、前台服务时长 = 全程。
5. 通过标准：额外耗电 ≤1%/24h，且 wakelock 无泄漏（无 15 秒以上的残留锁）。

## 8. 通过标准汇总

| 层 | 标准 |
| --- | --- |
| L1 | 全绿，分支覆盖 100%，fuzz 不违不变量 |
| L2 | 状态流与副作用序列全部断言通过 |
| L3 | 四页渲染无异常，文案与状态映射一致 |
| L4 | S1–S26 全通过。S9 按无授权启动、系统撤销、回前台和重新授予的各阶段判定。S17 允许系统屏蔽声音，须有提示。S14 按强停后的手动恢复判定。 |
| L5 | 72h 无崩溃/ANR，耗电 ≤1%/24h，夜间 0 误播 |
