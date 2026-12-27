package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import kotlinx.coroutines.flow.StateFlow

/**
 * Orchestrates playback startup and coordinates between service and data layers. An engine-internal
 * adapter beneath [ManagedPlayerEngine]: ViewModels command playback through [PlayerSession].
 *
 * Defined as an `interface` so that test fakes (e.g., `FakePlaybackManager` behind
 * `ManagedPlayerEngineTest`) can implement it without inheritance gymnastics, and
 * so that platform-specific seams that only need a narrow surface can depend on
 * the interface rather than the concrete [PlaybackManagerImpl].
 *
 * Responsibilities (implemented by [PlaybackManagerImpl]):
 * - Parse audio files from BookEntity
 * - Build [PlaybackTimeline] for position translation
 * - Prepare authentication for streaming
 * - Track current playback state (position, playing status)
 * - Trigger background downloads for offline availability
 * - Negotiate audio format with server for transcoding support
 *
 * Inherits [PlaybackStateProvider] (read seam used by logout/session cleanup) and
 * [PlaybackStateWriter] (write seam used by Android's MediaControllerHolder
 * Player.Listener).
 */
interface PlaybackManager :
    PlaybackStateProvider,
    PlaybackStateWriter {
    // ====================================================================
    // Read surface — flows consumed by VMs, services, and UI.
    // ====================================================================

    /** Active timeline for the current book, or null when no book is active. */
    val currentTimeline: StateFlow<PlaybackTimeline?>

    /** True when the player is actively playing audio (not paused/buffering). */
    val playing: StateFlow<Boolean>

    /** True when the player is buffering — distinct from [playing]. */
    val buffering: StateFlow<Boolean>

    /** Current playback position within the book in milliseconds. */
    val currentPositionMs: StateFlow<Long>

    /** Total duration of the current book in milliseconds. */
    val totalDurationMs: StateFlow<Long>

    /** Current playback speed (1.0 = normal). */
    val playbackSpeed: StateFlow<Float>

    /** Current user-set volume boost for the active book, in dB (0 = no boost). */
    val volumeBoostDb: StateFlow<Float>

    /** Aggregate playback state (Idle/Buffering/Playing/Paused/Ended/Error). */
    val playbackState: StateFlow<PlaybackState>

    /** The engine's current failure, typed, or null. */
    val playbackError: StateFlow<AppError?>

    /** Chapter list for the current book. */
    val chapters: StateFlow<List<Chapter>>

    /** Currently active chapter (derived from [currentPositionMs] + [chapters]). */
    val currentChapter: StateFlow<ChapterInfo?>

    /**
     * Combined loudness-normalization and user-boost gain for the current book, in dB.
     *
     * 0 dB is unity — the file plays at the level it was authored at. Platform gain stages
     * (Android's Media3 `GainAudioProcessor`, iOS's audio engine) apply this; it is never folded
     * into the persisted position or speed.
     */
    val effectiveGainDb: StateFlow<Float>

    /**
     * Callback invoked whenever the active chapter changes — used by the Android
     * playback service to update the media notification. Set to `null` when the
     * service detaches.
     */
    var onChapterChanged: ((ChapterInfo) -> Unit)?

    // ====================================================================
    // Write surface — operations the consolidated VM, platform actuals, and
    // the Android playback service invoke.
    // ====================================================================

    /** Set the current book ID — call only when playback is confirmed to proceed. */
    fun activateBook(bookId: BookId)

    /** The listener has picked the place the paused book plays from next, so it isn't backed up for the time away. */
    fun forgetPause()

    /**
     * The player is about to be emptied for another load. Where its book has got to is recorded, and nothing the player
     * reports from here on is taken for it, until the next [startPlayback]: an emptied player reads 0. Nothing to do where
     * something else watches the player (Android's service).
     */
    fun letGoOfPlayer()

    /**
     * Prepare for playback of a book, through [PlaybackPreparer.prepare] — the playback choke point.
     *
     * @return the [PrepareResult] (timeline + resume position), or a typed failure:
     *   [com.calypsan.listenup.api.error.BookError.HeldForReview] for a book held for review,
     *   [com.calypsan.listenup.api.error.PlaybackError.CouldNotStart] or the server's own answer for anything else.
     *
     * [start]: where to start, resolved against the reconciled saved position. See [PlaybackPreparer.prepare].
     */
    suspend fun prepareForPlayback(
        bookId: BookId,
        start: PlaybackStart,
    ): AppResult<PrepareResult>

    /**
     * Start playback using a platform [AudioPlayer]. Bridges the prepared timeline
     * to the player and connects state flows back into [PlaybackManager] for
     * position tracking.
     */
    suspend fun startPlayback(
        player: AudioPlayer,
        resumePositionMs: Long = 0L,
        resumeSpeed: Float = 1.0f,
    )

    /**
     * The listener moved the playhead from [fromPositionMs] to [toPositionMs] (book-relative). Moves
     * [currentPositionMs] at once — a seek while paused produces no player tick — and, where this
     * manager records the session, splits the listening span so the jumped-over range is never
     * counted as listened.
     */
    fun onSeek(
        fromPositionMs: Long,
        toPositionMs: Long,
    )

    /**
     * Called when the user explicitly changes playback speed for the current
     * book. Sets per-book speed via [ProgressTracker]; does NOT mutate the
     * global default.
     */
    fun onSpeedChanged(speed: Float)

    /**
     * Reset the current book's speed to the universal default (passed in as
     * [defaultSpeed]).
     */
    fun onSpeedReset(defaultSpeed: Float)

    /**
     * Called when the user explicitly changes volume boost for the current
     * book. Sets per-book boost via [ProgressTracker]; does NOT mutate the
     * global default. Recomputes [effectiveGainDb] immediately.
     */
    fun onVolumeBoostChanged(boostDb: Float)

    /**
     * Reset the current book's volume boost to the universal default (passed
     * in as [defaultBoostDb]). Recomputes [effectiveGainDb] immediately.
     */
    fun onBoostReset(defaultBoostDb: Float)

    /**
     * Clear a latched [playbackError] immediately.
     *
     * Called when the user re-initiates play/resume, so the failure clears at once instead of
     * waiting for the async Playing-state confirmation (which also clears it, in
     * [PlaybackManagerImpl.setPlaybackState]) to arrive from the platform player.
     */
    fun clearError()

    // ====================================================================
    // Nested types
    //
    // Kept nested (not promoted to top-level) because consumer code references
    // them as `PlaybackManager.PrepareResult` across shared, composeApp/{android,desktop}Main,
    // and tests. Promoting to top-level would cause an avoidable churn through every
    // reference site.
    // ====================================================================

    /** Result of preparing for playback. */
    data class PrepareResult(
        val timeline: PlaybackTimeline,
        val bookTitle: String,
        val bookAuthor: String,
        val seriesName: String?,
        val coverPath: String?,
        val totalChapters: Int,
        val resumePositionMs: Long,
        val resumeSpeed: Float,
        /** Boost to start playback with: the book's custom boost, else the global default. */
        val resumeBoostDb: Float,
        /** Client-measured R128 gain for this book (synced), null until measured. */
        val measuredGainDb: Float?,
        /** Server tag-read normalization gain (ReplayGain/iTunNORM), null when the file has no tag. */
        val normalizationGainDb: Float?,
        /** Whether the server could convert every file this device can't play. */
        val serverConversion: ServerConversion = ServerConversion.COVERED,
        /** Names this audio to [PlayingParts.handOver] once the player has it. */
        val audioId: Long? = null,
    )
}
