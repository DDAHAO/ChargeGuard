package com.chargeguard.ui.diagnostics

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.chargeguard.R
import com.chargeguard.data.DiagnosticsFormat
import com.chargeguard.data.DiagnosticsSnapshot
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.ui.components.GroupedCard
import com.chargeguard.ui.theme.Dimens
import com.chargeguard.ui.theme.LocalChargeGuardPalette
import java.time.ZoneId

/**
 * 诊断页（06 §3 S4；P8 契约第 3 条，替换 P6 骨架）。
 *
 * 只读四项：服务运行时长（elapsedRealtime 差）、最近 20 条事件（时间/事件码/电量）、
 * 降级原因（枚举转可读）、闹钟档位与下次时间（nextDue / boundaryAlarm）；底部为系统信息。
 * 空态一律 `—`，不显示假数据；无网络、无文件写入（复制走 ClipboardManager、清除走内存缓冲）。
 */
@Composable
fun DiagnosticsScreen(
    data: DiagnosticsSnapshot,
    onCopy: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault()
) {
    val palette = LocalChargeGuardPalette.current
    val placeholder = stringResource(id = R.string.diag_placeholder)
    var confirmClear by remember { mutableStateOf(false) }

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
                    text = stringResource(id = R.string.diag_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // ------------------------------------------------ 四项只读
            GroupedCard {
                DiagRow(
                    label = stringResource(id = R.string.diag_uptime),
                    value = uptimeText(data.uptimeMillis)
                )
                RowDivider()
                DiagRow(
                    label = stringResource(id = R.string.diag_degrade),
                    value = degradeText(data.degradeReasons)
                )
                RowDivider()
                DiagRow(
                    label = stringResource(id = R.string.diag_alarm),
                    value = alarmText(data, zone)
                )
            }

            // ------------------------------------------------ 最近 20 条事件
            GroupedCard {
                Text(
                    text = stringResource(id = R.string.diag_recent),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space16, vertical = Dimens.space12)
                )
                RowDivider()
                if (data.events.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.neutral,
                        modifier = Modifier.padding(horizontal = Dimens.space16, vertical = Dimens.space12)
                    )
                } else {
                    Column(
                        modifier = Modifier.padding(horizontal = Dimens.space16, vertical = Dimens.space12),
                        verticalArrangement = Arrangement.spacedBy(Dimens.space4)
                    ) {
                        data.events.forEach { line ->
                            Text(
                                text = readableEvent(line),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Start
                            )
                        }
                    }
                }
            }

            Text(
                text = data.systemInfo,
                style = MaterialTheme.typography.labelSmall,
                color = palette.neutral,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.heightIn(min = Dimens.space8))

            OutlinedButton(
                onClick = onCopy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimens.touchTarget)
            ) {
                Text(
                    text = stringResource(id = R.string.diag_copy),
                    style = MaterialTheme.typography.labelLarge
                )
            }
            // 不可逆操作降权：文字按钮 + 警示色，视觉权重必须低于「复制日志」（06 §3 S4）
            TextButton(
                onClick = { confirmClear = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimens.touchTarget)
            ) {
                Text(
                    text = stringResource(id = R.string.diag_clear),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    if (confirmClear) {
        // 不可逆操作：二次确认后才清空（P8 契约第 3 条）
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(text = stringResource(id = R.string.diag_clear_title)) },
            text = { Text(text = stringResource(id = R.string.diag_clear_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClear()
                    }
                ) {
                    Text(text = stringResource(id = R.string.diag_clear_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(text = stringResource(id = R.string.confirm_cancel))
                }
            }
        )
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.touchTarget)
            .padding(horizontal = Dimens.space16),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(thickness = Dimens.hairline, color = LocalChargeGuardPalette.current.hairline)
}

/** 服务未运行 → 如实提示「需手动打开」，不显示 0 秒假运行时长（AC-R11） */
@Composable
private fun uptimeText(millis: Long?): String {
    if (millis == null) return stringResource(id = R.string.diag_service_stopped)
    val uptime = DiagnosticsFormat.uptime(millis)
    return when {
        uptime.hours > 0 -> stringResource(id = R.string.diag_uptime_hm, uptime.hours, uptime.minutes)
        uptime.minutes > 0 -> stringResource(id = R.string.diag_uptime_ms, uptime.minutes, uptime.seconds)
        else -> stringResource(id = R.string.diag_uptime_s, uptime.seconds)
    }
}

@Composable
private fun degradeText(reasons: Set<DegradeReason>): String {
    if (reasons.isEmpty()) return stringResource(id = R.string.diag_placeholder)
    // map 是 inline 函数，@Composable 调用可以出现在其 lambda 里
    val parts = reasons.sortedBy { it.ordinal }.map { reason -> reasonText(reason) }
    return parts.joinToString(separator = ", ")
}

@Composable
private fun reasonText(reason: DegradeReason): String = when (reason) {
    DegradeReason.EXACT_ALARM_UNAVAILABLE -> stringResource(id = R.string.diag_degrade_exact_alarm)
    DegradeReason.LEVEL_UNREADABLE -> stringResource(id = R.string.diag_degrade_level)
    DegradeReason.AUDIO_FAILED -> stringResource(id = R.string.diag_degrade_audio)
    DegradeReason.NOTIFICATIONS_DISABLED -> stringResource(id = R.string.diag_degrade_notification)
    DegradeReason.OEM_UNRESTRICTED_MISSING -> stringResource(id = R.string.diag_degrade_oem)
}

/** 闹钟档位与下次时间；无闹钟时整行 `—`（nextDue / boundaryAlarm 都为空） */
@Composable
private fun alarmText(data: DiagnosticsSnapshot, zone: ZoneId): String {
    val placeholder = stringResource(id = R.string.diag_placeholder)
    val next = DiagnosticsFormat.clock(data.nextDueAt, zone)
    val boundary = DiagnosticsFormat.clock(data.boundaryAt, zone)
    if (next == null && boundary == null) return placeholder
    val tier = data.alarmTier?.name ?: placeholder
    return if (boundary != null) {
        stringResource(id = R.string.diag_alarm_with_boundary, tier, next ?: placeholder, boundary)
    } else {
        stringResource(id = R.string.diag_alarm_tier, tier, next ?: placeholder)
    }
}

/**
 * 事件行可读化（06 §3 S4）：`时间 · 中文分类 · 事件码 · detail`。
 *
 * 原始行是 `LogExport.line` 的纯 ASCII 结构 `HH:mm:ss  CODE  level  detail`（双空格分隔）。
 * 只做归类与 `lv=N` 渲染，**不翻译事件码**（码是对日志文件与导出文本的唯一索引）；
 * 解析失败（段数不足）时整行原样展示，不猜。复制内容仍走 `LogExport`，不受此影响。
 */
@Composable
private fun readableEvent(line: String): String {
    val parts = line.split(FIELD_SEPARATOR)
    if (parts.size < MIN_FIELD_COUNT) return line
    val time = parts[0]
    val code = parts[1]
    val rawDetail = parts.drop(DETAIL_INDEX).joinToString(FIELD_SEPARATOR)
    val level = LEVEL_REGEX.find(rawDetail)
    val detail = if (level == null) {
        rawDetail
    } else {
        val text = stringResource(id = R.string.diag_event_level, level.groupValues[1].toInt())
        rawDetail.replaceRange(level.range, text)
    }
    return listOfNotNull(time, categoryOf(code), code, detail.ifBlank { null })
        .joinToString(separator = LINE_SEPARATOR)
}

/** 事件码按前缀归类（06 §3 S4）：失败类优先，其余按域归类，未知前缀兜底「其他」 */
@Composable
private fun categoryOf(code: String): String = when {
    code.startsWith("FAULT_") || code.contains("FAILED") || code.contains("DENIED") ->
        stringResource(id = R.string.diag_cat_fault)
    code.startsWith("AUDIO_VOLUME") || code.startsWith("VOL_") ->
        stringResource(id = R.string.diag_cat_volume)
    code.startsWith("ALERT_") || code.startsWith("AUDIO_") ->
        stringResource(id = R.string.diag_cat_alert)
    code.startsWith("ALARM_") -> stringResource(id = R.string.diag_cat_alarm)
    code.startsWith("QUIET_") -> stringResource(id = R.string.diag_cat_quiet)
    code.startsWith("BATTERY") || code.startsWith("POWER_") ||
        code.startsWith("UNPLUG_") || code.startsWith("LEVEL_") ->
        stringResource(id = R.string.diag_cat_battery)
    code.startsWith("SETTINGS_") || code.startsWith("USER_") ->
        stringResource(id = R.string.diag_cat_settings)
    code.startsWith("PERM_") -> stringResource(id = R.string.diag_cat_perm)
    code.startsWith("BOOT") || code.startsWith("SERVICE_") ||
        code.startsWith("FGS_") || code == "TASK_REMOVED" ->
        stringResource(id = R.string.diag_cat_service)
    code == "TICK" -> stringResource(id = R.string.diag_cat_tick)
    code.startsWith("TIME_") -> stringResource(id = R.string.diag_cat_time)
    else -> stringResource(id = R.string.diag_cat_other)
}

/** `LogExport.line` 的字段分隔符（双空格） */
private const val FIELD_SEPARATOR = "  "
private const val MIN_FIELD_COUNT = 3
private const val DETAIL_INDEX = 3
private const val LINE_SEPARATOR = " · "
private val LEVEL_REGEX = Regex("""lv=(\d+)""")