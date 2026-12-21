package com.calypsan.listenup.client.playback

import android.content.Context
import android.content.Intent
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
    fun `volume and mute changes are heard until the receiver is unregistered`() {
        var changes = 0
        val receiver = context.registerVolumeReceiver { changes++ }

        send("android.media.VOLUME_CHANGED_ACTION")
        changes shouldBe 1
        send("android.media.STREAM_MUTE_CHANGED_ACTION")
        changes shouldBe 2

        context.unregisterReceiver(receiver)
        send("android.media.VOLUME_CHANGED_ACTION")
        changes shouldBe 2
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
