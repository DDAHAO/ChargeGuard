package com.chargeguard.platform

import android.app.Application
import android.media.AudioManager
import android.os.Looper
import com.chargeguard.domain.model.Tier
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowMediaPlayer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class AndroidAudioAnnouncerTest {
    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(AudioManager::class.java)!!
    private val looper = shadowOf(Looper.getMainLooper())
    private val announcer = AndroidAudioAnnouncer(
        context,
        { _, _ -> },
        object : VolumeRestoreJournal {
            override fun save(pending: PendingVolumeRestore) = Unit
            override fun load(): PendingVolumeRestore? = null
            override fun clear() = Unit
        }
    )

    @Before
    fun configureAlarmAudio() {
        shadowOf(manager).setStreamMaxVolume(10)
        manager.setStreamVolume(AudioManager.STREAM_ALARM, 8, 0)
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(500, 0) }
    }

    @Test
    fun `successive previews with different targets restore the system volume`() {
        playAndFinishPreview(percent = 20, target = 2)
        playAndFinishPreview(percent = 60, target = 6)

        looper.idleFor(Duration.ofSeconds(4))
        assertEquals(8, alarmVolume())
    }

    @Test
    fun `previous restore timer cannot interrupt the next preview at the same volume`() {
        playAndFinishPreview(percent = 20, target = 2)
        looper.idleFor(Duration.ofMillis(2_500))
        announcer.playOnce(Tier.T30, 20)
        looper.idleFor(Duration.ofMillis(400))

        assertTrue(announcer.isPlaying)
        assertEquals(2, alarmVolume())

        looper.idleFor(Duration.ofSeconds(4))
        assertEquals(8, alarmVolume())
    }

    @Test
    fun `a user volume change between previews becomes the next restore value`() {
        playAndFinishPreview(percent = 20, target = 2)
        manager.setStreamVolume(AudioManager.STREAM_ALARM, 5, 0)
        playAndFinishPreview(percent = 60, target = 6)

        looper.idleFor(Duration.ofSeconds(4))
        assertEquals(5, alarmVolume())
    }

    @Test
    fun `stopping the second preview restores the original volume immediately`() {
        playAndFinishPreview(percent = 20, target = 2)
        announcer.playOnce(Tier.T30, 60)
        looper.idle()
        assertEquals(6, alarmVolume())

        announcer.stop()
        looper.idle()
        assertFalse(announcer.isPlaying)
        assertEquals(8, alarmVolume())
    }

    private fun playAndFinishPreview(percent: Int, target: Int) {
        announcer.playOnce(Tier.T30, percent)
        looper.idle()
        assertEquals(target, alarmVolume())
        looper.idleFor(Duration.ofMillis(650))
        assertFalse(announcer.isPlaying)
    }

    private fun alarmVolume(): Int = manager.getStreamVolume(AudioManager.STREAM_ALARM)
}
