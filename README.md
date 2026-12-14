# 记得充电 · ChargeGuard

> 给不常玩手机的长辈用的低电量语音守护。装一次、设一次，之后电量低了它会用普通话提醒「记得充电」。

**下载**：[`ChargeGuard-1.0.0.apk`](dist/ChargeGuard-1.0.0.apk)（1.3 MB，Android 8.0+，debug 签名，说明见[安装](#安装)）

![Platform](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.x-7F52FF?logo=kotlin&logoColor=white)
![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)
![No network](https://img.shields.io/badge/network-none-success)
![License](https://img.shields.io/badge/license-MIT-blue)

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/home-light-100.png" width="210"><br><sub>首页：电量环 + 一句状态</sub></td>
    <td align="center"><img src="docs/screenshots/settings-light-100.png" width="210"><br><sub>设置：阈值 / 音量 / 免打扰 / 守护</sub></td>
    <td align="center"><img src="docs/screenshots/permission-light-100.png" width="210"><br><sub>权限：三项一键跳转</sub></td>
    <td align="center"><img src="docs/screenshots/diagnostics-light-100.png" width="210"><br><sub>诊断：状态机、闹钟、日志</sub></td>
  </tr>
</table>

> 截图由 Compose 截图测试渲染（1080×2400），不是真机截屏；本文只选浅色主题，深色版与 200% 字号版同目录可选，见 [`docs/screenshots`](docs/screenshots)。

## 它解决什么问题

老人家的手机常年静音、塞在包底，白天刷视频刷到 20% 以下才想起来充电。系统那条低电通知一亮就灭，锁屏看不见、划一下就没了，第二天打电话过去是关机。

ChargeGuard 的做法很土但有效：**把「该充电了」当成闹钟处理**。

- 走闹钟音频流（`STREAM_ALARM`）：静音、振动、媒体音量为 0 都照响，这是通知音做不到的。
- 分三档越紧张越频繁：≤20% 每 30 分钟、≤10% 每 15 分钟、≤5% 每 5 分钟，每次连播两遍。
- 插上电立刻闭嘴，拔了电按剩余电量重新排队。
- 重启、被系统杀进程，自己回来，不需要老人再点一次。

## 功能

- **三档分级提醒**：阈值 5%–50%（步长 5%），档位间隔固定不可单独改。
- **独立提醒音量**：10–100，下限 10 防止被误设成静音；播报前写入闹钟流，播完约 3 秒恢复。
- **免打扰时段**：默认 22:00–08:00，可改可关；与系统勿扰联动判断。
- **试听**：走真实播报链路（同一套音量、同一套声道），退出设置页即停，不改动提醒节奏。
- **充电即停**：播报中插电 ≤1 秒止声，转 `CHARGING`，闹钟清空。
- **自恢复**：开机 60 秒稳定后重新评估；进程被重建 15 秒后恢复；时间/时区变更重算下一次触发。
- **诊断页**：当前状态、待触发闹钟、三项权限、事件日志（可导出，导出前脱敏）。
- **完全离线**：清单里没有 `INTERNET` 权限，物理上无法外传。

## 界面

首页只做一件事：把电量和一个状态句摆到最大。老人不需要理解「前台服务」「精确闹钟」，只需要知道现在是不是「守护中」。

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/home-light-200.png" width="200"><br><sub>首页 · 200% 字号</sub></td>
    <td align="center"><img src="docs/screenshots/settings-light-200.png" width="200"><br><sub>设置 · 200% 字号</sub></td>
    <td align="center"><img src="docs/screenshots/permission-light-200.png" width="200"><br><sub>权限 · 200% 字号</sub></td>
    <td align="center"><img src="docs/screenshots/diagnostics-light-200.png" width="200"><br><sub>诊断 · 200% 字号</sub></td>
  </tr>
</table>

## 它是怎么做到的

### 状态机：7 个状态，纯函数内核

| 状态 | 含义 |
| --- | --- |
| `DISABLED` | 守护关闭，不排闹钟、不播报 |
| `MONITORING` | 正常监测，按档位排队下一次提醒 |
| `DEFERRED` | 处在免打扰/静默窗口，推迟到窗口结束 + 60 s |
| `ALERTING` | 正在播报，窗口上限 8 s |
| `COOLDOWN` | 播报完冷却，等待下一档间隔 |
| `CHARGING` | 充电中暂停，拔电后重评估 |
| `FAULT` | 降级：电量连续 5 次读不到，或音频连续 2 次失败 |

`domain/` 是纯 Kotlin，不 import 任何 Android 类，状态迁移、档位公式、免打扰判定、下次触发时间全部能在 JVM 上直接测：**224 个单元测试，JaCoCo 分支覆盖门槛 100%**（构建内置，不达标即失败）。

### 为什么用闹钟而不是通知

| | 通知音 | 闹钟流（本项目） |
| --- | --- | --- |
| 静音 / 振动模式 | 不响 | 照响 |
| 媒体音量 0 | 不响 | 照响 |
| 系统勿扰（允许闹钟） | 被拦 | 可穿透 |
| 能否准点 | 受限于通知调度 | `setExactAndAllowWhileIdle` / `setAlarmClock` |

T30 / T10 用 `setExactAndAllowWhileIdle`，T5 用 `setAlarmClock`（系统状态栏会显示闹钟图标，优先级最高）。没有精确闹钟权限时降级为 `setAndAllowWhileIdle`，并在状态里挂 `EXACT_ALARM_DENIED` 标记，诊断页可见。

### 后台可靠性

- **前台服务**（`foregroundServiceType="specialUse"`）+ 常驻通知，实时显示电量与状态。
- **事件驱动优先**：监听 `BATTERY_CHANGED`；低电窗口 60 s、常规 120 s 兜底轮询，防止广播丢失。
- **音量恢复有日志兜底**：写入前把「原值 + 目标值」落到 DataStore，进程中途被杀，下次启动仍能恢复，不会把老人的闹钟音量永久改掉。
- **音量不被覆盖**：播报中用户手调，则以手调值为准，恢复逻辑跳过并记 `VOLUME_RESTORE_SKIPPED`。

### 勿扰的边界

系统勿扰不是「开/关」两态。应用读取 `NotificationManager` 的当前策略：`FILTER_PRIORITY` 且 `PRIORITY_CATEGORY_ALARMS` 允许 → 照常播；被屏蔽 → 设置页顶部直接给一句「系统勿扰已屏蔽语音提醒。请在系统勿扰设置中允许闹钟。」，而不是等用户发现「怎么没声音」。

## 权限

| 权限 | 用途 | 拒绝后 |
| --- | --- | --- |
| `POST_NOTIFICATIONS` | 常驻状态通知 | 看不到状态，监测仍继续 |
| `SCHEDULE_EXACT_ALARM` | 准点触发 | 降级为非精确，提醒可能延迟 |
| `FOREGROUND_SERVICE` / `..._SPECIAL_USE` | 长期后台监测 | 服务容易被系统回收 |
| `RECEIVE_BOOT_COMPLETED` | 开机自动恢复 | 重启后要手动打开一次 |
| `WAKE_LOCK` | 播报期间保持唤醒 | 个别机型播报被打断 |
| `MODIFY_AUDIO_SETTINGS` | 写入闹钟音量 | 音量设置不生效 |

不需要、也没有申请：网络、定位、通讯录、存储、相机、麦克风。

## 安装

直接下载：[`dist/ChargeGuard-1.0.0.apk`](dist/ChargeGuard-1.0.0.apk) —— 1,325,423 B，SHA-256 `fed7f0923ab7ec96dddcdb8771d41df8650902c3bdc1f4d713b796faa7860ffe`，校验文件见 [`dist/SHA256SUMS.txt`](dist/SHA256SUMS.txt)。传到手机点开安装即可。

> **签名说明**：这是 `assembleRelease`（R8 + 资源压缩）的产物，但沿用 **debug keystore** 签名，适合自用和尝鲜，不要当正式发行版分发。正式签名（P10-b）会在密钥与密码落定后重新出包并覆盖这个入口。
>
> 该包与真机验收用的安装包逐字节一致（SHA-256 相同），已在 测试机（Android 14）上跑过 P9 批 1 基础项与批 2 可闻性验收。

也可以自己构建：

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

装好后按应用内权限页把三项开齐（通知、精确闹钟、电池优化白名单），红米/HyperOS 还要额外给自启动和后台锁定，见 [安装与使用说明](docs/install-guide.md)。

## 构建

| 项 | 值 |
| --- | --- |
| JDK | 17（`sourceCompatibility = 17`） |
| Gradle | 8.9（wrapper 固定），AGP 8.x |
| Android SDK | compileSdk 35 / build-tools 35.0.0 / minSdk 26 / targetSdk 35 |
| 依赖 | 仅 AndroidX + Compose + DataStore，无第三方 SDK |

```bash
./gradlew :app:testDebugUnitTest          # 单元测试 + JaCoCo 门槛
./gradlew :app:lintDebug                  # 0 error 视为通过
./gradlew :app:assembleRelease            # R8 + 资源压缩
sh tools/check-no-network.sh              # 无网络三查，输出 RESULT: PASS
```

`settings.gradle.kts` 里带了阿里云 Google 镜像，国内网络可直连；换环境时把镜像仓库去掉即可。

## 项目结构

```
app/src/main/java/com/chargeguard/
├── domain/      纯逻辑：状态机、档位策略、免打扰、下次触发时间（无 Android 依赖）
├── platform/    Android 适配：闹钟、音频、勿扰、电量、权限、音量恢复
├── service/     前台服务、广播接收器、冷启动、通知
├── data/        设置持久化、事件日志、日志导出
└── ui/          Compose 页面：首页 / 设置 / 权限 / 诊断
```

## 设计文档

需求、架构、状态机、可靠性、音频、UI、权限、异常、测试、风险、验收、阶段计划、决策记录齐全，代码改动前先改文档：

| 文档 | 内容 |
| --- | --- |
| [01 产品需求](docs/01-product-requirements.md) | 背景、用户、FR-01…FR-12、范围边界 |
| [02 技术架构](docs/02-architecture.md) | 分层、组件职责、数据流、构建约束 |
| [03 状态机](docs/03-state-machine.md) | 7 状态、事件、转移表、不变量、边界样例 |
| [04 后台运行机制](docs/04-background-reliability.md) | Android 限制矩阵、Doze、厂商适配、耗电预算 |
| [05 提醒与音频](docs/05-reminder-audio.md) | 播报链路、闹钟流路由、音量模型 |
| [06 UI/UX](docs/06-ui-ux.md) | 设计令牌、四页规格、文案清单、无障碍 |
| [07 权限管理](docs/07-permissions.md) | 权限清单、跳转流程、厂商入口 |
| [08 异常处理](docs/08-error-handling.md) | 降级矩阵、恢复策略、本地日志 |
| [09 测试方案](docs/09-test-plan.md) | 测试分层、真机矩阵、浸泡与耗电 |
| [10 风险登记](docs/10-risks.md) | 风险、影响、缓解、待实测假设 |
| [11 验收标准](docs/11-acceptance.md) | 逐条可判定的验收项 |
| [12 阶段计划](docs/12-roadmap-phases.md) | P0–P10 目标、范围、准入条件 |
| [13 设计决策](docs/13-decisions.md) | D-01…D-18 决策与备选方案 |
| [安装与使用说明](docs/install-guide.md) | 面向家人的安装步骤 |

## 验证状态

| 项 | 状态 |
| --- | --- |
| 单元测试 / lint / 无网络检查 | 224 个用例通过、lint 0 error、`RESULT: PASS` |
| P0–P8 阶段自测 | 全部通过 |
| 真机（测试机，Android 14 AOSP） | 基础项 9/9、可闻性 8 项通过；精确闹钟相关项因 ROM 特性记 `blocked` |
| 红米 Note（MIUI 12–14 / HyperOS） | **未执行**，矩阵待补 |
| 72 小时浸泡 / 耗电 | **未执行** |
| 正式签名 + Release 真机 smoke | **未完成**（P10-b） |

### 已知限制

- **部分 ROM 的精确闹钟授权与 API 脱钩**：在测试机上出现过 `canScheduleExactAlarms()` 返回 true、但 appop 为 deny、系统开关灰不可点的情况。应用侧无法证伪，只能如实转发 API 结果；计划中的缓解是「触发时刻偏差 > 2 分钟记 `ALARM_LATE`」自检。风险登记见 [10 风险](docs/10-risks.md) 的 R-20。
- **厂商后台策略**：MIUI/HyperOS 的自启动、省电策略、锁屏清理需要人工放行，应用只能检测 `OEM_UNRESTRICTED_MISSING` 并提示。
- 只提供中文界面（`resourceConfigurations = "zh"`），这是产品取舍，不是遗漏。

## 隐私

- **无网络权限**：清单不含 `INTERNET` / `ACCESS_NETWORK_STATE`。
- **本地数据**：只有设置项、上次播报时间、开机计数、事件日志（时间/事件码/等级/电量），不含个人信息。
- **不随备份外流**：`allowBackup=false`，并用 `data_extraction_rules.xml` / `backup_rules.xml` 排除全部域的云备份与换机迁移。
- **卸载即清**：无服务器留存、无第三方 SDK、无广告 ID。

## 路线图

- [x] P0–P8：骨架、纯逻辑内核、电量采集与前台服务、播报链路、调度可靠性、设置、UI、权限与厂商适配、异常与诊断
- [ ] P9：真机矩阵（红米 Note / HyperOS）、72 小时浸泡、耗电达标
- [ ] P10-b：正式签名密钥、Release 包真机 smoke、安装说明补图

## 贡献

Issue 和 Pull Request 都欢迎。改动请遵循仓库里的施工纪律：**先改文档、再改代码**；`domain/` 不引入 Android 依赖；不新增网络权限、第三方统计、账号体系或云服务。

## License

[MIT](LICENSE)