package com.chargeguard.platform

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 服务启动（Boot / ServiceStart）时的音量兜底校正（D-09 修正）。
 *
 * - 记录超过 60 秒仍未清除 → 立即按双条件守卫恢复 `original`，随后清记录；
 * - 记录不足 60 秒 → 说明正常恢复窗口可能还没走完，延时到满 60 秒后复查一次；
 * - 复查期间若产生了新记录（epoch 变了），本次放弃，留给下一次启动或正常恢复。
 *
 * 只在服务启动时调用；正常播报的 3 秒延时恢复仍由 [AndroidAudioAnnouncer] 负责。
 */
class AndroidVolumeRestoreOnStart(
    context: Context,
    private val journal: VolumeRestoreJournal,
    private val log: (code: String, detail: String?) -> Unit,
    private val handler: Handler = Handler(Looper.getMainLooper()),
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)

    /**
     * 记录写盘闸（P6 契约）：journal 的内部 `runBlocking(IO)` 只允许在后台线程执行。
     * [recover] 由服务在 IO 协程里调用；这里的队列兜住 handler 回主线程后的 clear。
     */
    private val journalIo: ExecutorService =
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "volume-restore") }

    fun recover() {
        val pending = journal.load() ?: return
        val current = currentIndex() ?: return
        when (val action = VolumeRestorePlan.decide(pending, nowMs(), current)) {
            VolumeRecoveryAction.None -> Unit
            is VolumeRecoveryAction.Defer -> {
                val epoch = pending.epochMs
                handler.postDelayed({ retryIfSameRecord(epoch) }, action.afterMillis)
            }
            is VolumeRecoveryAction.Apply -> applyOriginal(action.originalIndex, pending)
            VolumeRecoveryAction.Discard -> discard("user_adjusted")
        }
    }

    private fun retryIfSameRecord(epochMs: Long) {
        val pending = journal.load() ?: return
        // 期间已有新的播报记录：不再替旧记录做决定，交给正常恢复路径或下次启动
        if (pending.epochMs != epochMs) return
        val current = currentIndex() ?: return
        when (val action = VolumeRestorePlan.decide(pending, nowMs(), current)) {
            is VolumeRecoveryAction.Apply -> applyOriginal(action.originalIndex, pending)
            VolumeRecoveryAction.Discard -> discard("user_adjusted")
            else -> Unit
        }
    }

    private fun applyOriginal(originalIndex: Int, pending: PendingVolumeRestore) {
        audioManager?.setStreamVolume(AudioManager.STREAM_ALARM, originalIndex, 0)
        journalIo.execute { journal.clear() }
        log(CODE_RESTORED_ON_START, "original=$originalIndex written=${pending.writtenIndex}")
    }

    private fun discard(detail: String) {
        journalIo.execute { journal.clear() }
        log(CODE_RESTORE_SKIPPED, detail)
    }

    private fun currentIndex(): Int? = audioManager?.getStreamVolume(AudioManager.STREAM_ALARM)

    private companion object {
        const val CODE_RESTORED_ON_START = "AUDIO_VOLUME_RESTORED_ON_START"
        const val CODE_RESTORE_SKIPPED = "AUDIO_VOLUME_RESTORE_SKIPPED"
    }
}