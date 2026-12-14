package com.chargeguard.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chargeguard.R
import com.chargeguard.ui.theme.Dimens
import com.chargeguard.ui.theme.LocalChargeGuardPalette
import com.chargeguard.ui.theme.LocalMotionEnabled
import com.chargeguard.ui.theme.Motion
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 电量环（06 文档 §3 S1、P6 契约首页第 2 条）：
 * `Canvas` + `drawArc` 自绘，不用 `CircularProgressIndicator`（样式不可控）。
 * 直径 220dp、环宽 12dp、圆头、起点 −90°；中心 64sp 数字 + 20sp `%`。
 *
 * 阈值刻度：在 [threshold] 对应的角度画一条横跨环宽的短径向线，让「到这条线就会提醒」一眼可读。
 * 纯视觉标记，不新增文字、不改环径、不参与语义（环整块仍只读电量）。
 *
 * 无障碍：整块合并后只读「电量 68%」（数字与 `%` 不单独发音）。
 * 字号 200% 时环径按 fontScale 放大（上限 300dp），保证环与数字不重叠。
 */
@Composable
fun BatteryRing(
    level: Int,
    color: Color,
    modifier: Modifier = Modifier,
    pulse: Boolean = false,
    threshold: Int = 20
) {
    val palette = LocalChargeGuardPalette.current
    val motionEnabled = LocalMotionEnabled.current
    val fontScale = LocalDensity.current.fontScale
    // 200% 字号时环径随 fontScale 放大，上限 300dp；实际直径再受可用宽度约束（见下方 BoxWithConstraints）
    val scaledDiameter = Dimens.ringDiameter * max(1f, min(fontScale, MAX_FONT_SCALE))

    val targetProgress = if (level < 0) 0f else (level.coerceIn(0, 100) / 100f)
    val progress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = if (motionEnabled) {
            // 06 §2：环进度 300ms tween（P6 裁决：不用 spring——时长不可控且无法用 mainClock 断言）
            tween(durationMillis = Motion.RING_TWEEN_MS, easing = FastOutSlowInEasing)
        } else {
            tween(durationMillis = 0)
        },
        label = "ring"
    )

    val pulseAlpha = if (pulse && motionEnabled) {
        val transition = rememberInfiniteTransition(label = "pulse")
        val alpha by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.45f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = Motion.PULSE_PERIOD_MS / 2),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulseAlpha"
        )
        alpha
    } else {
        1f
    }

    val description = if (level < 0) {
        stringResource(id = R.string.home_level_unknown)
    } else {
        stringResource(id = R.string.home_level_description, level)
    }

    val arcColor = color.copy(alpha = color.alpha * pulseAlpha)

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        // P6.1：环径取 min(缩放后 300dp 上限, 可用宽度)。HomeScreen 已用 24dp×2 页边距收紧约束，
        // 因此 maxWidth 即「屏宽 − 48dp」：411dp 屏 → 300dp，320dp 屏 → 272dp，不会横向溢出。
        val diameter = minOf(scaledDiameter, maxWidth)
        Box(
            modifier = Modifier
                .size(diameter)
                .clearAndSetSemantics { contentDescription = description },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = Dimens.ringStroke.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(inset, inset)
                drawArc(
                    color = palette.track,
                    startAngle = START_ANGLE,
                    sweepAngle = FULL_SWEEP,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                if (progress > 0f) {
                    drawArc(
                        color = arcColor,
                        startAngle = START_ANGLE,
                        sweepAngle = FULL_SWEEP * progress,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
                // 阈值刻度：横跨环宽的径向短线，角度与进度同口径（起点 −90°，顺时针）
                val centerRadius = (size.minDimension - stroke) / 2f
                val inner = centerRadius - stroke / 2f
                val outer = centerRadius + stroke / 2f
                val radians = Math.toRadians((START_ANGLE + FULL_SWEEP * threshold / 100f).toDouble())
                val unitX = cos(radians).toFloat()
                val unitY = sin(radians).toFloat()
                val centerX = size.width / 2f
                val centerY = size.height / 2f
                drawLine(
                    color = palette.neutral,
                    start = Offset(centerX + unitX * inner, centerY + unitY * inner),
                    end = Offset(centerX + unitX * outer, centerY + unitY * outer),
                    strokeWidth = Dimens.ringNotch.toPx(),
                    cap = StrokeCap.Butt
                )
            }

            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (level < 0) UNKNOWN else level.toString(),
                    style = MaterialTheme.typography.displayLarge,
                    color = arcColor
                )
                if (level >= 0) {
                    Text(
                        text = PERCENT,
                        style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium),
                        color = arcColor,
                        modifier = Modifier.padding(bottom = Dimens.space12)
                    )
                }
            }
        }
    }
}

/** 起点 −90°（12 点方向） */
private const val START_ANGLE = -90f
private const val FULL_SWEEP = 360f

/** 电量未知时的占位（06 文档 §3 S1） */
private const val UNKNOWN = "--"
private const val PERCENT = "%"

/** 字号放大时环径放大上限（P6.1：再大也不会超过可用宽度） */
private const val MAX_FONT_SCALE = 1.36f