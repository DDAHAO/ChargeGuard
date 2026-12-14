package com.chargeguard.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.chargeguard.app.ChargeGuardApp

/**
 * 开机 / 应用升级后启动守护（12 文档 P2、04 文档 §4）。
 * `exported=true`（系统广播必须），`directBootAware=false`（未解锁不处理）；
 * 只调 `startForegroundService`，不在此读电量。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? ChargeGuardApp ?: return
        app.graph.bootStartHandler.onBootBroadcast(intent.action)
    }
}