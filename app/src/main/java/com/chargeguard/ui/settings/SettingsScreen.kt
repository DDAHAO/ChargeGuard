package com.chargeguard.ui.settings

import android.app.TimePickerDialog
import android.content.Context
import android.media.AudioManager
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chargeguard.BuildConfig
import com.chargeguard.R
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.platform.AlarmDndStatus
import com.chargeguard.ui.components.GroupedCard
import com.chargeguard.ui.theme.Dimens
import com.chargeguard.ui.theme.LocalChargeGuardPalette
import com.chargeguard.ui.theme.STACKED_FONT_SCALE
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 设置页（06 文档 §3 S2；P6 契约第 3 条）。
 *
 * 三组卡片 + 组内 1dp hairline，不写分组标题：
 * 1. 电量阈值（步长 5）+ 重复提醒三行只读（D-11）；
 * 2. 提醒音量（10–100，步长 10）+ 试听、免打扰开关 + 起止时间（关闭置灰）；
 * 3. 守护开关（二次确认）、权限行（→ S3）、版本行（长按 → S4，不写提示）。
 *
 * 字号 200% 时设置行改上下布局（06 §6）；滑块触控高度 64dp（48dp + ±8dp 外扩）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    settings: Settings,
    previewTier: Tier?,
    onUpdate: ((Settings) -> Settings) -> Unit,
    onPreview: (Int, Tier) -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onBack: () -> Unit,
    permissionsMissing: Int = 0,
    alarmDndStatus: AlarmDndStatus = AlarmDndStatus.ALLOWED
) {
    val context = LocalContext.current
    val palette = LocalChargeGuardPalette.current
    var confirmDisable by remember { mutableStateOf(false) }
    var mutedWarned by remember { mutableStateOf(false) }

    // 滑块本地值：拖动只更新本地，松手才落盘（避免每一步写一次 DataStore）
    var threshold by remember(settings.threshold) { mutableIntStateOf(settings.threshold) }
    var volume by remember(settings.volume) { mutableIntStateOf(settings.volume) }

    // 试听档位循环（05 §6）：T30 → T10 → T5 → T30；首击优先当前低电档位，无低电档位用 T30
    var previewIndex by remember(previewTier) {
        mutableIntStateOf(PREVIEW_ORDER.indexOf(previewTier ?: Tier.T30).coerceAtLeast(0))
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 边到边：状态栏内边距放在滚动之外（滚动内容不会钻到状态栏下），导航栏内边距放在滚动之内（滚到底仍留安全区）
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = Dimens.pageHorizontal)
                .padding(bottom = Dimens.space32),
            verticalArrangement = Arrangement.spacedBy(Dimens.space12)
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
                    text = stringResource(id = R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // ------------------------------------------------ 组 1：阈值 + 重复提醒
            GroupedCard {
                SettingRow(
                    label = stringResource(id = R.string.settings_threshold),
                    value = stringResource(id = R.string.settings_percent, threshold)
                )
                StepperSlider(
                    value = threshold,
                    min = Settings.THRESHOLD_MIN,
                    max = Settings.THRESHOLD_MAX,
                    step = Settings.THRESHOLD_STEP,
                    sliderDescription = stringResource(id = R.string.settings_threshold),
                    decreaseLabel = stringResource(id = R.string.settings_threshold_dec),
                    increaseLabel = stringResource(id = R.string.settings_threshold_inc),
                    minLabel = stringResource(id = R.string.settings_percent, Settings.THRESHOLD_MIN),
                    maxLabel = stringResource(id = R.string.settings_percent, Settings.THRESHOLD_MAX),
                    onValueChange = { threshold = it },
                    onCommit = {
                        if (threshold != settings.threshold) {
                            onUpdate { it.copy(threshold = threshold) }
                        }
                    }
                )
                CardDivider()
                InfoRow(stringResource(id = R.string.settings_intervals), caption = true)
                InfoRow(stringResource(id = R.string.settings_interval_row, threshold, TIER_T30_MINUTES))
                InfoRow(stringResource(id = R.string.settings_interval_row, TIER_T10_LEVEL, TIER_T10_MINUTES))
                InfoRow(stringResource(id = R.string.settings_interval_row, TIER_T5_LEVEL, TIER_T5_MINUTES))
                Spacer(modifier = Modifier.heightIn(min = Dimens.space4))
            }

            // ------------------------------------------------ 组 2：音量 + 免打扰
            GroupedCard {
                SettingRow(
                    label = stringResource(id = R.string.settings_volume),
                    value = stringResource(id = R.string.settings_volume_value, volume),
                    trailing = {
                        TextButton(
                            modifier = Modifier.heightIn(min = Dimens.touchTarget),
                            onClick = {
                                if (alarmDndStatus != AlarmDndStatus.BLOCKED) {
                                    warnIfAlarmMuted(context, mutedWarned)
                                    mutedWarned = true
                                }
                                // 05 §6：每次点击播下一档（循环），只播一遍，不写 lastAlertAt
                                val tier = PREVIEW_ORDER[previewIndex]
                                previewIndex = (previewIndex + 1) % PREVIEW_ORDER.size
                                onPreview(volume, tier)
                            }
                        ) {
                            Text(text = stringResource(id = R.string.settings_preview))
                        }
                    }
                )
                StepperSlider(
                    value = volume,
                    min = Settings.VOLUME_MIN,
                    max = Settings.VOLUME_MAX,
                    step = VOLUME_STEP,
                    sliderDescription = stringResource(id = R.string.settings_volume),
                    decreaseLabel = stringResource(id = R.string.settings_volume_dec),
                    increaseLabel = stringResource(id = R.string.settings_volume_inc),
                    minLabel = stringResource(id = R.string.settings_volume_value, Settings.VOLUME_MIN),
                    maxLabel = stringResource(id = R.string.settings_volume_value, Settings.VOLUME_MAX),
                    onValueChange = { volume = it },
                    onCommit = {
                        if (volume != settings.volume) {
                            onUpdate { it.copy(volume = volume) }
                        }
                    }
                )
                val dndHint = when (alarmDndStatus) {
                    AlarmDndStatus.BLOCKED -> R.string.settings_dnd_blocks_alarm
                    AlarmDndStatus.CHECK_SETTINGS -> R.string.settings_dnd_check_alarm
                    AlarmDndStatus.ALLOWED -> null
                }
                if (dndHint != null) {
                    Text(
                        text = stringResource(dndHint),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = Dimens.space16, end = Dimens.space16, bottom = Dimens.space12)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                CardDivider()
                SettingRow(
                    label = stringResource(id = R.string.settings_quiet),
                    value = "",
                    trailing = {
                        Switch(
                            checked = settings.quietEnabled,
                            onCheckedChange = { checked -> onUpdate { it.copy(quietEnabled = checked) } }
                        )
                    }
                )
                TimeRow(
                    label = stringResource(id = R.string.settings_quiet_start),
                    time = settings.quietStart,
                    enabled = settings.quietEnabled,
                    onPick = { picked -> onUpdate { it.copy(quietStart = picked) } }
                )
                TimeRow(
                    label = stringResource(id = R.string.settings_quiet_end),
                    time = settings.quietEnd,
                    enabled = settings.quietEnabled,
                    onPick = { picked -> onUpdate { it.copy(quietEnd = picked) } }
                )
            }

            // ------------------------------------------------ 组 3：守护 / 权限 / 版本
            GroupedCard {
                SettingRow(
                    label = stringResource(id = R.string.settings_guard),
                    value = "",
                    trailing = {
                        Switch(
                            checked = settings.guardEnabled,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    onUpdate { it.copy(guardEnabled = true) }
                                } else {
                                    confirmDisable = true
                                }
                            }
                        )
                    }
                )
                CardDivider()
                SettingRow(
                    label = stringResource(id = R.string.settings_permissions),
                    // N 只统计 MISSING（P7 契约第 2 条）；为 0 时显示「已就绪」
                    value = if (permissionsMissing == 0) {
                        stringResource(id = R.string.perm_ready)
                    } else {
                        stringResource(id = R.string.settings_permissions_missing, permissionsMissing)
                    },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = palette.neutral
                        )
                    },
                    // MISSING 用警示色：与首页设置图标红点同一套视觉语言（文字本身已说明状态，不靠颜色单独传达）
                    valueColor = if (permissionsMissing == 0) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        palette.warningT5
                    },
                    modifier = Modifier.clickable(onClick = onOpenPermissions)
                )
                CardDivider()
                // 版本行：长按进诊断页，不写"长按"提示（06 §3 S2）；Release 同样可进（不看 BuildConfig.DEBUG）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimens.touchTarget)
                        .combinedClickable(
                            onClick = {}, // 单击无行为：诊断页只能长按进入
                            onLongClick = onOpenDiagnostics
                        )
                        .padding(horizontal = Dimens.space16),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(id = R.string.settings_version, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.neutral,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (confirmDisable) {
        AlertDialog(
            onDismissRequest = { confirmDisable = false },
            title = { Text(text = stringResource(id = R.string.confirm_disable_title)) },
            text = { Text(text = stringResource(id = R.string.confirm_disable_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDisable = false
                        onUpdate { it.copy(guardEnabled = false) }
                    }
                ) {
                    Text(text = stringResource(id = R.string.confirm_disable_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisable = false }) {
                    Text(text = stringResource(id = R.string.confirm_cancel))
                }
            }
        )
    }
}

/** 组内 1dp hairline 分隔线（06 §3 S2） */
@Composable
private fun CardDivider() {
    HorizontalDivider(
        thickness = Dimens.hairline,
        color = LocalChargeGuardPalette.current.hairline
    )
}

/**
 * 设置行：默认「标签 + 值 + 尾部控件」横排；字号 ≥150% 时改上下布局（06 §6，200% 不截断）。
 */
@Composable
private fun SettingRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    minHeight: Dp = Dimens.touchTarget,
    valueColor: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    val stacked = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    if (stacked) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .padding(horizontal = Dimens.space16, vertical = Dimens.space12),
            verticalArrangement = Arrangement.spacedBy(Dimens.space4)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (value.isNotEmpty()) {
                    // 值与尾部控件相邻（不再一左一右拉开），值为空时尾部控件仍靠右
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyLarge,
                        color = valueColor,
                        modifier = Modifier.padding(end = Dimens.space12)
                    )
                    trailing?.invoke()
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                    trailing?.invoke()
                }
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .padding(horizontal = Dimens.space16),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (value.isNotEmpty()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    color = valueColor,
                    textAlign = TextAlign.End
                )
            }
            trailing?.invoke()
        }
    }
}

/** 只读信息行（重复提醒三行）：36dp 紧凑行高 + 次文本色，不做成 48dp 可点击行的样子 */
@Composable
private fun InfoRow(text: String, caption: Boolean = false) {
    val palette = LocalChargeGuardPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.infoRowHeight)
            .padding(horizontal = Dimens.space16),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = if (caption) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium,
            color = if (caption) palette.neutral else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 「− / 滑块 / +」步进行（06 §3 S2）。
 *
 * - 步进按钮 48dp，老人点比拖准；到边界即禁用，禁用本身传达取值范围；
 * - 滑块两端下方各标一次极值，不另写说明文字；
 * - 滑块配色显式取令牌，**不用 M3 默认 `secondaryContainer`**（未覆盖时是淡紫，与绿色体系冲突）。
 */
@Composable
private fun StepperSlider(
    value: Int,
    min: Int,
    max: Int,
    step: Int,
    sliderDescription: String,
    decreaseLabel: String,
    increaseLabel: String,
    minLabel: String,
    maxLabel: String,
    onValueChange: (Int) -> Unit,
    onCommit: () -> Unit
) {
    val palette = LocalChargeGuardPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space8),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StepperButton(
            symbol = MINUS_SIGN,
            label = decreaseLabel,
            enabled = value > min,
            onClick = {
                onValueChange((value - step).coerceIn(min, max))
                onCommit()
            }
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(),
            // 区间数 = (max − min) / step，中间刻度数 = 区间数 − 1
            steps = ((max - min) / step) - 1,
            colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
                activeTickColor = MaterialTheme.colorScheme.onPrimary,
                inactiveTrackColor = palette.track,
                inactiveTickColor = palette.neutral
            ),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = Dimens.sliderTouchHeight)
                .semantics { contentDescription = sliderDescription },
            onValueChangeFinished = onCommit
        )
        StepperButton(
            symbol = PLUS_SIGN,
            label = increaseLabel,
            enabled = value < max,
            onClick = {
                onValueChange((value + step).coerceIn(min, max))
                onCommit()
            }
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16, vertical = Dimens.space4)
    ) {
        Text(
            text = minLabel,
            style = MaterialTheme.typography.labelSmall,
            color = palette.neutral
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = maxLabel,
            style = MaterialTheme.typography.labelSmall,
            color = palette.neutral
        )
    }
}

/**
 * 步进按钮：48dp 触控目标 + 符号。符号用文本而非图标——`material-icons-core` 没有 `Remove`，
 * 而「− / +」对老人比任何图标都直观。符号本身从语义树清除，只读 [label]。
 */
@Composable
private fun StepperButton(
    symbol: String,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalChargeGuardPalette.current
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(Dimens.touchTarget)
            // 标签放在可点击节点上（不用 clearAndSetSemantics：它会连同 IconButton 内部的点击语义一起清掉）
            .semantics { contentDescription = label }
    ) {
        Text(
            text = symbol,
            style = MaterialTheme.typography.titleLarge,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                palette.neutral.copy(alpha = DISABLED_ALPHA)
            },
            // 符号本身不进语义树，只读上面的标签
            modifier = Modifier.clearAndSetSemantics { }
        )
    }
}

@Composable
private fun TimeRow(label: String, time: LocalTime, enabled: Boolean, onPick: (LocalTime) -> Unit) {
    val context = LocalContext.current
    val palette = LocalChargeGuardPalette.current
    val color: Color =
        if (enabled) MaterialTheme.colorScheme.onSurface else palette.neutral.copy(alpha = DISABLED_ALPHA)
    val openPicker = {
        TimePickerDialog(
            context,
            { _, hour, minute -> onPick(LocalTime.of(hour, minute)) },
            time.hour,
            time.minute,
            true
        ).show()
    }
    val base = Modifier
        .fillMaxWidth()
        .heightIn(min = Dimens.touchTarget)
    Row(
        modifier = if (enabled) base.clickable(onClick = openPicker) else base,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = color,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Dimens.space16)
        )
        Text(
            text = formatClock(time),
            style = MaterialTheme.typography.bodyLarge,
            color = color,
            modifier = Modifier.padding(end = Dimens.space16)
        )
    }
}

/** 24 小时制 `HH:mm`（06 §3 S2） */
private fun formatClock(time: LocalTime): String = String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)

/** 闹钟流音量为 0 时提示一次（05 §6） */
private fun warnIfAlarmMuted(context: Context, alreadyWarned: Boolean) {
    if (alreadyWarned) return
    val manager = context.getSystemService(AudioManager::class.java) ?: return
    if (manager.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
        Toast.makeText(context, R.string.settings_preview_muted, Toast.LENGTH_SHORT).show()
    }
}

/** 字号放大到该比例时设置行改上下布局（06 §6：200% 不截断）；阈值与 theme 共用 */
private const val DISABLED_ALPHA = 0.38f

/** 音量滑块步长（P6 裁决：10–100 步长 10） */
private const val VOLUME_STEP = 10

/** 试听档位循环顺序（05 §6） */
private val PREVIEW_ORDER = listOf(Tier.T30, Tier.T10, Tier.T5)

/** 步进按钮符号（U+2212 减号 / 加号）；非汉字字面量，不受文案纪律约束 */
private const val MINUS_SIGN = "−"
private const val PLUS_SIGN = "+"
private const val TIER_T30_MINUTES = 30
private const val TIER_T10_LEVEL = 10
private const val TIER_T10_MINUTES = 15
private const val TIER_T5_LEVEL = 5
private const val TIER_T5_MINUTES = 5
