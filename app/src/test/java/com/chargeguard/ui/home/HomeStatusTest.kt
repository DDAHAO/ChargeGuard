package com.chargeguard.ui.home

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Tier
import com.chargeguard.service.NotifBody
import com.chargeguard.service.NotificationMapper
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AC-U06（P6 口径：首页与通知状态一致）：首页状态句与常驻通知共用同一份判定结果。
 *
 * 两边各有一份映射（UI 不依赖 service 层），因此这里逐相位比对，防止日后只改一边。
 */
class HomeStatusTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: Instant = Instant.parse("2026-12-09T10:00:00Z")

    @Test
    fun `home status kind always matches notification body`() {
        states.forEach { state ->
            val home = HomeStatusMapper.of(state, zone)
            val notif = NotificationMapper.map(state, zone)
            assertEquals(
                "phase=${state.phase} level=${state.level}",
                expected(home.kind),
                notif.body
            )
            assertEquals(
                "clock 文案必须一致（phase=${state.phase}）",
                notif.clockText,
                home.clock
            )
        }
    }

    private fun expected(kind: HomeStatusKind): NotifBody = when (kind) {
        HomeStatusKind.MONITORING -> NotifBody.MONITORING
        HomeStatusKind.NEXT_REMINDER -> NotifBody.COOLDOWN
        HomeStatusKind.ALERTING -> NotifBody.ALERTING
        HomeStatusKind.DEFERRED -> NotifBody.DEFERRED
        HomeStatusKind.SOON -> NotifBody.SOON
        HomeStatusKind.CHARGING -> NotifBody.CHARGING
        HomeStatusKind.DISABLED -> NotifBody.DISABLED
        HomeStatusKind.FAULT -> NotifBody.FAULT
        HomeStatusKind.READING -> NotifBody.READING
    }

    private val nextAt: Instant = now.plusSeconds(30 * 60L)

    private val states: List<GuardState> = listOf(
        GuardState(phase = Phase.MONITORING, level = 68),
        GuardState(
            phase = Phase.COOLDOWN,
            level = 25,
            tier = Tier.T30,
            nextDue = PendingAlarm(nextAt, AlarmKind.REMIND)
        ),
        GuardState(phase = Phase.ALERTING, level = 4, tier = Tier.T5),
        // 静默中：闹钟仍指向静默结束
        GuardState(
            phase = Phase.DEFERRED,
            level = 15,
            tier = Tier.T30,
            quietUntil = nextAt,
            nextDue = PendingAlarm(nextAt, AlarmKind.QUIET_END)
        ),
        // 静默结束后的 60 秒稳定延时
        GuardState(
            phase = Phase.DEFERRED,
            level = 15,
            tier = Tier.T30,
            quietUntil = nextAt,
            nextDue = PendingAlarm(nextAt.plusSeconds(60), AlarmKind.REMIND)
        ),
        GuardState(phase = Phase.CHARGING, level = 12, plugged = true),
        GuardState(phase = Phase.DISABLED, level = 40),
        GuardState(phase = Phase.FAULT, level = 40),
        // 电量未知
        GuardState(phase = Phase.MONITORING, level = -1)
    )
}