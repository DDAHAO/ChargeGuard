package com.chargeguard.ui.permission

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.chargeguard.R
import com.chargeguard.platform.PermItem
import com.chargeguard.platform.PermState
import com.chargeguard.platform.PermissionSnapshot
import com.chargeguard.ui.components.GroupedCard
import com.chargeguard.ui.theme.Dimens
import com.chargeguard.ui.theme.LocalChargeGuardPalette

/**
 * 权限页（06 文档 §3 S3、07 文档；P7 契约第 1–3 条）。
 *
 * - 五项三态来自 [PermissionSnapshot]（真检测；厂商两项恒 MANUAL）；
 * - 状态点必须带文字（不用纯颜色传达状态）；点色：READY 绿 / MISSING 红 / MANUAL 灰；
 * - 未因失败转文案例外的行可点击箭头逐项跳转；连续失败 2 次的项隐藏箭头、只展示路径文案；
 * - 底部主按钮：有 MISSING 时 `去设置`（跳第一项缺失），否则 `完成`（返回）。
 *
 * 跳转成败与 ROM 组件命中只能真机验证（P7 契约第 7 条，P9 补）。
 */
@Composable
fun PermissionScreen(
    snapshot: PermissionSnapshot,
    manualItems: Set<PermItem> = emptySet(),
    onJump: (PermItem) -> Unit = {},
    onBack: () -> Unit
) {
    val palette = LocalChargeGuardPalette.current

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 边到边：状态栏内边距在滚动之外，导航栏内边距在滚动之内
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = Dimens.pageHorizontal)
                .padding(bottom = Dimens.space24),
            verticalArrangement = Arrangement.spacedBy(Dimens.space16)
        ) {
            Row(
                modifier = Modifier.heightIn(min = Dimens.touchTarget),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(Dimens.touchTarget)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(id = R.string.settings_back),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = stringResource(id = R.string.settings_permissions),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // 全应用唯一允许的解释性文案（06 §3 S3、§5 perm_intro）
            Text(
                text = stringResource(id = R.string.perm_intro),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            GroupedCard {
                PermissionSnapshot.ORDER.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(
                            thickness = Dimens.hairline,
                            color = palette.hairline
                        )
                    }
                    val state = snapshot.stateOf(item)
                    val exhausted = item in manualItems
                    PermissionRow(
                        name = stringResource(id = nameResOf(item)),
                        state = state,
                        showArrow = !exhausted,
                        onClick = { if (!exhausted) onJump(item) }
                    )
                    // 厂商项无 API 可查，始终给路径（D-12）；其余项在连续失败 2 次后转文案
                    if (state == PermState.MANUAL || exhausted) {
                        PathHint(stringResource(id = pathResOf(item)))
                    }
                    if (item == PermItem.AUTOSTART) {
                        // 后台锁定没有可跳转的系统页，只给路径（07 §3）
                        PathHint(stringResource(id = R.string.perm_locked_hint))
                    }
                }
            }

            Spacer(modifier = Modifier.heightIn(min = Dimens.space24))

            val firstMissing = snapshot.firstMissing
            Button(
                onClick = { if (firstMissing == null) onBack() else onJump(firstMissing) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimens.touchTarget)
            ) {
                Text(
                    text = stringResource(
                        id = if (firstMissing == null) R.string.perm_done else R.string.perm_action
                    ),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    name: String,
    state: PermState,
    showArrow: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalChargeGuardPalette.current
    Row(
        // 整行可点（P6 修订）：箭头只是「可跳转」的视觉指示，不是唯一点击区
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.touchTarget)
            .clickable(enabled = showArrow, onClick = onClick)
            .padding(start = Dimens.space16),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 状态点 + 文字：不用纯颜色传达状态（06 §6）
            Box(
                modifier = Modifier
                    .size(Dimens.badgeDot)
                    .background(dotColorOf(state, palette.accent, palette.neutral), CircleShape)
            )
            Text(
                text = stringResource(id = statusResOf(state)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = Dimens.space8)
            )
        }
        if (showArrow) {
            // 纯视觉指示：点击由整行承担，不再给箭头单独的可点区域
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = palette.neutral,
                modifier = Modifier.padding(horizontal = Dimens.space12)
            )
        } else {
            Spacer(modifier = Modifier.size(Dimens.space16))
        }
    }
}

/** 路径文案（跳转兜底；只写路径，不写「点击这里」「已自动设置」） */
@Composable
private fun PathHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Dimens.space16, end = Dimens.space16, bottom = Dimens.space12)
    )
}

@Composable
private fun statusResOf(state: PermState): Int = when (state) {
    PermState.READY -> R.string.perm_ready
    PermState.MISSING -> R.string.perm_missing
    PermState.MANUAL -> R.string.perm_manual
}

private fun dotColorOf(state: PermState, accent: Color, neutral: Color): Color = when (state) {
    PermState.READY -> accent
    PermState.MISSING -> MISSING_DOT
    PermState.MANUAL -> neutral
}

private fun nameResOf(item: PermItem): Int = when (item) {
    PermItem.NOTIFICATION -> R.string.perm_notification
    PermItem.EXACT_ALARM -> R.string.perm_exact_alarm
    PermItem.BATTERY -> R.string.perm_battery
    PermItem.AUTOSTART -> R.string.perm_autostart
    PermItem.POWER -> R.string.perm_power
}

private fun pathResOf(item: PermItem): Int = when (item) {
    PermItem.NOTIFICATION -> R.string.perm_path_notification
    PermItem.EXACT_ALARM -> R.string.perm_path_exact_alarm
    PermItem.BATTERY -> R.string.perm_path_battery
    PermItem.AUTOSTART -> R.string.perm_path_autostart
    PermItem.POWER -> R.string.perm_path_power
}

/** MISSING 红点（浅色 T5 `#B3261E`）；不随主题变，深色下也有足够对比 */
private val MISSING_DOT = Color(0xFFB3261E)