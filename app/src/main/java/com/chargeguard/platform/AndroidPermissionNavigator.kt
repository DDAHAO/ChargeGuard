package com.chargeguard.platform

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * 逐项跳转执行（P7 契约第 3 条；07 §3）：
 * - 按 [JumpPlanner] 的候选链选目标，能解析就试下一个；
 * - `startActivity` 全部 try/catch `ActivityNotFoundException` 与 `SecurityException`，失败不崩；
 * - 同一项连续失败 [JumpPlanner.MAX_CONSECUTIVE_FAILURES] 次后不再自动尝试（[exhaustedItems]），
 *   UI 转为路径文案。
 *
 * 厂商组件名只是候选，HyperOS 各版本会变；这里不假设成功，也不写「已自动设置」。
 */
class AndroidPermissionNavigator(
    private val context: Context,
    private val log: (String, String?) -> Unit
) {

    /**
     * 失败记账全部交给纯逻辑 [JumpSession]（进程内；重启后重置，避免把一次 ROM 拒绝永久钉死）。
     */
    private val session = JumpSession(resolvable = ::resolvable, start = ::start)

    fun exhaustedItems(): Set<PermItem> = session.exhaustedItems()

    fun decision(item: PermItem): JumpDecision = session.decision(item)

    /** 执行一次跳转。返回 true 表示已把用户送到系统页（成败仍以真机为准）。 */
    fun jump(item: PermItem): Boolean {
        val decision = session.decision(item)
        val jumped = session.jump(item)
        when {
            decision is JumpDecision.Manual -> log("PERM_JUMP_MANUAL", item.name)
            jumped -> log("PERM_JUMP_OK", "${item.name}:${(decision as JumpDecision.Jump).target.name}")
            else -> log("PERM_JUMP_FAILED", "${item.name}:${(decision as JumpDecision.Jump).target.name}")
        }
        return jumped
    }

    // 系统设置页对所有应用可见；厂商组件不参与 resolve（上面直接尝试显式启动），因此无需 <queries>
    @SuppressLint("QueryPermissionsNeeded")
    private fun resolvable(target: JumpTarget): Boolean {
        // 厂商组件可能因包可见性（Android 11+）查不到；直接尝试显式启动，失败再退应用详情。
        if (target == JumpTarget.MIUI_AUTOSTART || target == JumpTarget.MIUI_POWER) return true
        val intent = intentFor(target) ?: return false
        return intent.resolveActivity(context.packageManager) != null
    }

    private fun start(target: JumpTarget): Boolean {
        val intent = intentFor(target) ?: return false
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            log("PERM_JUMP_NO_ACTIVITY", "${target.name}:${e.message}")
            false
        } catch (e: SecurityException) {
            log("PERM_JUMP_SECURITY", "${target.name}:${e.message}")
            false
        }
    }

    // P7.1：不声明 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS（权限仍 7 项），电池优化只走白名单列表页
    // `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`，失败退应用详情 → 路径文案（07 §3）。
    @SuppressLint("BatteryLife")
    private fun intentFor(target: JumpTarget): Intent? = when (target) {
        JumpTarget.NOTIFICATION_SETTINGS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

        JumpTarget.EXACT_ALARM_SETTINGS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri())
        } else {
            null
        }

        JumpTarget.BATTERY_OPTIMIZATION_SETTINGS ->
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

        JumpTarget.MIUI_AUTOSTART -> Intent().setComponent(
            ComponentName(MIUI_SECURITY_CENTER, MIUI_AUTOSTART_ACTIVITY)
        )

        JumpTarget.MIUI_POWER -> Intent()
            .setComponent(ComponentName(MIUI_POWER_KEEPER, MIUI_POWER_ACTIVITY))
            .putExtra(EXTRA_PACKAGE_NAME, context.packageName)

        JumpTarget.APP_DETAILS ->
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri())
    }

    private fun packageUri(): Uri = Uri.parse("package:${context.packageName}")

    private companion object {
        const val MIUI_SECURITY_CENTER = "com.miui.securitycenter"
        const val MIUI_AUTOSTART_ACTIVITY = "com.miui.permcenter.autostart.AutoStartManagementActivity"
        const val MIUI_POWER_KEEPER = "com.miui.powerkeeper"
        const val MIUI_POWER_ACTIVITY = "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"

        /** 厂商省电策略页常用 extra（各版本可忽略） */
        const val EXTRA_PACKAGE_NAME = "package_name"
    }
}