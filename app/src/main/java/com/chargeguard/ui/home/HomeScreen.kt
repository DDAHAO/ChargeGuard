package com.chargeguard.ui.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import com.chargeguard.R
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Tier
import com.chargeguard.ui.components.BatteryRing
import com.chargeguard.ui.theme.Dimens
import com.chargeguard.ui.theme.LocalChargeGuardPalette
import com.chargeguard.ui.theme.LocalMotionEnabled
import com.chargeguard.ui.theme.Motion
import com.chargeguard.ui.theme.STACKED_FONT_SCALE
import java.time.ZoneId

/**
 * 首页（06 文档 §3 S1；P6 契约首页）。结构**只允许四件**：
 * 标题「记得充电」、右上设置入口（图标 + 文字）、电量环、状态句。没有副标题、说明文字、按钮（AC-U01）。
 *
 * - 状态句与通知共用一份判定口径（[HomeStatusMapper] ↔ `NotificationMapper`），AC-U06；
 * - 环与数字按档位着色；通知权限缺失只用设置图标红点，不占状态句空间；
 * - 状态句 `liveRegion = Polite`；环整块只读「电量 68%」；
 * - 脉动仅 `ALERTING`，且系统移除动画时全部动效关闭。
 */
@Composable
fun HomeScreen(
    state: GuardState,
    notificationsEnabled: Boolean,
    exactAlarmMissing: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
    onSettingsClick: () -> Unit = {}
) {
    val palette = LocalChargeGuardPalette.current
    val motionEnabled = LocalMotionEnabled.current
    val status = HomeStatusMapper.of(state, zone)
    val ringColor = ringColorOf(state, palette.accent, palette.warningT30, palette.warningT10, palette.warningT5, palette.neutral)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 页面边到边：标题区从状态栏下方开始，不再贴顶或被状态栏压住
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = Dimens.pageHorizontal)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimens.touchTarget)
                    .padding(top = Dimens.space12),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(id = R.string.app_name),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                SettingsEntry(
                    notificationsEnabled = notificationsEnabled,
                    exactAlarmMissing = exactAlarmMissing,
                    onClick = onSettingsClick
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BatteryRing(
                    level = state.level,
                    color = ringColor,
                    pulse = state.phase == Phase.ALERTING,
                    threshold = state.settings.threshold
                )
                Spacer(modifier = Modifier.height(Dimens.space24))
                StatusSentence(status = status, motionEnabled = motionEnabled)
            }
        }
    }
}

@Composable
private fun SettingsEntry(
    notificationsEnabled: Boolean,
    exactAlarmMissing: Boolean,
    onClick: () -> Unit
) {
    val label = stringResource(id = R.string.settings_title)
    // 红点只在通知/精确闹钟 MISSING 时出现；按展示顺序取第一个，保证 TalkBack 读到具体缺项
    val issue = when {
        !notificationsEnabled -> stringResource(id = R.string.home_notif_denied)
        exactAlarmMissing -> stringResource(id = R.string.home_exact_denied)
        else -> null
    }
    // 字号 ≥150% 退回纯图标：200% 字号 + 320dp 窄屏下「标题 + 图标 + 文字」会横向溢出
    val showLabel = LocalDensity.current.fontScale < STACKED_FONT_SCALE
    Box {
        Row(
            modifier = Modifier
                .heightIn(min = Dimens.touchTarget)
                // 标签放在可点击节点上：clearAndSetSemantics 会连同链上后续 clickable 的点击语义一起清掉，
                // 所以这里用普通 semantics，可见文字单独清出语义树（整块只读「设置」）。
                .semantics {
                    contentDescription = label
                    if (issue != null) stateDescription = issue
                }
                .clickable(onClick = onClick)
                .padding(horizontal = Dimens.space8),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (issue != null) {
                    // 通知/精确闹钟缺失只做红点标记，不改状态句（06 §3 S1、P7 契约第 2 条）
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(Dimens.badgeDot)
                            .background(MaterialTheme.colorScheme.error, CircleShape)
                    )
                }
            }
            if (showLabel) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // 可见文字不重复进语义树：AC-U01「首页文字只允许标题与状态句」口径不变
                    modifier = Modifier
                        .padding(start = Dimens.space8)
                        .clearAndSetSemantics { }
                )
            }
        }
    }
}

@Composable
private fun StatusSentence(status: HomeStatus, motionEnabled: Boolean) {
    val text = statusText(status)
    val modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (motionEnabled) {
        Crossfade(
            targetState = text,
            animationSpec = tween(durationMillis = Motion.STATUS_FADE_MS),
            modifier = modifier,
            label = "status"
        ) { current ->
            StatusText(current)
        }
    } else {
        StatusText(text, modifier)
    }
}

@Composable
private fun StatusText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = Dimens.space8),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
        maxLines = 2
    )
}

@Composable
private fun statusText(status: HomeStatus): String = when (status.kind) {
    HomeStatusKind.MONITORING -> stringResource(id = R.string.state_monitoring)
    HomeStatusKind.NEXT_REMINDER ->
        stringResource(id = R.string.state_next_reminder, status.clock ?: UNKNOWN_CLOCK)
    HomeStatusKind.ALERTING -> stringResource(id = R.string.state_alerting)
    HomeStatusKind.DEFERRED -> stringResource(id = R.string.state_deferred, status.clock ?: UNKNOWN_CLOCK)
    HomeStatusKind.SOON -> stringResource(id = R.string.state_soon)
    HomeStatusKind.CHARGING -> stringResource(id = R.string.state_charging)
    HomeStatusKind.DISABLED -> stringResource(id = R.string.state_disabled)
    HomeStatusKind.FAULT -> stringResource(id = R.string.state_fault)
    HomeStatusKind.READING -> stringResource(id = R.string.state_reading)
}

/** 环与数字着色：正常/充电用强调绿，低电用档位警示色，静默/关闭用中性灰，异常用红 */
private fun ringColorOf(
    state: GuardState,
    accent: androidx.compose.ui.graphics.Color,
    t30: androidx.compose.ui.graphics.Color,
    t10: androidx.compose.ui.graphics.Color,
    t5: androidx.compose.ui.graphics.Color,
    neutral: androidx.compose.ui.graphics.Color
): androidx.compose.ui.graphics.Color {
    if (state.level < 0) return neutral
    return when (state.phase) {
        Phase.MONITORING, Phase.CHARGING -> accent
        Phase.COOLDOWN, Phase.ALERTING -> when (state.tier) {
            Tier.T30 -> t30
            Tier.T10 -> t10
            Tier.T5 -> t5
            null -> accent
        }
        Phase.DEFERRED, Phase.DISABLED -> neutral
        Phase.FAULT -> t5
    }
}

private const val UNKNOWN_CLOCK = "--"