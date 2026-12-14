package com.chargeguard.platform

/**
 * 跳转候选（P7 契约第 3 条；07 §3）：只是候选，命中与否由真机决定。
 * 纯枚举 + 纯选择逻辑，Android Intent 构造在 [AndroidPermissionNavigator]。
 */
enum class JumpTarget {
    NOTIFICATION_SETTINGS,
    EXACT_ALARM_SETTINGS,
    BATTERY_OPTIMIZATION_SETTINGS,
    MIUI_AUTOSTART,
    MIUI_POWER,
    APP_DETAILS
}

sealed interface JumpDecision {
    /** 选中可尝试的候选 */
    data class Jump(val target: JumpTarget) : JumpDecision

    /** 全部候选不可用或该项已连续失败到上限：转路径文案 */
    data class Manual(val item: PermItem) : JumpDecision
}

/**
 * 候选链与失败策略（P7 契约第 3 条）：
 * - 按表逐项给出候选顺序；
 * - `decide` 输入「各候选是否可解析」，输出选中项或转文案；
 * - 同一项连续失败 [MAX_CONSECUTIVE_FAILURES] 次后不再自动尝试，直接转文案
 *   （反复弹「无应用可处理」比不给跳转更糟）。
 */
object JumpPlanner {

    /** 连续失败上限：2 次后只展示路径文案（P7 契约第 3 条） */
    const val MAX_CONSECUTIVE_FAILURES: Int = 2

    fun candidatesFor(item: PermItem): List<JumpTarget> = when (item) {
        PermItem.NOTIFICATION -> listOf(JumpTarget.NOTIFICATION_SETTINGS, JumpTarget.APP_DETAILS)
        PermItem.EXACT_ALARM -> listOf(JumpTarget.EXACT_ALARM_SETTINGS, JumpTarget.APP_DETAILS)
        // P7.1：不声明 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS，只走白名单列表页（07 §3）
        PermItem.BATTERY -> listOf(
            JumpTarget.BATTERY_OPTIMIZATION_SETTINGS,
            JumpTarget.APP_DETAILS
        )
        PermItem.AUTOSTART -> listOf(JumpTarget.MIUI_AUTOSTART, JumpTarget.APP_DETAILS)
        PermItem.POWER -> listOf(JumpTarget.MIUI_POWER, JumpTarget.APP_DETAILS)
    }

    fun decide(
        item: PermItem,
        consecutiveFailures: Int,
        resolvable: (JumpTarget) -> Boolean
    ): JumpDecision {
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) return JumpDecision.Manual(item)
        val target = candidatesFor(item).firstOrNull(resolvable)
        return if (target != null) JumpDecision.Jump(target) else JumpDecision.Manual(item)
    }
}

/**
 * 失败记账（纯逻辑，可 JVM 全分支测试）：把「可解析性」「启动成败」作为入参，
 * 维护每项连续失败次数，连续失败 2 次后标记为 exhausted（不再自动尝试）。
 */
class JumpSession(
    private val resolvable: (JumpTarget) -> Boolean,
    private val start: (JumpTarget) -> Boolean
) {
    private val consecutiveFailures = mutableMapOf<PermItem, Int>()
    private val exhausted = mutableSetOf<PermItem>()

    fun exhaustedItems(): Set<PermItem> = exhausted.toSet()

    fun decision(item: PermItem): JumpDecision =
        JumpPlanner.decide(item, consecutiveFailures[item] ?: 0, resolvable)

    /** true = 已发起跳转（成败仍以真机为准）；false = 本次失败或已转文案 */
    fun jump(item: PermItem): Boolean = when (val decision = decision(item)) {
        is JumpDecision.Manual -> {
            exhausted += item
            false
        }
        is JumpDecision.Jump -> {
            if (start(decision.target)) {
                consecutiveFailures[item] = 0
                exhausted -= item
                true
            } else {
                val failures = (consecutiveFailures[item] ?: 0) + 1
                consecutiveFailures[item] = failures
                if (failures >= JumpPlanner.MAX_CONSECUTIVE_FAILURES) exhausted += item
                false
            }
        }
    }
}