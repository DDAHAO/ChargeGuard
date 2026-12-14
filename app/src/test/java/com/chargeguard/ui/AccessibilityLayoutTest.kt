package com.chargeguard.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.chargeguard.R
import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.GuardState
import com.chargeguard.data.DiagnosticsSnapshot
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.platform.AlarmDndStatus
import com.chargeguard.platform.PermItem
import com.chargeguard.platform.PermState
import com.chargeguard.platform.PermissionSnapshot
import com.chargeguard.ui.diagnostics.DiagnosticsScreen
import com.chargeguard.ui.home.HomeScreen
import com.chargeguard.ui.permission.PermissionScreen
import com.chargeguard.ui.settings.SettingsScreen
import com.chargeguard.ui.theme.ChargeGuardTheme
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * AC-U01 / AC-U04 的布局树断言（无真机时的可判定证据）：
 * - 首页只有四件（标题、设置图标、环、状态句），没有副标题/说明文字；
 * - 环整块只读「电量 68%」，设置图标读「设置」，布局高度 ≥48dp；
 * - 字号 200% 时环不超出屏宽、状态句在环下方且不横向溢出；
 * - 权限页五项状态点都带文字；诊断页占位与禁用态如实。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class AccessibilityLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val state = GuardState(phase = Phase.MONITORING, settings = Settings(), level = 68)

    @Test
    fun `home exposes only the four allowed elements`() {
        compose.setContent {
            ChargeGuardTheme {
                HomeScreen(state = state, notificationsEnabled = true, zone = zone)
            }
        }

        compose.onNodeWithText(TITLE).assertIsDisplayed()
        compose.onNodeWithContentDescription(SETTINGS).assertIsDisplayed()
        compose.onNodeWithContentDescription(LEVEL_68).assertIsDisplayed()
        compose.onNodeWithText(STATUS).assertIsDisplayed()

        // 合并后的语义树里只允许这两段文字：没有副标题、没有说明文字（AC-U01）
        val texts = collectTexts(compose.onRoot().fetchSemanticsNode()).sorted()
        assertEquals("首页文字只允许标题与状态句", listOf(STATUS, TITLE).sorted(), texts)

        // 触控目标 ≥48dp（AC-U04）：断言可点击节点（IconButton）而不是里面的 24dp 图标
        compose.onNode(hasContentDescription(SETTINGS) and hasClickAction())
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `home at 200 percent font keeps ring inside screen and status below it`() {
        compose.setContent {
            ChargeGuardTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = LocalDensity.current.density, fontScale = 2f)
                ) {
                    HomeScreen(state = state, notificationsEnabled = false, zone = zone)
                }
            }
        }

        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val ring = compose.onNodeWithContentDescription(LEVEL_68).fetchSemanticsNode().boundsInRoot
        val status = compose.onNodeWithText(STATUS).fetchSemanticsNode().boundsInRoot

        assertTrue("环必须完整落在屏宽内（无横向溢出）", ring.left >= root.left && ring.right <= root.right)
        assertTrue("状态句必须在环下方、不与环重叠", status.top >= ring.bottom - 1f)
        assertTrue("状态句不得横向溢出", status.right <= root.right + 1f)
        // 通知权限缺失时状态句不变，只多一个红点（不占状态句空间）
        compose.onNodeWithText(STATUS).assertIsDisplayed()
    }

    /**
     * P6.1：320dp 宽屏（320 − 48 = 272 < 300）下环不得横向溢出；
     * 200% 字号时状态句最多两行、不被截断。
     */
    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-xxhdpi")
    fun `home at 320dp width with 200 percent font keeps ring inside and status untruncated`() {
        val cooldown = GuardState(
            phase = Phase.COOLDOWN,
            settings = Settings(),
            level = 9,
            tier = Tier.T10,
            nextDue = PendingAlarm(Instant.parse("2026-12-09T13:30:00Z"), AlarmKind.REMIND)
        )
        compose.setContent {
            ChargeGuardTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = LocalDensity.current.density, fontScale = 2f)
                ) {
                    HomeScreen(state = cooldown, notificationsEnabled = true, zone = zone)
                }
            }
        }

        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val ring = compose.onNodeWithContentDescription(LEVEL_9).fetchSemanticsNode().boundsInRoot
        val status = compose.onNodeWithText(NEXT_REMINDER).fetchSemanticsNode().boundsInRoot

        val expectedDiameter = with(compose.density) { 272.dp.toPx() }
        val tolerance = with(compose.density) { 2.dp.toPx() }
        assertEquals("320dp 屏环径取可用宽度 272dp", expectedDiameter, ring.width, tolerance)
        assertTrue("环必须完整落在屏宽内", ring.left >= root.left && ring.right <= root.right)
        assertTrue("状态句不得横向溢出", status.left >= root.left && status.right <= root.right + 1f)
        // 状态句 17sp/24sp 行高，200% 下两行 = 96dp；超过说明换行失控或被截断
        assertTrue(
            "状态句最多两行，不得截断",
            status.height <= with(compose.density) { 100.dp.toPx() }
        )
        compose.onNodeWithText(NEXT_REMINDER).assertIsDisplayed()
    }

    @Test
    fun `settings rows keep labels readable and actions meet touch target`() {
        compose.setContent {
            ChargeGuardTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = LocalDensity.current.density, fontScale = 2f)
                ) {
                    SettingsScreen(
                        settings = Settings(),
                        previewTier = null,
                        onUpdate = {},
                        onPreview = { _, _ -> },
                        onOpenPermissions = {},
                        onOpenDiagnostics = {},
                        onBack = {}
                    )
                }
            }
        }

        // 200% 字号下关键标签仍可读（设置行改上下布局、不截断；单页滚动，需滚到可见处）
        compose.onNodeWithText(THRESHOLD).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(QUIET).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(PERMISSIONS).performScrollTo().assertIsDisplayed()
        // 试听按钮：断言可点击节点高度 ≥48dp（06 §6）
        compose.onNode(hasText(PREVIEW) and hasClickAction())
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `settings shows the system DND hint at 200 percent font when alarms are blocked`() {
        val status = mutableStateOf(AlarmDndStatus.ALLOWED)
        val context = RuntimeEnvironment.getApplication()
        val blockedHint = context.getString(R.string.settings_dnd_blocks_alarm)
        val checkHint = context.getString(R.string.settings_dnd_check_alarm)
        compose.setContent {
            ChargeGuardTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = LocalDensity.current.density, fontScale = 2f)
                ) {
                    SettingsScreen(
                        settings = state.settings,
                        previewTier = null,
                        onUpdate = {},
                        onPreview = { _, _ -> },
                        onOpenPermissions = {},
                        onOpenDiagnostics = {},
                        onBack = {},
                        alarmDndStatus = status.value
                    )
                }
            }
        }

        compose.onNodeWithText(blockedHint).assertDoesNotExist()
        compose.runOnIdle { status.value = AlarmDndStatus.BLOCKED }
        compose.onNodeWithText(blockedHint).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { status.value = AlarmDndStatus.CHECK_SETTINGS }
        compose.onNodeWithText(blockedHint).assertDoesNotExist()
        compose.onNodeWithText(checkHint).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `permission screen shows tri state with text and manual items do not block done`() {
        // 厂商两项恒 MANUAL：不计入「需设置 N 项」，按钮必须是「完成」
        val snapshot = PermissionSnapshot.of(
            mapOf(
                PermItem.NOTIFICATION to PermState.READY,
                PermItem.EXACT_ALARM to PermState.READY,
                PermItem.BATTERY to PermState.READY,
                PermItem.AUTOSTART to PermState.MANUAL,
                PermItem.POWER to PermState.MANUAL
            )
        )
        compose.setContent {
            ChargeGuardTheme { PermissionScreen(snapshot = snapshot, onBack = {}) }
        }

        compose.onNodeWithText(INTRO).assertIsDisplayed()
        // 状态点必须同时带文字（不用纯颜色传达状态）
        compose.onAllNodesWithText(READY).assertCountEquals(3)
        compose.onAllNodesWithText(MANUAL).assertCountEquals(2)
        compose.onNodeWithText(DONE).assertIsDisplayed()
    }

    @Test
    fun `permission screen with missing items offers the action button`() {
        val snapshot = PermissionSnapshot.of(
            mapOf(
                PermItem.NOTIFICATION to PermState.MISSING,
                PermItem.EXACT_ALARM to PermState.MISSING,
                PermItem.BATTERY to PermState.READY,
                PermItem.AUTOSTART to PermState.MANUAL,
                PermItem.POWER to PermState.MANUAL
            )
        )
        compose.setContent {
            ChargeGuardTheme { PermissionScreen(snapshot = snapshot, onBack = {}) }
        }

        compose.onAllNodesWithText(MISSING).assertCountEquals(2)
        compose.onAllNodesWithText(MANUAL).assertCountEquals(2)
        compose.onNodeWithText(ACTION).assertIsDisplayed()
    }

    /**
     * 权限行改版：整行可点（名称、状态点、箭头都在同一行语义内），箭头只是视觉指示。
     * 回归点：点「精确闹钟」文字所在行必须触发跳转，而不是只有箭头可点。
     */
    @Test
    fun `permission row reacts to a click anywhere on the row`() {
        val jumped = mutableListOf<PermItem>()
        val snapshot = PermissionSnapshot.of(
            mapOf(
                PermItem.NOTIFICATION to PermState.READY,
                PermItem.EXACT_ALARM to PermState.MISSING,
                PermItem.BATTERY to PermState.READY,
                PermItem.AUTOSTART to PermState.MANUAL,
                PermItem.POWER to PermState.MANUAL
            )
        )
        compose.setContent {
            ChargeGuardTheme {
                PermissionScreen(snapshot = snapshot, onJump = { jumped += it }, onBack = {})
            }
        }

        val row = compose.onNodeWithText(EXACT_ALARM_ROW)
        row.assertHeightIsAtLeast(48.dp)
        row.performClick()
        compose.runOnIdle { assertEquals(listOf(PermItem.EXACT_ALARM), jumped) }

        // 厂商项（MANUAL）同样整行可点：手动跳转到厂商页
        compose.onNodeWithText(AUTOSTART_ROW).performClick()
        compose.runOnIdle { assertEquals(listOf(PermItem.EXACT_ALARM, PermItem.AUTOSTART), jumped) }
    }

    @Test
    fun `settings permission row counts only missing items`() {
        compose.setContent {
            ChargeGuardTheme {
                SettingsScreen(
                    settings = Settings(),
                    previewTier = null,
                    onUpdate = {},
                    onPreview = { _, _ -> },
                    onOpenPermissions = {},
                    onOpenDiagnostics = {},
                    onBack = {},
                    permissionsMissing = 1
                )
            }
        }
        compose.onNodeWithText(NEED_ONE).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `diagnostics shows honest empty state when service and log are absent`() {
        val data = DiagnosticsSnapshot(
            uptimeMillis = null,
            events = emptyList(),
            degradeReasons = emptySet(),
            alarmTier = null,
            nextDueAt = null,
            boundaryAt = null,
            systemInfo = "Android 15 · Pixel 8"
        )
        compose.setContent {
            ChargeGuardTheme {
                DiagnosticsScreen(data = data, onCopy = {}, onClear = {}, onBack = {})
            }
        }

        compose.onNodeWithText(UPTIME).assertIsDisplayed()
        compose.onNodeWithText(RECENT).assertIsDisplayed()
        compose.onNodeWithText(DEGRADE).assertIsDisplayed()
        compose.onNodeWithText(ALARM_TIER).assertIsDisplayed()
        // 服务未运行时如实提示「需手动打开」，不显示 0 秒假运行时长
        compose.onNodeWithText(SERVICE_STOPPED).assertIsDisplayed()
        // 降级原因 / 闹钟档位 / 最近事件 三处空态为 —
        compose.onAllNodesWithText(PLACEHOLDER).assertCountEquals(3)
        compose.onNodeWithText(COPY_LOG).assertIsEnabled()
        compose.onNodeWithText(CLEAR_LOG).assertIsEnabled()
    }

    /** 递归收集语义树上的文字（含合并后的子节点） */
    private fun collectTexts(node: SemanticsNode): List<String> {
        val own = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()
        return own + node.children.flatMap { collectTexts(it) }
    }

    private companion object {
        const val TITLE = "记得充电"
        const val SETTINGS = "设置"
        const val LEVEL_68 = "电量 68%"
        const val LEVEL_9 = "电量 9%"
        const val STATUS = "守护中"
        const val NEXT_REMINDER = "下次提醒 21:30"
        const val THRESHOLD = "电量阈值"
        const val QUIET = "免打扰"
        const val PERMISSIONS = "权限"
        const val PREVIEW = "试听"
        const val INTRO = "以下设置用于保证锁屏后仍能提醒。"
        const val READY = "已就绪"
        const val MISSING = "未开启"
        const val MANUAL = "需手动开启"
        const val ACTION = "去设置"
        const val NEED_ONE = "需设置 1 项"
        const val EXACT_ALARM_ROW = "精确闹钟"
        const val AUTOSTART_ROW = "自启动"
        const val DONE = "完成"
        const val UPTIME = "服务运行时长"
        const val RECENT = "最近事件"
        const val DEGRADE = "降级原因"
        const val ALARM_TIER = "闹钟档位"
        const val PLACEHOLDER = "—"
        const val COPY_LOG = "复制日志"
        const val CLEAR_LOG = "清除日志"
        const val SERVICE_STOPPED = "服务未运行，需手动打开应用"
    }
}
