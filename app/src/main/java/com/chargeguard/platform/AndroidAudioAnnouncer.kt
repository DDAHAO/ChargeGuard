package com.chargeguard.platform

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.chargeguard.R
import com.chargeguard.domain.model.Tier
import com.chargeguard.service.AudioPort
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 真实播报（12 文档 P3 契约第 2 条）：只做 Android 绑定，判定全在 [AudioPlan]。
 *
 * - `AudioAttributes(USAGE_ALARM, CONTENT_TYPE_SPEECH)`，不设 `FLAG_AUDIBILITY_ENFORCED`（05 §4）；
 * - 单实例：播放中再次 `play` 直接丢弃并记 `ALERT_DROPPED_BUSY`（INV-7）；
 * - 播放窗口中临时设到目标音量（含压低），异步保存恢复记录；
 *   播完 3 秒后按守卫恢复，若有下一次播放则先处理上一轮的恢复；
 * - 焦点 `GAIN_TRANSIENT` + `setWillPauseWhenDucked(false)`，被拒 30 秒重试 1 次；
 * - 失败首次换系统闹钟铃声并记 `AUDIO_FALLBACK`，二次失败投 `onAudioFailed`（E22）；
 * - `stop()` 与自然播完都走同一条收尾路径，`AlertFinished` 只投一次（幂等）。
 */
class AndroidAudioAnnouncer(
    private val context: Context,
    private val log: (code: String, detail: String?) -> Unit,
    private val journal: VolumeRestoreJournal,
    private val handler: Handler = Handler(Looper.getMainLooper())
) : AudioPort {

    /** 媒体二次失败 / 兜底失败时投回 Engine（E22）；由 AppGraph 在 runtime 建好后接线 */
    var onAudioFailed: ((String?) -> Unit)? = null

    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private val powerManager: PowerManager? = context.getSystemService(PowerManager::class.java)

    /**
     * 音量记录写盘闸（P6 契约）：[VolumeRestoreJournal] 是同步接口（内部 `runBlocking(IO)`），
     * 所有调用点必须在后台线程，禁止阻塞播报主线程。单线程保证 save/clear 的先后顺序。
     */
    private val journalIo: ExecutorService =
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "audio-journal") }

    private val attributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener(::onFocusChange, handler)
        .build()

    private var playing = false
    private var generation = 0
    private var finishedCallback: (() -> Unit)? = null
    private var tier: Tier? = null
    private var totalPasses = AudioPlan.REPEAT_COUNT
    private var promptFailures = 0
    private var focusRetries = 0
    private var requestedVolume = AudioPlan.VOLUME_DEFAULT

    /**
     * 播放器增益（05 §5）：系统闹钟流只能落在整数档，滑块 10 档的余量用增益补齐。
     * 每次 `playPass` 都按当前值重设，与系统音量是否被写无关（未写时也要靠它生效）。
     */
    private var requestedGain: Float = 1f
    private var hasFocus = false
    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var pendingPass: Runnable? = null
    private var pendingRetry: Runnable? = null
    private var pendingVolumeRestore: PendingVolumeRestore? = null
    private val restoreVolumeTask = Runnable(::restoreVolumeNow)

    /** INV-7 断言口径：单实例同一时刻只允许一次播报 */
    val isPlaying: Boolean get() = playing

    // 服务节拍与设置更新可来自后台线程。播放、停止与延时恢复在同一队列按顺序执行。
    override fun play(tier: Tier, volume: Int, onFinished: () -> Unit) {
        handler.post { start(tier, volume, AudioPlan.REPEAT_COUNT, onFinished) }
    }

    /** 试听入口：只播一遍、不连播（05 §6），供设置页试听使用 */
    fun playOnce(tier: Tier, volume: Int, onFinished: () -> Unit = {}) {
        handler.post { start(tier, volume, 1, onFinished) }
    }

    /**
     * FAULT 自愈探测（P8 契约第 2 条）：只解码（prepare）不 start，**绝不发声**。
     * 这里不申请焦点、不改音量、不持有 wakelock，任何异常都只记日志并返回 false。
     */
    override fun probeDecode(tier: Tier): Boolean {
        val probe = MediaPlayer()
        return try {
            val afd = context.resources.openRawResourceFd(promptResId(tier))
            afd.use {
                probe.setAudioAttributes(attributes)
                probe.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                probe.prepare()
            }
            true
        } catch (e: Exception) {
            log(CODE_PROBE_FAILED, e.message)
            false
        } finally {
            runCatching { probe.release() }
        }
    }

    override fun stop() {
        handler.post { finish(restoreImmediately = true) }
    }

    // ---------------------------------------------------------------- 入口

    private fun start(tier: Tier, volume: Int, passes: Int, onFinished: () -> Unit) {
        if (playing) {
            log(CODE_DROPPED_BUSY, tier.name)
            return
        }
        restoreVolumeNow()
        this.tier = tier
        totalPasses = passes
        promptFailures = 0
        focusRetries = 0
        playing = true
        generation++
        finishedCallback = onFinished
        acquireWakeLock()
        requestFocus(volume)
    }

    private fun requestFocus(volume: Int) {
        requestedVolume = volume
        val granted = audioManager?.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!granted) {
            if (AudioPlan.mayRetryFocus(focusRetries)) {
                focusRetries++
                val retryGeneration = generation
                val retry = Runnable {
                    pendingRetry = null
                    if (generation == retryGeneration && playing) requestFocus(requestedVolume)
                }
                pendingRetry = retry
                handler.postDelayed(retry, AudioPlan.FOCUS_RETRY_DELAY_MILLIS)
            } else {
                log(CODE_FOCUS_DENIED, "retries=$focusRetries")
                finish(restoreImmediately = true)
            }
            return
        }
        hasFocus = true
        applyVolume(volume)
        playPass(1)
    }

    // ---------------------------------------------------------------- 音量

    private fun applyVolume(volumePercent: Int) {
        val manager = audioManager ?: return
        val maxIndex = manager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        // 增益必须先于「同档不写」的早退算出来：系统音量没被改时，滑块档位仍要靠增益体现
        requestedGain = AudioPlan.playerGain(volumePercent, maxIndex)
        val target = AudioPlan.targetIndex(volumePercent, maxIndex)
        val current = manager.getStreamVolume(AudioManager.STREAM_ALARM)
        if (!AudioPlan.shouldWrite(current, target)) {
            log(CODE_VOLUME_KEPT, "current=$current target=$target gain=$requestedGain")
            return
        }
        // P6 契约：写盘只允许在后台线程。系统音量先改（毫秒级），记录紧随其后落盘；
        // 3 秒恢复窗口远大于写盘延迟，进程在窗口内被杀仍有极大概率命中已落盘记录。
        val pending = PendingVolumeRestore(current, target, System.currentTimeMillis())
        manager.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
        pendingVolumeRestore = pending
        journalIo.execute { journal.save(pending) }
    }

    private fun scheduleRestoreVolume() {
        if (pendingVolumeRestore != null) {
            handler.postDelayed(restoreVolumeTask, AudioPlan.RESTORE_DELAY_MILLIS)
        }
    }

    /** 手动调整过系统音量时保留用户当前值。 */
    private fun restoreVolumeNow() {
        handler.removeCallbacks(restoreVolumeTask)
        val pending = pendingVolumeRestore ?: return
        pendingVolumeRestore = null
        val manager = audioManager ?: return
        val current = manager.getStreamVolume(AudioManager.STREAM_ALARM)
        if (AudioPlan.shouldRestore(current, pending.writtenIndex)) {
            manager.setStreamVolume(AudioManager.STREAM_ALARM, pending.originalIndex, 0)
        } else {
            log(CODE_VOLUME_RESTORE_SKIPPED, "current=$current written=${pending.writtenIndex}")
        }
        journalIo.execute { journal.clear() }
    }

    // ---------------------------------------------------------------- 播放

    private fun playPass(index: Int) {
        if (!playing) return
        val currentTier = tier ?: return
        val resId = promptResId(currentTier)
        val next = MediaPlayer()
        var started = false
        try {
            val afd = context.resources.openRawResourceFd(resId)
            if (afd == null) {
                next.release()
                onPlayerError(ERROR_ASSET_MISSING, 0, "raw resource missing")
                return
            }
            afd.use {
                next.setAudioAttributes(attributes)
                next.setVolume(requestedGain, requestedGain)
                next.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                next.setOnCompletionListener { onPassCompleted(index) }
                next.setOnErrorListener { _, what, extra ->
                    onPlayerError(what, extra, null)
                    true
                }
                next.prepare()
                next.start()
                started = true
            }
        } catch (e: Exception) {
            next.release()
            onPlayerError(ERROR_PLAYER, 0, e.message)
            return
        }
        if (started) player = next else next.release()
    }

    private fun onPassCompleted(completedIndex: Int) {
        if (!playing) return
        releasePlayer()
        val next = AudioPlan.nextPass(completedIndex, totalPasses)
        if (next == null) {
            finish(restoreImmediately = false)
            return
        }
        val passGeneration = generation
        val delay = AudioPlan.REPEAT_GAP_MILLIS
        val runnable = Runnable {
            pendingPass = null
            if (generation == passGeneration && playing) playPass(next)
        }
        pendingPass = runnable
        handler.postDelayed(runnable, delay)
    }

    private fun onPlayerError(what: Int, extra: Int, message: String?) {
        releasePlayer()
        if (!playing) {
            log(CODE_ERROR_AFTER_STOP, "what=$what extra=$extra")
            return
        }
        promptFailures++
        val detail = "what=$what extra=$extra msg=$message failures=$promptFailures"
        when (AudioPlan.failureBranch(promptFailures)) {
            AudioPlan.FailureBranch.PLAY_RINGTONE_FALLBACK -> {
                log(CODE_AUDIO_FALLBACK, detail)
                playFallbackRingtone()
            }
            AudioPlan.FailureBranch.GIVE_UP -> {
                log(CODE_AUDIO_FAILED, detail)
                onAudioFailed?.invoke("MEDIA_ERROR:$what")
                finish(restoreImmediately = false)
            }
        }
    }

    private fun playFallbackRingtone() {
        val uri: Uri? = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        if (uri == null) {
            log(CODE_FALLBACK_MISSING, null)
            onAudioFailed?.invoke("NO_RINGTONE")
            finish(restoreImmediately = false)
            return
        }
        val next = MediaPlayer()
        try {
            next.setAudioAttributes(attributes)
            // 兜底铃声同样按滑块增益播放：音量是用户的显式选择，不因走兜底而放大
            next.setVolume(requestedGain, requestedGain)
            next.setDataSource(context, uri)
            next.setOnCompletionListener { finish(restoreImmediately = false) }
            next.setOnErrorListener { _, what, extra ->
                onPlayerError(what, extra, "fallback")
                true
            }
            next.prepare()
            next.start()
            player = next
        } catch (e: Exception) {
            next.release()
            onPlayerError(ERROR_FALLBACK, 0, e.message)
        }
    }

    private fun promptResId(tier: Tier): Int = when (tier) {
        Tier.T30 -> R.raw.prompt_t20
        Tier.T10 -> R.raw.prompt_t10
        Tier.T5 -> R.raw.prompt_t5
    }

    // ---------------------------------------------------------------- 收尾

    /**
     * 收尾唯一入口（stop 与自然播完共用）：
     * 停播放器 → 放弃焦点 → 释放 wakelock → 恢复音量（stop 立即、播完延时 3 秒）→ 投 AlertFinished（仅一次）。
     */
    private fun finish(restoreImmediately: Boolean) {
        if (!playing) return
        playing = false
        generation++
        pendingPass?.let { handler.removeCallbacks(it) }
        pendingRetry?.let { handler.removeCallbacks(it) }
        pendingPass = null
        pendingRetry = null
        releasePlayer()
        releaseFocus()
        if (restoreImmediately) restoreVolumeNow() else scheduleRestoreVolume()
        releaseWakeLock()
        tier = null
        val callback = finishedCallback
        finishedCallback = null
        callback?.invoke()
    }

    private fun releasePlayer() {
        player?.let { current ->
            runCatching { if (current.isPlaying) current.stop() }
            runCatching { current.reset() }
            runCatching { current.release() }
        }
        player = null
    }

    private fun releaseFocus() {
        if (!hasFocus) return
        hasFocus = false
        audioManager?.abandonAudioFocusRequest(focusRequest)
    }

    private fun onFocusChange(change: Int) {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            // 被来电等打断：不重试，本次视为完成（05 §8）
            log(CODE_FOCUS_LOST, change.toString())
            finish(restoreImmediately = true)
        }
    }

    private fun acquireWakeLock() {
        val manager = powerManager ?: return
        val lock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
        lock.setReferenceCounted(false)
        runCatching { lock.acquire(AudioPlan.WAKE_LOCK_TIMEOUT_MILLIS) }
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        wakeLock?.let { lock -> runCatching { if (lock.isHeld) lock.release() } }
        wakeLock = null
    }

    private companion object {
        const val WAKE_LOCK_TAG = "ChargeGuard:alert"

        const val CODE_DROPPED_BUSY = "ALERT_DROPPED_BUSY"
        const val CODE_FOCUS_DENIED = "AUDIO_FOCUS_DENIED"
        const val CODE_FOCUS_LOST = "AUDIO_FOCUS_LOST"
        const val CODE_AUDIO_FALLBACK = "AUDIO_FALLBACK"
        const val CODE_AUDIO_FAILED = "AUDIO_FALLBACK_FAILED"
        const val CODE_FALLBACK_MISSING = "AUDIO_FALLBACK_MISSING"
        const val CODE_VOLUME_KEPT = "AUDIO_VOLUME_KEPT"
        const val CODE_VOLUME_RESTORE_SKIPPED = "AUDIO_VOLUME_RESTORE_SKIPPED"
        const val CODE_ERROR_AFTER_STOP = "AUDIO_ERROR_AFTER_STOP"
        const val CODE_PROBE_FAILED = "AUDIO_PROBE_FAILED"

        const val ERROR_ASSET_MISSING = -100
        const val ERROR_PLAYER = -101
        const val ERROR_FALLBACK = -102
    }
}
