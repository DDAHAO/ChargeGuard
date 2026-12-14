package com.chargeguard.domain

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.GuardEvent
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.domain.model.Transition
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import kotlin.random.Random

/**
 * 1000 轮随机事件序列（固定种子），断言不变量恒成立；失败时输出可复现的最小事件序列。
 *
 * 种子：20261209（写进 P1 报告）。每轮 40 步，事件与时间间隔都由该轮独立 Random 生成。
 */
class GuardEngineFuzzTest {

    @Test
    fun fuzz_thousandRounds_invariantsHold() {
        val dayStart = T.at(0, 0)
        for (round in 0 until ROUNDS) {
            val random = Random(SEED + round)
            val start = dayStart.plusSeconds(random.nextLong(0, DAY_SECONDS))
            val plan = buildPlan(random)
            try {
                execute(plan, start)
            } catch (error: AssertionError) {
                val minimal = shrink(plan, start)
                fail(
                    buildString {
                        appendLine("fuzz 失败：round=$round seed=${SEED + round}")
                        appendLine("最小可复现序列（${minimal.size} 步）：")
                        var cursor = start
                        minimal.forEach { step ->
                            cursor = cursor.plusSeconds(step.second)
                            appendLine("  @$cursor +${step.second}s ${step.first}")
                        }
                        appendLine("原因：${error.message}")
                    }
                )
            }
        }
    }

    private fun buildPlan(random: Random): List<Pair<GuardEvent, Long>> =
        (0 until STEPS_PER_ROUND).map { randomEvent(random) to random.nextLong(1, MAX_DELAY_SECONDS) }

    private fun execute(plan: List<Pair<GuardEvent, Long>>, start: Instant) {
        val scenario = Scenario(GuardState.initial(Settings()), start)
        for ((event, delay) in plan) {
            val target = scenario.now.plusSeconds(delay)
            deliverDueAlarms(scenario, target)
            assertSafe(scenario.step(event, target))
        }
    }

    /** 模拟 AlarmManager：到期时刻必须先把闹钟事件送达，再进入下一计划事件 */
    private fun deliverDueAlarms(scenario: Scenario, until: Instant) {
        var guard = 0
        while (guard < MAX_DELIVERIES_PER_STEP) {
            guard += 1
            val state = scenario.state
            val candidates = listOfNotNull(state.nextDue, state.boundaryAlarm)
                .filter { !it.at.isAfter(until) }
            val next = candidates.minByOrNull { it.at }
            if (next == null) return
            assertSafe(scenario.step(GuardEvent.AlarmDue(next.kind), next.at))
        }
    }

    /** 静默不播报由 INV-10 覆盖；这里补一条「充电中绝不播报」 */
    private fun assertSafe(transition: Transition) {
        if (transition.state.plugged) {
            assertTrue(
                "充电中出现 PlayPrompt：${transition.state.phase} ${transition.effects}",
                T.plays(transition.effects).isEmpty()
            )
        }
    }

    private fun shrink(plan: List<Pair<GuardEvent, Long>>, start: Instant): List<Pair<GuardEvent, Long>> {
        var current = plan
        var shrunk = true
        while (shrunk) {
            shrunk = false
            for (index in current.indices) {
                val candidate = current.toMutableList().also { it.removeAt(index) }
                if (reproduces(candidate, start)) {
                    current = candidate
                    shrunk = true
                    break
                }
            }
        }
        return current
    }

    private fun reproduces(plan: List<Pair<GuardEvent, Long>>, start: Instant): Boolean =
        try {
            execute(plan, start)
            false
        } catch (error: AssertionError) {
            true
        }

    private fun randomEvent(random: Random): GuardEvent = when (random.nextInt(20)) {
        0 -> GuardEvent.Boot
        1 -> GuardEvent.ServiceStart
        2 -> GuardEvent.ServiceDestroy
        3 -> GuardEvent.UserEnable
        4 -> GuardEvent.UserDisable
        5, 6, 7 -> GuardEvent.BatteryChanged(random.nextInt(0, 101), random.nextBoolean())
        8 -> if (random.nextBoolean()) GuardEvent.PowerConnected else GuardEvent.PowerDisconnected
        9, 10 -> GuardEvent.Tick
        11 -> GuardEvent.AlarmDue(randomAlarmKind(random))
        12 -> GuardEvent.AlertFinished(randomTier(random))
        13 -> GuardEvent.SettingsChanged(randomSettings(random))
        14 -> GuardEvent.QuietEnter
        15 -> GuardEvent.QuietExit
        16 -> GuardEvent.LevelUnavailable
        17 -> GuardEvent.AudioFailed(if (random.nextBoolean()) null else "decode")
        18 -> GuardEvent.BatteryChanged(-1, random.nextBoolean())
        else -> GuardEvent.Tick
    }

    private fun randomAlarmKind(random: Random): AlarmKind = when (random.nextInt(3)) {
        0 -> AlarmKind.REMIND
        1 -> AlarmKind.QUIET_END
        else -> AlarmKind.QUIET_START
    }

    private fun randomTier(random: Random): Tier = when (random.nextInt(3)) {
        0 -> Tier.T5
        1 -> Tier.T10
        else -> Tier.T30
    }

    private fun randomSettings(random: Random): Settings = Settings(
        guardEnabled = random.nextInt(5) != 0,
        threshold = random.nextInt(0, 61),
        quietEnabled = random.nextInt(4) != 0,
        quietStart = QUIET_TIMES[random.nextInt(QUIET_TIMES.size)],
        quietEnd = QUIET_TIMES[random.nextInt(QUIET_TIMES.size)],
        volume = random.nextInt(0, 121)
    )

    private companion object {
        const val SEED = 20261209L
        const val ROUNDS = 1000
        const val STEPS_PER_ROUND = 40
        const val MAX_DELAY_SECONDS = 600L
        const val MAX_DELIVERIES_PER_STEP = 64
        const val DAY_SECONDS = 24L * 60L * 60L

        val QUIET_TIMES = listOf(
            LocalTime.of(22, 0),
            LocalTime.of(8, 0),
            LocalTime.of(12, 0),
            LocalTime.of(14, 0),
            LocalTime.of(0, 0),
            LocalTime.of(23, 0)
        )
    }
}