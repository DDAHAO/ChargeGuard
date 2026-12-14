# 07 权限管理

原则：**只申请能直接支撑"低电语音提醒"的权限**，每项都要能说清"不给会怎样"。

## 1. 权限清单

| 权限 | 级别 | 用途 | 不授予的后果 | 申请时机 |
| --- | --- | --- | --- | --- |
| `FOREGROUND_SERVICE` | 普通（自动） | 运行常驻监测服务 | 无法后台监测 | 无需申请 |
| `FOREGROUND_SERVICE_SPECIAL_USE` | 普通（自动） | 声明 `specialUse` 类型（Android 14+ 必需） | 服务启动抛异常 | 无需申请 |
| `POST_NOTIFICATIONS` | 运行时（Android 13+） | 显示常驻状态通知 | 前台服务仍可运行，但通知不可见，用户无法确认是否在守护（系统任务管理器仍可见） | 首次启动、进入权限页 |
| `RECEIVE_BOOT_COMPLETED` | 普通（自动） | 开机自动恢复守护 | 重启后需手动打开应用 | 无需申请 |
| `SCHEDULE_EXACT_ALARM` | 特殊应用访问（Android 12+） | 精确闹钟唤醒（5 分钟档必需） | 降级为不精确闹钟，提醒可能延迟 10–60 分钟 | 首次启动、权限页 |
| `WAKE_LOCK` | 普通（自动） | 播报 15 秒内保持 CPU | 播报可能被截断 | 无需申请 |
| `MODIFY_AUDIO_SETTINGS` | 普通（自动） | 临时提升闹钟流音量 | 只能按系统当前音量播放，可能太轻 | 无需申请 |

v1 **不声明** `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（权限仍 7 项）。P7.1 裁决：**不声明该受限权限，只走列表页**——电池优化跳转只走 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` 白名单列表页 → 应用详情 → 路径文案；**不再保留** `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 候选（未声明权限时发送该 Intent 多半直接 `SecurityException`，白记一次失败、白降一档）。

**绝不申请**：`INTERNET`、`ACCESS_NETWORK_STATE`、定位、通讯录、短信、存储、相机、麦克风、无障碍服务、设备管理员、`USE_EXACT_ALARM`、`SYSTEM_ALERT_WINDOW`、读取使用情况统计。

`USE_EXACT_ALARM` 虽安装即授予，但按官方说明仅限闹钟/日历类应用且受 Play 政策约束（[Schedule alarms](https://developer.android.com/develop/background-work/services/alarms)），本项目走 `SCHEDULE_EXACT_ALARM` + 用户引导，不赌政策。

## 2. 检测方法

| 项 | API | 备注 |
| --- | --- | --- |
| 通知 | `NotificationManagerCompat.areNotificationsEnabled()` | 每次 `onResume` 检测 |
| 精确闹钟 | `AlarmManager.canScheduleExactAlarms()` | Android 12 以下恒为 true |
| 电池优化 | `PowerManager.isIgnoringBatteryOptimizations(packageName)` | 加入白名单返回 true |
| 自启动 | **无公开 API** | 只能标 `需手动确认` |
| 省电策略 | **无公开 API** | 同上 |
| 后台锁定 | **无公开 API** | 同上 |

对无法检测的三项，UI 用灰点 + `需手动确认`，并提供路径文案；不做"假装已开启"的假状态（D-12）。

检测必须逐项 `try/catch`：ROM 拒绝查询或抛异常 → 判 `需手动确认`（灰点），不崩溃、不把应用判成故障（P7 契约第 1 条）。

## 3. 引导流程

1. 首次启动 → 首页 → 若任一硬性项（通知/精确闹钟）未就绪，设置图标显示红点，不弹窗阻断。
2. 用户点设置 → 权限行 → S3 清单。
3. S3 按顺序展示五项，每项点击直达系统页：
   - 通知 → `ACTION_APP_NOTIFICATION_SETTINGS`（`EXTRA_APP_PACKAGE`）
   - 精确闹钟 → `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`（`package:` URI）
   - 电池优化 → `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`（白名单列表页）→ 应用详情（**不声明 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，只走列表页**）
   - 自启动 → 厂商 Component 显式跳转，失败退化为 `ACTION_APPLICATION_DETAILS_SETTINGS`
   - 省电策略 → 同上
全部跳转 `try/catch` `ActivityNotFoundException` 与 `SecurityException`；同一个项**连续失败 2 次后不再自动尝试**，改为展示 §4 的路径文案（反复弹"无应用可处理"比不给跳转更糟）。兜底只给路径文案，不配图示（06 §7 不做插画/图标包，P7.1 裁决）。
4. 返回应用后 `onResume` 重新检测，状态点刷新；没有 `未开启` 项后按钮变 `完成`（`需手动确认` 不计入）。
5. 精确闹钟从未授权时，服务启动后继续监测，用不精确闹钟调度并提示“提醒可能延迟”。
6. 运行中撤销精确闹钟权限时，Android 会停止应用并删除精确闹钟。返回应用或从桌面重新打开后，服务重新检测权限，保留原设置，以不精确闹钟恢复守护。 [Android 闹钟权限](https://developer.android.com/develop/background-work/services/alarms#exact-permission-declare)
7. 重新授权时，系统发送 `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`。应用复查权限后重排精确闹钟，服务未运行时尝试启动它。厂商系统拒绝后台启动时，重新打开应用即可触发前台启动。 [Android 授权广播](https://developer.android.com/reference/android/app/AlarmManager#ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)

"后台锁定"没有可跳转的系统页，也不占清单行：在自启动项下方以路径文案「最近任务 → 长按卡片 → 锁定」给出（不做图示），属附加建议（与 06 文档 S3 一致）。

权限操作说明集中在引导页。试听可闻性提示显示在设置页的提醒音量区。

## 4. 厂商路径对照（红米 Note / MIUI / HyperOS）

| 项 | MIUI 13 及更早 | MIUI 14 / HyperOS |
| --- | --- | --- |
| 自启动 | 手机管家 → 应用管理 → 权限 → 自启动管理 | 设置 → 应用 → 应用管理 → 记得充电 → 权限 → 后台自启动 |
| 省电策略 | 设置 → 省电与电池 → 应用智能省电 → 记得充电 → 无限制 | 设置 → 应用 → 应用管理 → 记得充电 → 省电策略 → 无限制 |
| 锁屏清理 | 设置 → 省电与电池 → 锁屏后清理内存 → 关闭 | 设置 → 省电与电池 → 应用智能省电 → 关闭锁屏清理（版本差异大） |
| 后台锁定 | 最近任务 → 长按卡片 → 锁定 | 同左（HyperOS 3 起入口一致） |
| 通知 | 设置 → 通知管理 → 记得充电 | 设置 → 通知与控制中心 → 应用通知 → 记得充电 |

HyperOS 3/4 菜单仍在调整，**所有跳转必须 `try/catch` 并带兜底文案**，跳转失败不得崩溃、不得卡死；文案只写路径，不写"点击这里"。

电池优化一项的路径为「设置 → 应用 → 应用管理 → 记得充电 → 电池 → 不受限制」；**不声明该受限权限，只走列表页**，表中不含 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 入口。

## 5. 权限缺失时的行为

| 缺失项 | 状态机影响 | 用户可见 |
| --- | --- | --- |
| 通知 | 无（服务照常） | 设置图标红点；诊断页记录 |
| 精确闹钟 | 调度降级为 `setAndAllowWhileIdle` | 通知追加 `提醒可能延迟`；权限页红点 |
| 电池优化 | 无（仅概率下降） | 权限页灰点 |
| 自启动/省电/后台锁定 | 无（仅可靠性下降） | 权限页灰点 |
| 多项同时缺失 | 仍运行 | 首页状态句不变，仅红点与通知降级提示 |

任何权限缺失都**不得**让应用拒绝工作或反复弹窗；只做静默降级 + 可见提示。

## 6. 隐私与合规

- 无网络权限，物理上无法外传数据。
- 本地仅存：设置项、`lastAlertAt`、开机计数、事件日志（时间/电量/事件码），不含个人信息。
- 诊断页提供 `清除日志`，卸载即全清。
- 不集成任何第三方 SDK，不申请广告 ID（`AD_ID` 权限不声明）。
- 应用内不写隐私政策长文；如需说明，用系统"应用信息"页即可，避免冗余文案。
