package com.chargeguard.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.chargeguard.data.DiagnosticsSnapshot
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.platform.PermItem
import com.chargeguard.platform.PermState
import com.chargeguard.platform.PermissionSnapshot
import com.chargeguard.ui.diagnostics.DiagnosticsScreen
import com.chargeguard.ui.home.HomeScreen
import com.chargeguard.ui.permission.PermissionScreen
import com.chargeguard.ui.settings.SettingsScreen
import com.chargeguard.ui.theme.ChargeGuardTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 截图取证（P6 契约第 6 条）：无设备时的唯一可接受视觉证据。
 *
 * 覆盖矩阵：首页 / 设置 / 权限 / 诊断 × 浅色 / 深色 × 字号 100% / 200%，共 16 张，
 * 输出到 `docs/screenshots/`（`<page>-<theme>-<scale>.png`）。
 *
 * 运行方式（只在需要出图时）：`./gradlew :app:testDebugUnitTest -PcaptureScreenshots`
 * 未传该参数时 `captureRoboImage` 为 no-op（Roborazzi 记录模式关闭），日常跑测不产文件。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun captureSixteenScreens() {
        val repoRoot = File(System.getProperty("user.dir")).parentFile
        val outputDir = File(repoRoot, SCREENSHOT_DIR).apply { mkdirs() }

        // 只 setContent 一次：切换内容靠状态驱动，避免多次 setContent 的限制
        val slot = mutableStateOf<(@Composable () -> Unit)?>(null)
        compose.setContent {
            Box(modifier = Modifier) { slot.value?.invoke() }
        }

        themes.forEach { (themeName, dark) ->
            scales.forEach { (scaleName, fontScale) ->
                Page.entries.forEach { page ->
                    slot.value = { ScreenshotPage(page = page, dark = dark, fontScale = fontScale, zone = zone) }
                    compose.waitForIdle()
                    compose.onRoot().captureRoboImage(
                        file = File(outputDir, "${page.fileName}-$themeName-$scaleName.png")
                    )
                }
            }
        }
    }

    private companion object {
        const val SCREENSHOT_DIR = "docs/screenshots"

        val themes = listOf("light" to false, "dark" to true)
        val scales = listOf("100" to 1f, "200" to 2f)
    }
}

/** 四页 × 两主题 × 两字号 = 16 张，文件名 `<page>-<theme>-<scale>.png` */
private enum class Page(val fileName: String) {
    HOME("home"),
    SETTINGS("settings"),
    PERMISSION("permission"),
    DIAGNOSTICS("diagnostics")
}

/** 截图用固定状态（MONITORING / 68%，不依赖真机与真实电量） */
private val screenshotState = GuardState(
    phase = Phase.MONITORING,
    settings = Settings(),
    level = 68
)

/** 截图用权限快照：1 项 MISSING（精确闹钟）+ 2 项 MANUAL（厂商）→ 需设置 1 项 */
private val screenshotPermissions = PermissionSnapshot.of(
    mapOf(
        PermItem.NOTIFICATION to PermState.READY,
        PermItem.EXACT_ALARM to PermState.MISSING,
        PermItem.BATTERY to PermState.READY,
        PermItem.AUTOSTART to PermState.MANUAL,
        PermItem.POWER to PermState.MANUAL
    )
)

/** 截图用诊断数据：固定四项 + 系统信息，不依赖真机与真实日志 */
private val screenshotDiagnostics = DiagnosticsSnapshot(
    uptimeMillis = 3_723_000L,
    events = listOf(
        "18:00:00  BOOT  info  lv=68",
        "18:00:15  SERVICE_START  info  lv=68",
        "18:30:00  ALERT_FINISH  info  T30 lv=18",
        "18:30:00  UNPLUG_COOLDOWN  info  lv=18"
    ),
    degradeReasons = setOf(DegradeReason.EXACT_ALARM_UNAVAILABLE),
    alarmTier = Tier.T30,
    nextDueAt = java.time.Instant.parse("2026-12-09T11:00:00Z"),
    boundaryAt = java.time.Instant.parse("2026-12-09T14:00:00Z"),
    systemInfo = "Android 15 · Pixel 8"
)

@Composable
private fun ScreenshotPage(page: Page, dark: Boolean, fontScale: Float, zone: ZoneId) {
    val density = LocalDensity.current.density
    ChargeGuardTheme(darkTheme = dark) {
        CompositionLocalProvider(LocalDensity provides Density(density = density, fontScale = fontScale)) {
            when (page) {
                Page.HOME -> HomeScreen(
                    state = screenshotState,
                    notificationsEnabled = true,
                    zone = zone
                )
                Page.SETTINGS -> SettingsScreen(
                    settings = Settings(),
                    previewTier = null,
                    onUpdate = {},
                    onPreview = { _, _ -> },
                    onOpenPermissions = {},
                    onOpenDiagnostics = {},
                    onBack = {},
                    // 截图取真实三态示例：1 项未开启 → 「需设置 1 项」
                    permissionsMissing = screenshotPermissions.missingCount
                )
                Page.PERMISSION -> PermissionScreen(snapshot = screenshotPermissions, onBack = {})
                Page.DIAGNOSTICS -> DiagnosticsScreen(
                    data = screenshotDiagnostics,
                    onCopy = {},
                    onClear = {},
                    onBack = {},
                    zone = zone
                )
            }
        }
    }
}