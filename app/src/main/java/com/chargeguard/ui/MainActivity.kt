package com.chargeguard.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.chargeguard.R
import com.chargeguard.app.ChargeGuardApp
import com.chargeguard.platform.AlarmDndStatus
import com.chargeguard.platform.PermItem
import com.chargeguard.platform.PermState
import com.chargeguard.platform.PermissionSnapshot
import com.chargeguard.platform.readAlarmDndStatus
import com.chargeguard.ui.diagnostics.DiagnosticsScreen
import com.chargeguard.ui.home.HomeScreen
import com.chargeguard.ui.permission.PermissionScreen
import com.chargeguard.ui.settings.SettingsScreen
import com.chargeguard.ui.theme.ChargeGuardTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 单 Activity 承载四页（首页 / 设置 / 权限 / 诊断）。
 *
 * P2：Android 13+ 请求一次 POST_NOTIFICATIONS（拒绝不阻断服务）。
 * P4：`onResume` 复查精确闹钟能力，恢复运行中的降级状态或从前台重启服务。
 * P5：设置写入统一走 SettingsRepository；首页 → 设置页。
 * P6：四页成品导航（设置 → 权限 / 长按版本行进诊断），首页读 `runtime.state` 渲染环与状态句。
 * P7：权限快照（三态/N/红点）在 `onResume` 与跳转后刷新。
 * P8：诊断页接真实数据（复制走 ClipboardManager、清除二次确认）；被强行停止后前台兜底拉起服务（AC-R11）。
 *
 * 冷启动（P6 契约第 8 条）：首帧不做重活——主题静态、不读 DataStore（`startSettings` 在后台协程里读）、
 * 电量由服务/状态流提供，UI 自己不读电池。
 */
class MainActivity : ComponentActivity() {

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* 拒绝不阻断服务 */ }

    /**
     * 权限快照（P7 契约第 2、4 条）：首页红点、设置页 N 计数、权限页三态共用一份。
     * 初值为「全部 MANUAL」的安全快照，onCreate / onResume 立即换成真实检测结果。
     */
    private var permissionSnapshot by mutableStateOf(PermissionSnapshot.of(emptyMap()))
    private var alarmDndStatus by mutableStateOf(AlarmDndStatus.ALLOWED)

    /** 连续失败 2 次、已转路径文案的项（跳转执行器进程内记账） */
    private var manualItems by mutableStateOf<Set<PermItem>>(emptySet())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 系统栏内边距由各页按 WindowInsets 自行处理（P6 修订：标题区不再贴顶/被状态栏压住）。
        // 显式开启 edge-to-edge，使 API 26–34 与 Android 15（targetSdk 35 强制边到边）行为一致。
        enableEdgeToEdge()
        requestNotificationPermissionOnce()
        val graph = (application as ChargeGuardApp).graph
        // Activity 路径（无前台服务时限）异步取设置首值；服务路径由 ColdStart 保证 startForeground 先行
        graph.startSettings()
        setContent {
            ChargeGuardTheme {
                val state by graph.runtime.state.collectAsState()
                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                val scope = rememberCoroutineScope()
                val context = LocalContext.current

                when (screen) {
                    Screen.HOME -> HomeScreen(
                        state = state,
                        notificationsEnabled = permissionSnapshot.stateOf(PermItem.NOTIFICATION) == PermState.READY,
                        exactAlarmMissing = permissionSnapshot.stateOf(PermItem.EXACT_ALARM) == PermState.MISSING,
                        onSettingsClick = {
                            alarmDndStatus = readAlarmDndStatus(this)
                            screen = Screen.SETTINGS
                        }
                    )
                    Screen.SETTINGS -> {
                        BackHandler { screen = Screen.HOME }
                        // 05 §6：离开设置页立即停播（试听只在页面内响）
                        DisposableEffect(graph.audioAnnouncer) {
                            onDispose { graph.audioAnnouncer.stop() }
                        }
                        SettingsScreen(
                            settings = state.settings,
                            previewTier = state.tier,
                            onUpdate = { transform ->
                                scope.launch { graph.settingsRepository.update(transform) }
                            },
                            onPreview = { volume, tier ->
                                alarmDndStatus = readAlarmDndStatus(this)
                                graph.audioAnnouncer.playOnce(tier, volume)
                            },
                            alarmDndStatus = alarmDndStatus,
                            onOpenPermissions = { screen = Screen.PERMISSIONS },
                            onOpenDiagnostics = { screen = Screen.DIAGNOSTICS },
                            onBack = { screen = Screen.HOME },
                            // 「需设置 N 项」只统计 MISSING（MANUAL 不计入）
                            permissionsMissing = permissionSnapshot.missingCount
                        )
                    }
                    Screen.PERMISSIONS -> {
                        BackHandler { screen = Screen.SETTINGS }
                        PermissionScreen(
                            snapshot = permissionSnapshot,
                            manualItems = manualItems,
                            onJump = { item ->
                                graph.permissionNavigator.jump(item)
                                manualItems = graph.permissionNavigator.exhaustedItems()
                                // 从系统页返回前先刷新一次；onResume 再兜底（AC-A04）
                                permissionSnapshot = graph.permissionDetector.snapshot()
                            },
                            onBack = { screen = Screen.SETTINGS }
                        )
                    }
                    Screen.DIAGNOSTICS -> {
                        BackHandler { screen = Screen.SETTINGS }
                        // 运行时长每秒走一格；刷新只在本页可见时发生，离开即取消
                        var refresh by remember { mutableIntStateOf(0) }
                        LaunchedEffect(Unit) {
                            while (true) {
                                delay(1_000L)
                                refresh++
                            }
                        }
                        val data = remember(refresh) { graph.diagnosticsSnapshot() }
                        DiagnosticsScreen(
                            data = data,
                            onCopy = {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText(
                                        context.getString(R.string.app_name),
                                        graph.exportLogText()
                                    )
                                )
                                Toast.makeText(context, R.string.diag_copied, Toast.LENGTH_SHORT).show()
                            },
                            onClear = {
                                // 已弹二次确认（DiagnosticsScreen 内），这里只执行不可逆动作
                                graph.eventLog.clear()
                                refresh++
                            },
                            onBack = { screen = Screen.SETTINGS },
                            zone = graph.clock.zone()
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val graph = (application as ChargeGuardApp).graph
        val snapshot = graph.permissionDetector.snapshot()
        permissionSnapshot = snapshot
        manualItems = graph.permissionNavigator.exhaustedItems()
        alarmDndStatus = readAlarmDndStatus(this)
        if (!graph.runtime.isActive) {
            // 从系统设置返回或重新打开应用后恢复守护，服务启动时按当前权限调度。
            graph.serviceLauncher.start(fromBoot = false)
            return
        }
        when (snapshot.stateOf(PermItem.EXACT_ALARM)) {
            PermState.READY -> graph.runtime.onExactAlarmPermissionChanged(canExact = true)
            PermState.MISSING -> graph.runtime.onExactAlarmPermissionChanged(canExact = false)
            PermState.MANUAL -> graph.runtime.reconcileAlarms(emitTick = false)
        }
    }

    private fun requestNotificationPermissionOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (granted) return
        // 只发起一次请求：系统在两次拒绝后不再弹窗，P7 迁到权限页
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private enum class Screen { HOME, SETTINGS, PERMISSIONS, DIAGNOSTICS }
}
