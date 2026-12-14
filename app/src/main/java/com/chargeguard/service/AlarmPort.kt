package com.chargeguard.service

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.Tier
import java.time.Instant

/**
 * 闹钟调度端口（12 文档 P4 契约第 1 条）：[GuardRuntime] 只依赖此接口，Android 绑定在
 * `platform/AndroidAlarmScheduler`，JVM 用 FakeAlarmScheduler 断言 requestCode 归属。
 *
 * 实现约定：
 * - [schedule] 必须先 cancel 同 requestCode 再 set（INV-2，不是「覆盖」）；
 * - [cancel] 与 [schedule] 使用同一套固定 action + requestCode，保证 `Intent.filterEquals` 命中。
 */
interface AlarmPort {
    fun schedule(at: Instant, kind: AlarmKind, tier: Tier?)
    fun cancel(kind: AlarmKind)
    fun cancelAll()
}