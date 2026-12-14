package com.chargeguard.domain.model

/** 事件类型标签：reduce 按标签做穷尽分派，避免对密封类 when 产生不可覆盖的合成分支 */
enum class EventType {
    BOOT,
    SERVICE_START,
    SERVICE_DESTROY,
    USER_ENABLE,
    USER_DISABLE,
    BATTERY_CHANGED,
    POWER_CONNECTED,
    POWER_DISCONNECTED,
    ALARM_DUE,
    ALERT_FINISHED,
    TICK,
    SETTINGS_CHANGED,
    QUIET_ENTER,
    QUIET_EXIT,
    LEVEL_UNAVAILABLE,
    AUDIO_FAILED
}

/** 输入事件（03 文档 §2） */
sealed interface GuardEvent {
    val type: EventType

    data object Boot : GuardEvent {
        override val type: EventType get() = EventType.BOOT
    }

    data object ServiceStart : GuardEvent {
        override val type: EventType get() = EventType.SERVICE_START
    }

    data object ServiceDestroy : GuardEvent {
        override val type: EventType get() = EventType.SERVICE_DESTROY
    }

    data object UserEnable : GuardEvent {
        override val type: EventType get() = EventType.USER_ENABLE
    }

    data object UserDisable : GuardEvent {
        override val type: EventType get() = EventType.USER_DISABLE
    }

    data class BatteryChanged(val level: Int, val plugged: Boolean) : GuardEvent {
        override val type: EventType get() = EventType.BATTERY_CHANGED
    }

    data object PowerConnected : GuardEvent {
        override val type: EventType get() = EventType.POWER_CONNECTED
    }

    data object PowerDisconnected : GuardEvent {
        override val type: EventType get() = EventType.POWER_DISCONNECTED
    }

    data class AlarmDue(val kind: AlarmKind) : GuardEvent {
        override val type: EventType get() = EventType.ALARM_DUE
    }

    data class AlertFinished(val tier: Tier) : GuardEvent {
        override val type: EventType get() = EventType.ALERT_FINISHED
    }

    data object Tick : GuardEvent {
        override val type: EventType get() = EventType.TICK
    }

    data class SettingsChanged(val settings: Settings) : GuardEvent {
        override val type: EventType get() = EventType.SETTINGS_CHANGED
    }

    data object QuietEnter : GuardEvent {
        override val type: EventType get() = EventType.QUIET_ENTER
    }

    data object QuietExit : GuardEvent {
        override val type: EventType get() = EventType.QUIET_EXIT
    }

    data object LevelUnavailable : GuardEvent {
        override val type: EventType get() = EventType.LEVEL_UNAVAILABLE
    }

    data class AudioFailed(val reason: String?) : GuardEvent {
        override val type: EventType get() = EventType.AUDIO_FAILED
    }
}