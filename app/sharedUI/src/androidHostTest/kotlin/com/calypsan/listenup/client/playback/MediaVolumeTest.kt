package com.calypsan.listenup.client.playback

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager

/** What counts as silence from the device's side, and how a change to it is heard about. */
@RunWith(RobolectricTestRunner::class)
class MediaVolumeTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val audio = context.getSystemService(AudioManager::class.java)

    @Test
    fun `the media volume at zero is silence, and above zero is not`() {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)
        audio.isMediaSilent() shouldBe false
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        audio.isMediaSilent() shouldBe true
    }

    @Test
    fun `a muted stream is silence whatever its volume`() {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        audio.isMediaSilent() shouldBe true
    }

    @Test
    @Config(shadows = [FixedVolumeAudioManager::class])
    fun `a device with fixed volume is never silent`() {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        audio.isMediaSilent() shouldBe false
    }

    @Test
    fun `volume and mute changes are heard until the watch is closed`() {
        var changes = 0
        val watch = watching { changes++ }

        send("android.media.VOLUME_CHANGED_ACTION")
        changes shouldBe 1
        send("android.media.STREAM_MUTE_CHANGED_ACTION")
        changes shouldBe 2

        watch.close()
        send("android.media.VOLUME_CHANGED_ACTION")
        changes shouldBe 2
    }

    // Each output keeps its own volume, and moving between them posts no volume change.
    @Test
    fun `headphones coming and going are heard until the watch is closed`() {
        var changes = 0
        val watch = watching { changes++ }
        val headphones = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES).build()

        shadowOf(audio).addOutputDevice(headphones, true)
        shadowOf(Looper.getMainLooper()).idle()
        changes shouldBe 1
        shadowOf(audio).removeOutputDevice(headphones, true)
        shadowOf(Looper.getMainLooper()).idle()
        changes shouldBe 2

        watch.close()
        shadowOf(audio).addOutputDevice(headphones, true)
        shadowOf(Looper.getMainLooper()).idle()
        changes shouldBe 2
    }

    /** Android reports the outputs already there as soon as anyone asks to hear about them; [onChanged] follows that. */
    private fun watching(onChanged: () -> Unit): AutoCloseable {
        var isSettled = false
        val watch = context.watchMediaVolume { if (isSettled) onChanged() }
        shadowOf(Looper.getMainLooper()).idle()
        isSettled = true
        return watch
    }

    private fun send(action: String) {
        context.sendBroadcast(Intent(action))
        shadowOf(Looper.getMainLooper()).idle()
    }
}

/** A device whose volume is fixed, which Robolectric's own shadow offers no way to say. */
@Implements(AudioManager::class)
class FixedVolumeAudioManager : ShadowAudioManager() {
    @Implementation
    fun isVolumeFixed(): Boolean = true
}
