package com.calypsan.listenup.client.playback

import kotlinx.coroutines.flow.StateFlow

/**
 * Platform-agnostic command-side abstraction for the playback layer.
 *
 * Android wraps Media3's [androidx.media3.session.MediaController] (asynchronous,
 * service-bound) via [MediaControllerHolder]. Desktop, Apple, and Web wrap the shared
 * [AudioPlayer] interface directly.
 *
 * An engine-internal adapter beneath [ManagedPlayerEngine]: ViewModels do not hold it, they
 * command playback through [PlayerSession], the one owner of every playback command. Read-side
 * state (currentBookId, isPlaying, position polling, etc.) flows through [PlaybackManager].
 *
 * Lifecycle: [acquire]/[releasePlayer] are refcounted on Android (Media3 service binding);
 * no-ops on Desktop/Apple/Web (AudioPlayer instances are eagerly ready).
 *
 * Note: [releasePlayer] is a refcount decrement, NOT a permanent resource release.
 * Do NOT confuse with [AudioPlayer.releasePlayer] which tears down the player permanently.
 */
expect interface PlaybackController {
    /** Refcounted reference acquisition. Android: connects to Media3 service if first acquire. Desktop/Apple: no-op. */
    fun acquire()

    /** Refcounted reference release. Android: disconnects from Media3 service when refcount hits zero. Desktop/Apple: no-op. */
    fun releasePlayer()

    /** Emits true when the underlying player is connected and accepting commands. */
    val ready: StateFlow<Boolean>

    /** Start or resume playback of the current queue. */
    fun play()

    /** Pause playback. */
    fun pause()

    /** Seek to absolute book position. */
    fun seekTo(positionMs: Long)

    /** Set playback speed multiplier (1.0 = normal). */
    fun setPlaybackSpeed(speed: Float)

    /**
     * Stop playback and clear the current queue. Use to fully terminate a playback
     * session (vs. [pause] which can be resumed). On Android, calls Media3's
     * `MediaController.stop()`. On Desktop/Apple, pauses and resets position to 0.
     */
    fun stop()

    /**
     * Set output volume multiplier (0.0 = silent, 1.0 = normal). Used for sleep
     * timer fade-out on Android (Media3 supports per-controller volume) and on Web (an
     * `HTMLMediaElement` has a real `volume` property); on Desktop/Apple the underlying
     * [AudioPlayer] does NOT expose volume control, so it is a no-op with a debug log there.
     */
    fun setVolume(volume: Float)

    /**
     * Replace the active queue with [items], starting playback at [startPositionMs] inside the queue (book-relative).
     * Suspends until the queue is loaded and prepared.
     */
    suspend fun setMediaQueue(
        items: List<PlaybackMediaItem>,
        startPositionMs: Long,
    )

    /**
     * Start playback for a prepared book.
     *
     * Encapsulates the platform-specific play-from-cold flow:
     * - Android: builds [PlaybackMediaItem] list from the timeline, calls [setMediaQueue],
     *   [setPlaybackSpeed], [play].
     * - Desktop / Apple: delegates to [PlaybackManager.startPlayback] which observes the
     *   shared [AudioPlayer] state.
     *
     * Note: book activation ([PlaybackManager.activateBook]) is the VM's responsibility —
     * call it before this method so [PlaybackManager.currentBookId] is populated when the
     * platform-specific play path reads it.
     *
     * VMs call this once on user-initiated playBook; per-platform actuals do the right thing.
     */
    suspend fun startPlayback(prepareResult: PlaybackManager.PrepareResult)
}

/**
 * One queue entry consumed by [PlaybackController.setMediaQueue].
 *
 * Carries both per-segment data (used by all platforms) and book-level metadata
 * (used by Android's Media3 [androidx.media3.common.MediaMetadata] for Android
 * Auto, lock screen, notification). Desktop and Apple actuals ignore the
 * metadata fields when constructing their internal [AudioSegment].
 *
 * Deliberately carries no `hlsUrl` — [setMediaQueue] is the Android-shaped queue-replace lane,
 * not the HLS one. The HLS-carrying lane is [PlaybackController.startPlayback] →
 * [PlaybackManager.startPlayback], which builds [AudioSegment]s straight from the timeline.
 */
data class PlaybackMediaItem(
    val mediaId: String,
    val uri: String,
    val localPath: String?,
    val durationMs: Long,
    val offsetMs: Long,
    val title: String,
    val artist: String?,
    val albumTitle: String?,
    val artworkUri: String?,
    /** The audio this belongs to ([PlaybackManager.PrepareResult.audioId]), for the session that gives it to the player. */
    val audioId: Long? = null,
)
