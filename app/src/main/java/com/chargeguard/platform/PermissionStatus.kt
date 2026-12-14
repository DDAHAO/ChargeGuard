package com.chargeguard.platform

/**
 * 权限五项与三态（P7 契约第 1、2 条；06 §3 S3、07 §1/§2）。
 *
 * 纯 Kotlin：不依赖 android.*，可在 JVM 上全分支断言（P7 契约第 7 条）。
 * 顺序固定为展示顺序：通知 → 精确闹钟 → 电池优化 → 自启动 → 省电策略。
 */
enum class PermItem {
    NOTIFICATION,
    EXACT_ALARM,
    BATTERY,
    AUTOSTART,
    POWER
}

/** 三态：已就绪 / 未开启 / 需手动确认（厂商项无公开 API） */
enum class PermState {
    READY,
    MISSING,
    MANUAL
}

data class PermissionEntry(val item: PermItem, val state: PermState)

/**
 * 五项权限快照。计数与红点规则全部收敛在这里，UI 只读（P7 契约第 2 条）：
 * - `需设置 N 项` 只统计 [PermState.MISSING]，MANUAL 不计入；
 * - 首页红点只看通知/精确闹钟的 MISSING，MANUAL 与电池优化不触发。
 */
data class PermissionSnapshot(val entries: List<PermissionEntry>) {

    fun stateOf(item: PermItem): PermState =
        entries.firstOrNull { it.item == item }?.state ?: PermState.MANUAL

    /** 「需设置 N 项」：N 只数 MISSING */
    val missingCount: Int get() = entries.count { it.state == PermState.MISSING }

    /** 按展示顺序的缺失项（不含 MANUAL） */
    val missingItems: List<PermItem> get() = ORDER.filter { stateOf(it) == PermState.MISSING }

    /** 首页设置图标红点：只由通知/精确闹钟的 MISSING 触发 */
    val setupRequired: Boolean get() = HARD_ITEMS.any { stateOf(it) == PermState.MISSING }

    /** 首页 stateDescription：按展示顺序取第一个缺失的硬性项 */
    val setupIssue: PermItem? get() = HARD_ITEMS_ORDER.firstOrNull { stateOf(it) == PermState.MISSING }

    /** 底部主按钮跳转目标：第一项 MISSING；没有则按钮显示「完成」 */
    val firstMissing: PermItem? get() = missingItems.firstOrNull()

    companion object {
        val ORDER: List<PermItem> = listOf(
            PermItem.NOTIFICATION,
            PermItem.EXACT_ALARM,
            PermItem.BATTERY,
            PermItem.AUTOSTART,
            PermItem.POWER
        )

        /** 硬性项：通知与精确闹钟（决定首页红点） */
        val HARD_ITEMS: Set<PermItem> = setOf(PermItem.NOTIFICATION, PermItem.EXACT_ALARM)

        private val HARD_ITEMS_ORDER: List<PermItem> = listOf(PermItem.NOTIFICATION, PermItem.EXACT_ALARM)

        /** 厂商项：无公开 API，恒 MANUAL（D-12） */
        val OEM_ITEMS: Set<PermItem> = setOf(PermItem.AUTOSTART, PermItem.POWER)

        /** 缺项的默认值取 MANUAL，绝不把查不到的东西当成「已就绪」 */
        fun of(states: Map<PermItem, PermState>): PermissionSnapshot =
            PermissionSnapshot(ORDER.map { PermissionEntry(it, states[it] ?: PermState.MANUAL) })
    }
}

/**
 * 单项探测映射（P7 契约第 1 条）：检测包 try/catch，
 * ROM 拒绝查询或抛异常 → MANUAL（灰点），不崩、不把应用判成故障。
 */
object PermissionProbe {

    fun toState(block: () -> Boolean): PermState = try {
        if (block()) PermState.READY else PermState.MISSING
    } catch (e: Exception) {
        PermState.MANUAL
    }

    /** 自启动/省电策略：无公开 API，恒为需手动确认（不许猜、不许伪造就绪） */
    fun oemState(): PermState = PermState.MANUAL
}