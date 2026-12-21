package com.calypsan.listenup.client.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the volume must stay at zero before the book pauses, so sweeping past zero doesn't stop it. */
internal val ZERO_VOLUME_WAIT = 2.seconds

// Hidden constants of AudioManager. Media3's own StreamVolumeManager listens for the first by the same literal.
private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
private const val STREAM_MUTE_CHANGED_ACTION = "android.media.STREAM_MUTE_CHANGED_ACTION"

/**
 * Pauses the book once the media volume has been turned down to zero and stayed there for [ZERO_VOLUME_WAIT].
 *
 * It treats the volume the way ExoPlayer's becoming-noisy handling treats headphones: it pauses the local [player]
 * itself, so everything that follows a pause follows this one, and it never starts the book again. Only *arriving*
 * at zero pauses. A listener who presses play with the volume already at zero has chosen to play in silence, and
 * that choice stands until the volume is next above zero.
 *
 * [player] is the local ExoPlayer, which stays paused for as long as a Cast device is the transport, so the phone's
 * volume never reaches a book playing on a speaker. Main-thread only, like the player.
 */
internal class ZeroVolumePause(
    private val player: Player,
    private val isSilent: () -> Boolean,
    private val scope: CoroutineScope,
) : Player.Listener {
    private var silenceChosen = false
    private var hasEnded = false
    private var countdown: Job? = null

    /** The device's media volume, its mute, or the output it plays on may have changed. */
    fun onVolumeChanged() = update()

    /** A stream that drops and recovers never comes through here: [Player.getPlayWhenReady] stays true throughout. */
    override fun onPlayWhenReadyChanged(
        playWhenReady: Boolean,
        reason: Int,
    ) {
        if (playWhenReady) playPressed()
        update()
    }

    /** A finished book played again goes back to playing without play ever having been let go. */
    override fun onPlaybackStateChanged(playbackState: Int) {
        if (hasEnded) playPressed()
        hasEnded = playbackState == Player.STATE_ENDED
        update()
    }

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = update()

    /** Another book taking over from a playing one is a fresh press of play, with no pause between to show it. */
    override fun onTimelineChanged(
        timeline: Timeline,
        reason: Int,
    ) {
        if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
        playPressed()
        update()
    }

    private fun playPressed() {
        silenceChosen = isSilent()
    }

    private fun update() {
        val silent = isSilent()
        silenceChosen = silenceChosen && silent

        if (!silent || silenceChosen || !isPlayingOrBuffering()) {
            countdown?.cancel()
        } else if (countdown?.isActive != true) {
            countdown =
                scope.launch {
                    delay(ZERO_VOLUME_WAIT)
                    if (isSilent()) player.pause()
                }
        }
    }

    /** False while a call or a spoken prompt holds the book: a pause then would cancel its return afterwards. */
    private fun isPlayingOrBuffering(): Boolean =
        player.playWhenReady &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            player.playbackState in [Player.STATE_BUFFERING, Player.STATE_READY]
}

/**
 * Whether media is inaudible because of the device's volume: at zero, or muted (which leaves the volume level alone).
 * A device with fixed volume, such as a car head unit, sets its loudness elsewhere, so what it reports means nothing.
 */
internal fun AudioManager.isMediaSilent(): Boolean =
    !isVolumeFixed &&
        (isStreamMute(AudioManager.STREAM_MUSIC) || getStreamVolume(AudioManager.STREAM_MUSIC) == 0)

/**
 * Calls [onChanged] on the main thread whenever a stream's volume or mute changes, or an output (headphones, a
 * Bluetooth speaker) comes or goes, since each has a volume of its own. Until the returned watch is closed.
 *
 * This is instead of ExoPlayer's device volume control, which would also hand every connected controller (a car, a
 * watch, another app) the commands to change the phone's volume.
 */
internal fun Context.watchMediaVolume(onChanged: () -> Unit): AutoCloseable {
    val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) = onChanged()
        }
    val filter =
        IntentFilter().apply {
            addAction(VOLUME_CHANGED_ACTION)
            addAction(STREAM_MUTE_CHANGED_ACTION)
        }
    ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

    val outputs =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = onChanged()

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = onChanged()
        }
    val audioManager = getSystemService(AudioManager::class.java)
    audioManager.registerAudioDeviceCallback(outputs, Handler(Looper.getMainLooper()))

    return AutoCloseable {
        unregisterReceiver(receiver)
        audioManager.unregisterAudioDeviceCallback(outputs)
    }
}
