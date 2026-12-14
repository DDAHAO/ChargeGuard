package com.chargeguard.app

import android.app.Application

/**
 * Application 入口：建依赖图并创建常驻通知渠道（04 文档 §4）。
 */
class ChargeGuardApp : Application() {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph.create(this)
        graph.notifications.ensureChannel()
    }
}