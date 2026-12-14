package com.chargeguard.domain.model

/** 7 个状态（03 文档 §1） */
enum class Phase {
    DISABLED,
    MONITORING,
    DEFERRED,
    ALERTING,
    COOLDOWN,
    CHARGING,
    FAULT
}