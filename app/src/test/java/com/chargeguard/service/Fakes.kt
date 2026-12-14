package com.chargeguard.service

import com.chargeguard.domain.model.AlarmKind
import com.chargeguard.domain.model.Tier
import com.chargeguard.platform.BatterySnapshot
import com.chargeguard.platform.BatterySource
import com.chargeguard.platform.PowerEvent
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** L2 用的假平台实现（09 文档 L2：JUnit + 手工 FakeClock/FakeBattery，无 Robolectric） */

class FakeClock(var instant: Instant, var zone: ZoneId = ZONE) : RuntimeClock {

    var elapsed: Long = 0L

    override fun now(): Instant = instant

    override fun elapsedMillis(): Long = elapsed

    override fun zone(): ZoneId = zone

    fun advance(millis: Long) {
        instant = instant.plus(Duration.ofMillis(millis))
        elapsed += millis
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    }
}

class FakeScheduler(private val clock: FakeClock) : RuntimeScheduler {

    private class Task(val due: Long, val action: () -> Unit) {
        var cancelled = false
    }

    private val tasks = mutableListOf<Task>()

    override fun schedule(delayMillis: Long, action: () -> Unit): Cancellable {
        val task = Task(clock.elapsed + delayMillis, action)
        tasks += task
        return object : Cancellable {
            override fun cancel() {
                task.cancelled = true
            }
        }
    }

    /** 推进时间并按到期顺序执行到期任务（新排的任务若也到期会继续执行） */
    fun advance(millis: Long) {
        val target = clock.elapsed + millis
        while (true) {
            val next = tasks.filter { !it.cancelled && it.due <= target }.minByOrNull { it.due } ?: break
            tasks.remove(next)
            if (next.due > clock.elapsed) clock.advance(next.due - clock.elapsed)
            next.action()
        }
        if (clock.elapsed < target) clock.advance(target - clock.elapsed)
    }

    fun pending(): Int = tasks.count { !it.cancelled }
}

class FakeBattery(var snapshot: BatterySnapshot = BatterySnapshot(50, false)) : BatterySource {

    var readCount: Int = 0
        private set

    override fun read(): BatterySnapshot {
        readCount++
        return snapshot
    }

    override fun events(): Flow<PowerEvent> = emptyFlow()
}

class FakeAudio : AudioPort {

    val plays = mutableListOf<Tier>()
    val volumes = mutableListOf<Int>()
    var stops: Int = 0
    var probeCount: Int = 0
        private set
    var probeOk: Boolean = true

    override fun play(tier: Tier, volume: Int, onFinished: () -> Unit) {
        plays += tier
        volumes += volume
        onFinished()
    }

    override fun stop() {
        stops++
    }

    /** P8 自愈探测：只计数，不发声（`probeCount` 与 `plays` 必须分离） */
    override fun probeDecode(tier: Tier): Boolean {
        probeCount++
        return probeOk
    }
}

class FakeNotifier : NotificationPort {

    val views = mutableListOf<NotificationView>()

    val last: NotificationView get() = views.last()

    override fun show(view: NotificationView) {
        views += view
    }
}

/**
 * P4：[AlarmPort] 的 Fake（12 文档 P4 验收：L2 断言 requestCode 归属）。
 *
 * - 记录每次 schedule 的 kind / requestCode / tier / at，供「闹钟台账」类断言；
 * - 到期动作挂到 [FakeScheduler]，L2 仍用 advance() 推进时间；
 * - cancel 精确到 kind（真机上 REMIND/QUIET_END 共用 1001，但状态机保证二者互斥）。
 */
class FakeAlarmScheduler(private val clock: FakeClock, private val scheduler: FakeScheduler) : AlarmPort {

    data class Entry(val at: Instant, val kind: AlarmKind, val tier: Tier?, val requestCode: Int)

    val entries = mutableListOf<Entry>()
    val cancelled = mutableListOf<AlarmKind>()

    var onDue: ((AlarmKind) -> Unit)? = null

    private val handles = mutableMapOf<AlarmKind, Cancellable>()

    override fun schedule(at: Instant, kind: AlarmKind, tier: Tier?) {
        cancel(kind)
        entries += Entry(at, kind, tier, kind.requestCode)
        val delay = maxOf(0L, Duration.between(clock.now(), at).toMillis())
        handles[kind] = scheduler.schedule(delay) {
            handles.remove(kind)
            onDue?.invoke(kind)
        }
    }

    override fun cancel(kind: AlarmKind) {
        cancelled += kind
        handles.remove(kind)?.cancel()
    }

    override fun cancelAll() {
        AlarmKind.values().forEach { kind -> cancel(kind) }
    }

    fun lastOf(kind: AlarmKind): Entry? = entries.lastOrNull { it.kind == kind }

    fun pendingKinds(): Set<AlarmKind> = handles.keys.toSet()
}