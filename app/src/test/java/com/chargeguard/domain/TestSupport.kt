package com.chargeguard.domain

import com.chargeguard.domain.model.GuardEffect
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Transition
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** 测试公共支撑：固定时区、固定基准时刻、状态构造器、带不变量校验的推进器 */
object T {
    /** 单测固定 Asia/Shanghai（用户 P1 契约要求） */
    val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    val ENGINE: GuardEngine = PureGuardEngine()

    /** 基准日 2026-06-01（周一，上海无夏令时） */
    fun at(hour: Int, minute: Int, second: Int = 0): Instant =
        LocalDateTime.of(2026, 6, 1, hour, minute, second).atZone(ZONE).toInstant()

    /** 次日（用于跨午夜断言） */
    fun nextDay(hour: Int, minute: Int, second: Int = 0): Instant =
        LocalDateTime.of(2026, 6, 2, hour, minute, second).atZone(ZONE).toInstant()

    fun state(
        level: Int,
        phase: Phase = Phase.MONITORING,
        plugged: Boolean = false,
        settings: Settings = Settings(),
        lastAlertAt: Instant? = null
    ): GuardState = GuardState(
        phase = phase,
        settings = settings,
        level = level,
        plugged = plugged,
        lastAlertAt = lastAlertAt
    )

    fun plays(effects: List<GuardEffect>): List<GuardEffect.PlayPrompt> =
        effects.filterIsInstance<GuardEffect.PlayPrompt>()

    fun hasLog(effects: List<GuardEffect>, code: String): Boolean =
        effects.any { it is GuardEffect.Log && it.code == code }

    fun scheduled(effects: List<GuardEffect>): List<GuardEffect.ScheduleAlarm> =
        effects.filterIsInstance<GuardEffect.ScheduleAlarm>()
}

/**
 * 场景推进器：每次 reduce 后立刻跑 INV-1…INV-10 断言（P1 契约：每次 reduce 后都跑）。
 */
class Scenario(start: GuardState, var now: Instant) {
    var state: GuardState = start
        private set

    private val steps = mutableListOf<Transition>()

    fun step(event: GuardEvent, at: Instant = now): Transition {
        val transition = T.ENGINE.reduce(state, event, at, T.ZONE)
        Invariants.assertTransition(state, transition.state, transition.effects, at, T.ZONE)
        steps += transition
        state = transition.state
        now = at
        return transition
    }

    fun allEffects(): List<GuardEffect> = steps.flatMap { it.effects }

    fun plays(): List<GuardEffect.PlayPrompt> = T.plays(allEffects())

    /** 连续推进 Tick，用来模拟服务节拍 */
    fun tickUntil(end: Instant, stepSeconds: Long = 60L) {
        var cursor = now.plusSeconds(stepSeconds)
        while (!cursor.isAfter(end)) {
            step(GuardEvent.Tick, cursor)
            cursor = cursor.plusSeconds(stepSeconds)
        }
    }
}