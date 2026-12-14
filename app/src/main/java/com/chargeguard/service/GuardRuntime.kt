package com.chargeguard.service

import com.chargeguard.data.EventLog
import com.chargeguard.domain.GuardEngine
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.domain.model.GuardEffect
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.platform.AudioPlan
import com.chargeguard.platform.BatterySnapshot
import com.chargeguard.platform.BatterySource
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** P3 契约：这三类状态必须立即刷新通知，不走 1 秒合并窗口 */
private val IMMEDIATE_NOTIFY_PHASES = setOf(Phase.CHARGING, Phase.DISABLED, Phase.FAULT)

/** 运行时时钟：domain 不用系统时钟，服务层在此注入（02 文档 §7） */
interface RuntimeClock {
    fun now(): Instant
    fun elapsedMillis(): Long
    fun zone(): ZoneId
}

interface Cancellable {
    fun cancel()
}

/** 进程内定时器（P2 调度桩；P4 换 AlarmManager，见 12 文档） */
interface RuntimeScheduler {
    fun schedule(delayMillis: Long, action: () -> Unit): Cancellable
}

interface NotificationPort {
    fun show(view: NotificationView)
}

/**
 * 播报端口（02 文档 §3）：P3 起由 `platform/AndroidAudioAnnouncer` 实现，状态机不动。
 * [volume] 为设置值 10–100（05 文档 §5），调用方传 `state.settings.volume`。
 */
interface AudioPort {
    fun play(tier: Tier, volume: Int = AudioPlan.VOLUME_DEFAULT, onFinished: () -> Unit)
    fun stop()

    /**
     * FAULT 自愈探测（P8 契约第 2 条）：只验「能否解码这条提示音」，**绝不播报**。
     * 自愈过程中出声等于绕过 INV-4/INV-10 守卫，因此这里不允许走 [play]。
     */
    fun probeDecode(tier: Tier): Boolean = true
}

/** 服务启动原因：Boot 走 60 秒稳定延时，其余走 15 秒（03 文档 §6） */
enum class StartReason { BOOT, SERVICE_START, SERVICE_RESTART }

/** 节拍与合并窗口（12 文档 P2 契约；不进 domain，避免扩大纯逻辑层） */
object RuntimeTuning {
    const val MONITORING_TICK_MILLIS: Long = 120_000L
    const val ATTENTION_TICK_MILLIS: Long = 60_000L
    const val NOTIFY_MERGE_WINDOW_MILLIS: Long = 1_000L

    /** FAULT 自愈探测间隔（08 §3：每 5 分钟重试一次，不加退避） */
    const val FAULT_PROBE_INTERVAL_MILLIS: Long = 300_000L
}

/**
 * 纯 Kotlin 服务协调器（12 文档 P2 契约「接线」）：
 * 收平台事件 → [GuardEngine.reduce] → 执行 [GuardEffect] → 暴露 `StateFlow<GuardState>`。
 *
 * - 不依赖 Android，L2 用 Fake 平台实现跑 JVM；
 * - 闹钟走 [AlarmPort]（P4 起由 AlarmManager 实现），节拍/通知走 [RuntimeScheduler]，测试可手动推进；
 * - 通知在同一秒内多次状态变化时合并为 1 次（窗口末尾刷新，保证内容是最新状态）。
 */
class GuardRuntime(
    private val engine: GuardEngine,
    private val clock: RuntimeClock,
    private val scheduler: RuntimeScheduler,
    private val battery: BatterySource,
    private val audio: AudioPort,
    private val notifier: NotificationPort,
    private val eventLog: EventLog,
    private val alarm: AlarmPort,
    initialState: GuardState = GuardState.initial()
) {

    private val lock = Any()
    private var current = initialState
    private val stateFlow = MutableStateFlow(initialState)
    val state: StateFlow<GuardState> = stateFlow.asStateFlow()

    private val queue = ArrayDeque<GuardEvent>()
    private var draining = false

    /** 服务是否已落位（start 调用过且未 stop）；AlarmReceiver 据此决定「直接 dispatch」还是冷启动服务 */
    @Volatile
    private var active = false
    val isActive: Boolean get() = active

    private var tickHandle: Cancellable? = null
    private var notifyHandle: Cancellable? = null
    private var notifyDirty = false

    /** 服务落位时刻（elapsedRealtime 口径），诊断页「服务运行时长」用（P8 契约第 3 条） */
    private var serviceStartedElapsed: Long? = null

    /** 进入 FAULT 的时刻；自愈探测按 5 分钟固定间隔，不退避（08 §3） */
    private var lastFaultProbeElapsed: Long? = null

    /** 服务运行时长；服务未运行时为 null（诊断页显示「需手动打开」而不是假数据） */
    fun uptimeMillis(): Long? {
        val started = serviceStartedElapsed ?: return null
        if (!active) return null
        return (clock.elapsedMillis() - started).coerceAtLeast(0L)
    }

    /** 启动入口：先用系统电量初始化输入，再派发 Boot / ServiceStart（03 文档「启动即读电量」） */
    fun start(reason: StartReason, canExact: Boolean = true) {
        active = true
        serviceStartedElapsed = clock.elapsedMillis()
        lastFaultProbeElapsed = null
        val snapshot = battery.read()
        synchronized(lock) {
            current = current.copy(
                level = snapshot.level,
                plugged = snapshot.plugged,
                degradeReasons = exactAlarmDegradeReasons(canExact)
            )
            stateFlow.value = current
        }
        dispatch(
            when (reason) {
                StartReason.BOOT -> GuardEvent.Boot
                StartReason.SERVICE_START, StartReason.SERVICE_RESTART -> GuardEvent.ServiceStart
            }
        )
        // 服务启动是 reconcile 触发源之一（P4 契约第 4 条）：时区/权限变化后残留的旧闹钟在此校正
        reconcileAlarms(emitTick = false)
    }

    fun onBatterySnapshot(snapshot: BatterySnapshot) {
        if (snapshot.known) {
            dispatch(GuardEvent.BatteryChanged(snapshot.level, snapshot.plugged))
        } else {
            dispatch(GuardEvent.LevelUnavailable)
        }
    }

    /** 节拍：兜底读一次电量，再交给 Tick 处理静默漂移（03 文档 4.1） */
    fun onTick() {
        // 时间回拨先于节拍处理（08 §2：每次 Tick 比较 now 与 lastAlertAt）
        reconcileTimeRollback()
        // FAULT 中不再重复派发 LevelUnavailable（会反复累加失败计数）；
        // 改为 5 分钟一次的「能力探测」，探测成功才回落正常相位（P8 契约第 2 条）
        if (synchronized(lock) { current.phase == Phase.FAULT }) {
            selfHealIfDue()
            scheduleTick()
            return
        }
        onBatterySnapshot(battery.read())
        dispatch(GuardEvent.Tick)
    }

    /**
     * 闹钟到期（P4 契约第 2 条）：**先读一次电量再算**，避免用冻结前的旧值。
     * 冷启动路径下服务已先派发 ServiceStart / Boot，本方法只补充最新电量与 `AlarmDue`。
     */
    fun onAlarmDue(kind: AlarmKind) {
        onBatterySnapshot(battery.read())
        dispatch(GuardEvent.AlarmDue(kind))
    }

    fun onQuietEnter() = dispatch(GuardEvent.QuietEnter)

    fun onQuietExit() = dispatch(GuardEvent.QuietExit)

    fun onSettingsChanged(settings: Settings) = dispatch(GuardEvent.SettingsChanged(settings))

    fun onServiceDestroy() = dispatch(GuardEvent.ServiceDestroy)

    /** 停表：取消节拍、通知窗口与全部闹钟（服务销毁时调用） */
    fun stop() {
        active = false
        synchronized(lock) {
            tickHandle?.cancel()
            tickHandle = null
            notifyHandle?.cancel()
            notifyHandle = null
            alarm.cancelAll()
        }
    }

    fun dispatch(event: GuardEvent) {
        synchronized(lock) {
            queue.addLast(event)
            if (draining) return
            draining = true
            try {
                while (queue.isNotEmpty()) apply(queue.removeFirst())
            } finally {
                draining = false
            }
        }
        scheduleTick()
    }

    private fun apply(event: GuardEvent) {
        val now = clock.now()
        val zone = clock.zone()
        val previous = current
        val transition = engine.reduce(current, event, now, zone)
        current = transition.state
        stateFlow.value = current
        // 首次进入 FAULT 记下起点：自愈探测从此刻起每 5 分钟一次（不退避）
        if (previous.phase != Phase.FAULT && current.phase == Phase.FAULT) {
            lastFaultProbeElapsed = clock.elapsedMillis()
        }
        transition.effects.forEach { applyEffect(it, now) }
    }

    private fun applyEffect(effect: GuardEffect, now: Instant) {
        when (effect) {
            is GuardEffect.ScheduleAlarm -> scheduleAlarm(effect.at, effect.kind, now)
            is GuardEffect.CancelAlarm -> cancelAlarm(effect.kind)
            is GuardEffect.PlayPrompt ->
                audio.play(effect.tier, current.settings.volume) { dispatch(GuardEvent.AlertFinished(effect.tier)) }
            GuardEffect.StopAudio -> audio.stop()
            GuardEffect.UpdateNotification -> markNotification()
            // P8 契约第 4 条：detail 允许带电量/档位/间隔/事件码；电量用 `lv=` 前缀，
            // 诊断页「最近 20 条事件」据此显示当时的电量，导出仍是 ts/code/level/detail 四字段。
            is GuardEffect.Log -> eventLog.append(now, effect.code, levelOf(effect.code), detailWithLevel(effect.detail))
        }
    }

    private fun scheduleAlarm(at: Instant, kind: AlarmKind, now: Instant) {
        // tier 决定 API：T5 走 setAlarmClock，其余走精确/降级（[AlarmPlan.chooseApi]）
        alarm.schedule(at, kind, current.tier)
    }

    private fun cancelAlarm(kind: AlarmKind) {
        alarm.cancel(kind)
    }

    /** 日志 detail 追加当时的电量（`lv=NN`，未知为 `lv=?`），不引入新字段（P8 契约第 4 条） */
    private fun detailWithLevel(detail: String?): String {
        val level = synchronized(lock) { current.level }
        val tag = if (level < 0) "lv=?" else "lv=$level"
        return if (detail.isNullOrBlank()) tag else "$detail $tag"
    }

    /**
     * FAULT 自愈探测（P8 契约第 2 条）：每 [RuntimeTuning.FAULT_PROBE_INTERVAL_MILLIS] 一次，
     * **只读一次电量、试解码一次，绝不播报**；能力恢复则派发 `BatteryChanged` 让 Engine 走
     * `landByPosition` 回落正常相位，仍失败就留在 FAULT（不加退避）。
     */
    private fun selfHealIfDue() {
        val nowElapsed = clock.elapsedMillis()
        val last = lastFaultProbeElapsed
        if (last != null && nowElapsed - last < RuntimeTuning.FAULT_PROBE_INTERVAL_MILLIS) return
        lastFaultProbeElapsed = nowElapsed
        val now = clock.now()
        val tier = synchronized(lock) { current.tier } ?: Tier.T30
        val snapshot = battery.read()
        val audioOk = audio.probeDecode(tier)
        eventLog.append(
            now,
            CODE_FAULT_PROBE,
            if (snapshot.known && audioOk) EventLog.Level.INFO else EventLog.Level.WARN,
            "known=${snapshot.known} lv=${snapshot.level} plugged=${snapshot.plugged} audio=$audioOk"
        )
        if (snapshot.known && audioOk) {
            // 能力恢复：走与电量变化同一条落位路径（landByPosition）
            dispatch(GuardEvent.BatteryChanged(snapshot.level, snapshot.plugged))
        }
    }

    /**
     * 时间回拨（08 §2：`now < lastAlertAt`）：重置 `lastAlertAt = now`、`nextDue = now + interval`，
     * **不连播**；旧闹钟已过期，用 [reconcileAlarms] 全部清掉后按新状态重排。
     */
    private fun reconcileTimeRollback() {
        val now = clock.now()
        val zone = clock.zone()
        val fixed = synchronized(lock) { TimeReconcile.onRollback(current, now, zone) } ?: return
        synchronized(lock) {
            current = fixed
            stateFlow.value = current
        }
        eventLog.append(now, CODE_TIME_ROLLBACK, EventLog.Level.WARN, "lastAlertAt=${fixed.lastAlertAt}")
        reconcileAlarms(emitTick = false)
        notifier.show(NotificationMapper.map(state.value, zone))
    }

    /**
     * 时区变更（08 §2、12 P8）：`LocalTime → Instant` 依赖时区，DEFERRED 的 `quietUntil/nextDue`
     * 与边界闹钟都要按新时区重算，再补一个 `Tick` 让 Engine 重判静默归属，最后全量重排。
     */
    fun onTimeZoneChanged() {
        val now = clock.now()
        val zone = clock.zone()
        val changed = synchronized(lock) {
            val recomputed = TimeReconcile.onZoneChanged(current, now, zone)
            if (recomputed == current) {
                false
            } else {
                current = recomputed
                stateFlow.value = current
                true
            }
        }
        dispatch(GuardEvent.Tick)
        reconcileAlarms(emitTick = false)
        if (changed) notifier.show(NotificationMapper.map(state.value, zone))
    }

    /**
     * 全量重排（P4 契约第 4 条）：时间/时区、精确闹钟权限变化、服务启动共用。
     *
     * - `COOLDOWN` / `DEFERRED` 且有 `nextDue` / `boundaryAlarm`：全部取消后按当前 state 重排（边界也重排，
     *   因为 `LocalTime → Instant` 依赖时区）；
     * - `CHARGING` / `DISABLED` / `FAULT`：取消全部，不重排；
     * - `MONITORING` / `ALERTING`：只保留静默边界闹钟。
     *
     * [emitTick] 为 true 时先补一个 `Tick`，让 Engine 按新时区重判静默归属。
     */
    fun reconcileAlarms(emitTick: Boolean) {
        if (emitTick) dispatch(GuardEvent.Tick)
        synchronized(lock) {
            alarm.cancel(AlarmKind.REMIND)
            alarm.cancel(AlarmKind.QUIET_END)
            alarm.cancel(AlarmKind.QUIET_START)
            val snapshot = current
            val tier = snapshot.tier
            val nextDue = snapshot.nextDue
            val boundary = snapshot.boundaryAlarm
            when (snapshot.phase) {
                Phase.COOLDOWN, Phase.DEFERRED -> {
                    nextDue?.let { alarm.schedule(it.at, it.kind, tier) }
                    boundary?.let { alarm.schedule(it.at, AlarmKind.QUIET_START, tier) }
                }
                Phase.MONITORING, Phase.ALERTING -> {
                    boundary?.let { alarm.schedule(it.at, AlarmKind.QUIET_START, tier) }
                }
                Phase.CHARGING, Phase.DISABLED, Phase.FAULT -> Unit
            }
        }
    }

    /** 重新查询精确闹钟能力后，先更新降级标记，再全量重排。 */
    fun onExactAlarmPermissionChanged(canExact: Boolean) {
        refreshExactAlarmStatus(canExact)
        reconcileAlarms(emitTick = false)
    }

    /** 平台降级标记：附着在状态上、不改变状态机走向（03 文档 §1）；变化时立即刷新通知 */
    private fun refreshExactAlarmStatus(canExact: Boolean) {
        synchronized(lock) {
            val reasons = exactAlarmDegradeReasons(canExact)
            if (reasons == current.degradeReasons) return
            current = current.copy(degradeReasons = reasons)
            stateFlow.value = current
        }
        notifier.show(NotificationMapper.map(state.value, clock.zone()))
    }

    private fun exactAlarmDegradeReasons(canExact: Boolean): Set<DegradeReason> =
        if (canExact) {
            current.degradeReasons - DegradeReason.EXACT_ALARM_UNAVAILABLE
        } else {
            current.degradeReasons + DegradeReason.EXACT_ALARM_UNAVAILABLE
        }

    /**
     * 通知刷新（P3 契约）：`CHARGING`/`DISABLED`/`FAULT` 立即刷新（插电、关闭、故障必须即时可见），
     * 其余状态仍按 1 秒窗口合并，内容取窗口结束时的最新状态。
     */
    private fun markNotification() {
        notifyDirty = true
        if (current.phase in IMMEDIATE_NOTIFY_PHASES) {
            notifyHandle?.cancel()
            notifyHandle = null
            flushNotification()
            return
        }
        if (notifyHandle != null) return
        val window = RuntimeTuning.NOTIFY_MERGE_WINDOW_MILLIS
        val delay = window - clock.elapsedMillis() % window
        notifyHandle = scheduler.schedule(delay) {
            notifyHandle = null
            flushNotification()
        }
    }

    private fun flushNotification() {
        val snapshot = synchronized(lock) {
            if (!notifyDirty) return
            notifyDirty = false
            current
        }
        notifier.show(NotificationMapper.map(snapshot, clock.zone()))
    }

    private fun scheduleTick() {
        synchronized(lock) {
            tickHandle?.cancel()
            tickHandle = scheduler.schedule(tickIntervalMillis(current.phase)) { onTick() }
        }
    }

    private fun tickIntervalMillis(phase: Phase): Long = when (phase) {
        Phase.MONITORING, Phase.CHARGING, Phase.DISABLED -> RuntimeTuning.MONITORING_TICK_MILLIS
        Phase.COOLDOWN, Phase.ALERTING, Phase.DEFERRED, Phase.FAULT -> RuntimeTuning.ATTENTION_TICK_MILLIS
    }

    private fun levelOf(code: String): EventLog.Level = when {
        code.startsWith("FAULT_ENTER") -> EventLog.Level.ERROR
        code.contains("FAILED") || code.contains("DENIED") || code.contains("IGNORED") ||
            code.contains("MISS") || code.contains("SKIPPED") || code.contains("UNAVAILABLE") ->
            EventLog.Level.WARN
        else -> EventLog.Level.INFO
    }

    private companion object {
        /** FAULT 自愈探测记录码（P8 契约第 2 条） */
        const val CODE_FAULT_PROBE = "FAULT_PROBE"

        /** 时间回拨重置记录码（P8 契约第 6 条） */
        const val CODE_TIME_ROLLBACK = "TIME_ROLLBACK"
    }
}
