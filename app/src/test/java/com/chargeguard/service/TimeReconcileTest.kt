package com.chargeguard.service

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.GuardState
import com.chargeguard.domain.model.PendingAlarm
import com.chargeguard.domain.model.Phase
import com.chargeguard.domain.model.Settings
import com.chargeguard.domain.model.Tier
import com.chargeguard.domain.policy.QuietHoursPolicy
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * P8 契约第 6 条（纯逻辑）：时间回拨与时区变更。
 * 不改 Engine；只验 [TimeReconcile] 的字段重算口径。
 */
class TimeReconcileTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun `rollback resets lastAlertAt and nextDue without touching phase`() {
        val now = Instant.parse("2026-12-09T10:00:00Z")
        val state = GuardState(
            phase = Phase.COOLDOWN,
            level = 3,
            tier = Tier.T5,
            lastAlertAt = now.plusSeconds(3600),
            nextDue = PendingAlarm(now.plusSeconds(3900), AlarmKind.REMIND)
        )

        val fixed = TimeReconcile.onRollback(state, now, zone)

        assertNotNull("now < lastAlertAt 必须判定为回拨", fixed)
        assertEquals(now, fixed!!.lastAlertAt)
        assertEquals("nextDue 重置为 now + interval", now.plusSeconds(300), fixed.nextDueAt)
        assertEquals(Phase.COOLDOWN, fixed.phase)
    }

    @Test
    fun `no rollback returns null`() {
        val now = Instant.parse("2026-12-09T10:00:00Z")
        val state = GuardState(
            phase = Phase.COOLDOWN,
            level = 3,
            tier = Tier.T5,
            lastAlertAt = now.minusSeconds(60),
            nextDue = PendingAlarm(now.plusSeconds(240), AlarmKind.REMIND)
        )
        assertNull(TimeReconcile.onRollback(state, now, zone))
        assertNull("无 lastAlertAt 不判定回拨", TimeReconcile.onRollback(GuardState(), now, zone))
    }

    @Test
    fun `rollback in quiet recomputes quiet end under new now`() {
        // 23:00 +08:00 静默中，回拨后仍应指向新的 08:00（次日）
        val now = Instant.parse("2026-12-09T15:00:00Z")
        val oldEnd = Instant.parse("2026-12-10T00:00:00Z")
        val state = GuardState(
            phase = Phase.DEFERRED,
            level = 3,
            tier = Tier.T5,
            lastAlertAt = now.plusSeconds(7200),
            nextDue = PendingAlarm(oldEnd, AlarmKind.QUIET_END),
            quietUntil = oldEnd
        )

        val fixed = TimeReconcile.onRollback(state, now, zone)!!

        assertEquals("仍指向次日 08:00", oldEnd, fixed.nextDueAt)
        assertEquals(fixed.nextDueAt, fixed.quietUntil)
    }

    @Test
    fun `zone change recomputes quiet end for deferred`() {
        // 23:00 +08:00 进入静默，quietEnd 为次日 08:00 +08:00
        val now = Instant.parse("2026-12-09T15:00:00Z")
        val quietEnd = Instant.parse("2026-12-10T00:00:00Z")
        val state = GuardState(
            phase = Phase.DEFERRED,
            level = 3,
            tier = Tier.T5,
            nextDue = PendingAlarm(quietEnd, AlarmKind.QUIET_END),
            quietUntil = quietEnd
        )

        // 切到 UTC 后，「08:00」对应的绝对时刻变为 08:00Z（次日）
        val fixed = TimeReconcile.onZoneChanged(state, now, ZoneId.of("UTC"))

        assertEquals("UTC 下静默结束应为 08:00Z 次日", Instant.parse("2026-12-10T08:00:00Z"), fixed.nextDueAt)
        assertEquals(fixed.nextDueAt, fixed.quietUntil)
    }

    @Test
    fun `zone change recomputes boundary alarm in cooldown`() {
        val now = Instant.parse("2026-12-09T10:00:00Z") // 18:00 +08:00
        // 到期时刻取次日 07:00 +08:00（23:00Z），保证两种时区下静默开始都早于到期
        val due = Instant.parse("2026-12-09T23:00:00Z")
        val boundaryInShanghai = Instant.parse("2026-12-09T14:00:00Z") // 22:00 +08:00
        val state = GuardState(
            phase = Phase.COOLDOWN,
            level = 15,
            tier = Tier.T30,
            nextDue = PendingAlarm(due, AlarmKind.REMIND),
            boundaryAlarm = PendingAlarm(boundaryInShanghai, AlarmKind.QUIET_START),
            settings = Settings(quietEnabled = true)
        )

        val fixed = TimeReconcile.onZoneChanged(state, now, ZoneId.of("UTC"))

        assertEquals("UTC 下静默开始应为 22:00Z", Instant.parse("2026-12-09T22:00:00Z"), fixed.boundaryAlarm?.at)
        assertEquals(due, fixed.nextDueAt)
    }

    @Test
    fun `zone change without due time keeps state unchanged`() {
        val now = Instant.parse("2026-12-09T10:00:00Z")
        val state = GuardState(phase = Phase.MONITORING, level = 60)
        assertEquals(state, TimeReconcile.onZoneChanged(state, now, ZoneId.of("UTC")))
    }

    // ---------------------------------------------------------------- P8.1 补丁 2：SOON 窗口

    @Test
    fun `zone change keeps valid soon window outside quiet`() {
        // SOON 到期 19:59:30 +08:00 + 60s（非静默）；切到 UTC 后同样不在静默区间
        val now = Instant.parse("2026-12-09T10:00:00Z") // 18:00 +08:00
        val quietExit = Instant.parse("2026-12-09T11:59:30Z") // 19:59:30 +08:00
        val due = quietExit.plusSeconds(60)
        val state = GuardState(
            phase = Phase.DEFERRED,
            level = 3,
            tier = Tier.T5,
            nextDue = PendingAlarm(due, AlarmKind.QUIET_END),
            quietUntil = quietExit
        )

        val fixed = TimeReconcile.onZoneChanged(state, now, ZoneId.of("UTC"))

        assertEquals("未越界时保留原 SOON 到期时刻", due, fixed.nextDueAt)
        assertEquals(quietExit, fixed.quietUntil)
        assertFalse(
            "保留的到期不得落在静默区间",
            QuietHoursPolicy.inQuiet(fixed.nextDueAt!!, fixed.settings, ZoneId.of("UTC"))
        )
    }

    @Test
    fun `zone change moves soon window out of quiet back to new quiet end`() {
        // 原静默结束 = 08:00 +08:00 = 00:00Z，SOON = 00:01Z；
        // 切到 UTC 后 00:00:30Z 落在 22:00–08:00 的静默区间内，窗口整体被挪进静默
        val now = Instant.parse("2026-12-10T00:00:30Z")
        val quietExit = Instant.parse("2026-12-10T00:00:00Z")
        val due = quietExit.plusSeconds(60)
        val state = GuardState(
            phase = Phase.DEFERRED,
            level = 3,
            tier = Tier.T5,
            nextDue = PendingAlarm(due, AlarmKind.QUIET_END),
            quietUntil = quietExit
        )

        val fixed = TimeReconcile.onZoneChanged(state, now, ZoneId.of("UTC"))

        assertEquals("越界必须改排到新 quietEndAt（08:00Z）", Instant.parse("2026-12-10T08:00:00Z"), fixed.nextDueAt)
        assertEquals("改排后 nextDue == quietUntil", fixed.nextDueAt, fixed.quietUntil)
        assertFalse(
            "改排后的到期不得落在静默区间",
            QuietHoursPolicy.inQuiet(fixed.nextDueAt!!, fixed.settings, ZoneId.of("UTC"))
        )
    }
}