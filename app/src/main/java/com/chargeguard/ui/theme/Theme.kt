package com.chargeguard.ui.theme

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// 主题静态（P6 冷启动契约）：不使用动态取色，全部颜色来自 06 文档 §2 的固定令牌。
private val LightColors = lightColorScheme(
    primary = LightAccent,
    onPrimary = Color.White,
    secondary = LightAccent,
    onSecondary = Color.White,
    background = LightBackground,
    onBackground = LightText,
    surface = LightBackground,
    onSurface = LightText,
    surfaceVariant = LightCard,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainer = LightCard,
    surfaceContainerHigh = LightCard,
    surfaceContainerHighest = LightCard,
    surfaceContainerLow = LightCard,
    surfaceContainerLowest = LightCard,
    outline = LightTextSecondary,
    outlineVariant = LightHairline,
    error = LightWarningT5,
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = DarkAccent,
    onPrimary = DarkBackground,
    secondary = DarkAccent,
    onSecondary = DarkBackground,
    background = DarkBackground,
    onBackground = DarkText,
    surface = DarkBackground,
    onSurface = DarkText,
    surfaceVariant = DarkCard,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainer = DarkCard,
    surfaceContainerHigh = DarkCard,
    surfaceContainerHighest = DarkCard,
    surfaceContainerLow = DarkCard,
    surfaceContainerLowest = DarkCard,
    outline = DarkTextSecondary,
    outlineVariant = DarkHairline,
    error = DarkWarningT5,
    onError = DarkBackground
)

/**
 * 深浅色跟随系统，不提供手动切换（D-10）；动态取色关闭（P6 契约第 1 条）。
 */
@Composable
fun ChargeGuardTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val motionEnabled = rememberMotionEnabled()
    CompositionLocalProvider(
        LocalChargeGuardPalette provides palette,
        LocalMotionEnabled provides motionEnabled
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = ChargeGuardTypography,
            shapes = ChargeGuardShapes,
            content = content
        )
    }
}

/**
 * 系统「移除动画」（开发者选项动画缩放 0 或 `areAnimatorsEnabled()` 为 false）时全部动效关闭，
 * 含 crossfade、spring 与脉动（P6 契约首页第 5 条）。
 */
@Composable
private fun rememberMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        scale != 0f && ValueAnimator.areAnimatorsEnabled()
    }
}