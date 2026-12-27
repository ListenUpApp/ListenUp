
package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.chapter.ChapterNumbering
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.playback.loudness.VolumeGain
import com.calypsan.listenup.core.BookId
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * Content-position delta (ms) between periodic durable persists on the built-in-player
 * (Desktop) observation path. The built-in player advances [AudioPlayer.positionMs]
 * continuously while playing, so persisting every time the position has moved this far
 * bounds crash loss to ~this much content and keeps the listening-span heartbeat alive
 * (without it `recoverOrphan` would finalize the span at `endedAt == startedAt` and drop
 * it). 10 s matches Android's `PlaybackBookkeeper`; iOS saves every 5 s. Measured in content-position rather
 * than wall-clock so it is deterministic under virtual-time tests and adds no scheduled
 * timer task that would trap `advanceUntilIdle()`.
 */
private const val POSITION_PERSIST_INTERVAL_MS = 10_000L

/**
 * Default [PlaybackManager] implementation. See the interface KDoc on
 * [PlaybackManager] for the contract; this class is the sole production
 * realisation, wired into Koin as `single<PlaybackManager> { PlaybackManagerImpl(...) }`.
 */
internal class PlaybackManagerImpl(
    private val preparer: PlaybackPreparer,
    private val reporter: PlaybackProgressReporter,
    private val scope: CoroutineScope,
    private val playbackBandwidthCoordinator: PlaybackBandwidthCoordinator,
    /**
     * When true, this instance is the reporter-based persistence owner: [setPlaybackState]
     * routes Playing/Paused transitions through [reporter] (position + listening span), and
     * [playerObservationJob] additionally persists periodically off the position stream (every
     * [POSITION_PERSIST_INTERVAL_MS] of content). This is the sole persistence path on the
     * built-in-player wiring (Desktop; iOS drives [reporter] via its own coordinator).
     *
     * Android sets this false: its Media3 `PlaybackService.PlayerListener` already owns
     * book-relative transition persistence, periodic position persistence, AND listening-event
     * recording, and those same signals also reach this class via `MediaControllerHolder`.
     * Letting both persist would double-write the outbox. Android keeps this class as the
     * UI/StateFlow source of truth only; it remains the persistence path for explicit speed
     * changes ([onSpeedChanged]/[onSpeedReset]). (Android also never invokes the built-in-player
     * [startPlayback] overload, so [playerObservationJob] does not run there — the flag is a
     * second, structural guarantee against a double periodic writer.)
     */
    private val persistTransitionsViaReporter: Boolean = true,
) : PlaybackManager {
    override val currentBookId: StateFlow<BookId?>
        field = MutableStateFlow<BookId?>(null)

    override val currentTimeline: StateFlow<PlaybackTimeline?>
        field = MutableStateFlow<PlaybackTimeline?>(null)

    override val playing: StateFlow<Boolean>
        field = MutableStateFlow(false)

    override val currentPositionMs: StateFlow<Long>
        field = MutableStateFlow(0L)

    override val totalDurationMs: StateFlow<Long>
        field = MutableStateFlow(0L)

    override val playbackSpeed: StateFlow<Float>
        field = MutableStateFlow(1.0f)

    override val volumeBoostDb: StateFlow<Float>
        field = MutableStateFlow(0f)

    // Error state for displaying playback errors to the user
    // Null means no error, non-null means error to display
    override val playbackError: StateFlow<AppError?>
        field = MutableStateFlow<AppError?>(null)

    override val buffering: StateFlow<Boolean>
        field = MutableStateFlow(false)

    override val playbackState: StateFlow<PlaybackState>
        field = MutableStateFlow<PlaybackState>(PlaybackState.Idle)

    // Chapter state for notification and UI
    override val chapters: StateFlow<List<Chapter>>
        field = MutableStateFlow<List<Chapter>>([])

    /** The numbers [chapters] are shown with, built when they are set: the position ticks far more often. */
    private var chapterNumbers: ChapterNumbering = ChapterNumbers.of([])

    override val currentChapter: StateFlow<ChapterInfo?>
        field = MutableStateFlow<ChapterInfo?>(null)

    override val effectiveGainDb: StateFlow<Float>
        field = MutableStateFlow(0f)

    // The per-book normalization inputs behind [effectiveGainDb], set on prepare and read (never
    // mutated) by [onVolumeBoostChanged]/[onBoostReset] to recompute the combined gain. A new
    // measurement arriving mid-book never touches these — the manager doesn't observe measurements
    // at all, so effectiveGainDb only ever moves on prepare or an explicit user boost change.
    private var measuredGainDb: Float? = null
    private var normalizationGainDb: Float? = null

    // Tracks the coroutine that observes AudioPlayer state/position on Desktop/Apple.
    // Cancelled by clearPlayback so observations don't outlive a playback session.
    private var playerObservationJob: Job? = null

    // Callback for chapter changes - used by PlaybackService to update notification
    override var onChapterChanged: ((ChapterInfo) -> Unit)? = null

    /** How the last prepared book will start, so [activateBook] can show it. */
    private var preparedStart: PreparedStart? = null

    /**
     * Set the current book ID — call this only when playback is confirmed to proceed.
     *
     * The playhead moves with the book, to where the engine is about to start it. On Android nothing else
     * moves it until the new book actually plays (the service polls only while audio sounds), so a book whose
     * stream then fails would otherwise keep the previous book's place: shown as its own, replayed by Retry
     * and saved under it by Close.
     *
     * So does its speed. Android's player reports only a change of it, and one that was emptied keeps the speed it had:
     * a book at that same speed would otherwise show the 1.0 that [clearPlayback] left here.
     */
    override fun activateBook(bookId: BookId) {
        val prepared = preparedStart?.takeIf { it.bookId == bookId }
        val startMs =
            prepared?.positionMs
                ?: if (currentBookId.value == bookId) currentPositionMs.value else 0L
        currentBookId.value = bookId
        updatePosition(startMs)
        prepared?.let { playbackSpeed.value = it.speed }
        // A pause window left open by the PREVIOUS book must never leak a transition rewind
        // onto this one's first play, stacking on top of the prepare-time offset already
        // applied for THIS book — see PlaybackProgressReporter.resetAutoRewindWindow KDoc.
        reporter.resetAutoRewindWindow()
    }

    override fun forgetPause() = reporter.resetAutoRewindWindow()

    override fun letGoOfPlayer() {
        val observation = playerObservationJob ?: return
        observation.cancel()
        playerObservationJob = null
        reportStoppedIfRecording()
        playbackState.value = PlaybackState.Paused
        setBuffering(false)
        setPlaying(false)
    }

    /**
     * Prepare for playback of a book.
     *
     * Steps:
     * 1. Ensure fresh auth token
     * 2. Get book from database
     * 3. Parse audio files from JSON
     * 4. Build PlaybackTimeline
     * 5. Get resume position
     *
     * @return the PrepareResult, or the choke point's typed failure
     */
    override suspend fun prepareForPlayback(
        bookId: BookId,
        start: PlaybackStart,
    ): AppResult<PlaybackManager.PrepareResult> {
        val prepared =
            when (val result = preparer.prepare(bookId, start)) {
                is AppResult.Success -> result.data
                is AppResult.Failure -> return result
            }

        currentTimeline.value = prepared.timeline
        preparedStart =
            PreparedStart(
                bookId = bookId,
                positionMs = prepared.resumePositionMs,
                speed = prepared.resumeSpeed,
                audioId = prepared.audioId,
            )
        // Note: currentBookId is set by caller after reachability checks pass
        totalDurationMs.value = prepared.timeline.totalDurationMs
        setChapters(prepared.chapters)

        // Seed the gain inputs and recompute effectiveGainDb once, here, at prepare time — never
        // live off a mid-book measurement (the manager doesn't observe those; see the field KDoc).
        measuredGainDb = prepared.measuredGainDb
        normalizationGainDb = prepared.normalizationGainDb
        volumeBoostDb.value = prepared.resumeBoostDb
        effectiveGainDb.value =
            VolumeGain.effectiveGainDb(prepared.measuredGainDb, prepared.normalizationGainDb, prepared.resumeBoostDb)

        return AppResult.Success(
            PlaybackManager.PrepareResult(
                timeline = prepared.timeline,
                bookTitle = prepared.bookTitle,
                bookAuthor = prepared.bookAuthor,
                seriesName = prepared.seriesName,
                coverPath = prepared.coverPath,
                totalChapters = prepared.chapters.size,
                resumePositionMs = prepared.resumePositionMs,
                resumeSpeed = prepared.resumeSpeed,
                resumeBoostDb = prepared.resumeBoostDb,
                measuredGainDb = prepared.measuredGainDb,
                normalizationGainDb = prepared.normalizationGainDb,
                serverConversion = prepared.serverConversion,
                audioId = prepared.audioId,
            ),
        )
    }

    /**
     * Start playback using a platform AudioPlayer.
     *
     * Bridges the prepared timeline to the AudioPlayer and connects
     * state flows back to PlaybackManager for position tracking.
     *
     * @param player The platform-specific audio player implementation
     * @param resumePositionMs Position to resume from (0 to start from beginning)
     * @param resumeSpeed Playback speed to use
     */
    override suspend fun startPlayback(
        player: AudioPlayer,
        resumePositionMs: Long,
        resumeSpeed: Float,
    ) {
        val timeline = currentTimeline.value
        if (timeline == null) {
            logger.error { "Cannot start playback: no timeline prepared" }
            return
        }

        val bookId = currentBookId.value
        if (bookId == null) {
            logger.error { "Cannot start playback: no book ID" }
            return
        }

        // Build segments from timeline
        val segments =
            timeline.files.map { file ->
                AudioSegment(
                    url = file.streamingUrl,
                    hlsUrl = file.hlsUrl,
                    localPath = file.localPath,
                    durationMs = file.durationMs,
                    offsetMs = file.startOffsetMs,
                )
            }

        // Cancel the PREVIOUS session's observation job BEFORE loading. `load()` resets the
        // player's reported position (the web media element zeroes it synchronously), and a
        // still-live collector from the prior session would read that zero as this instant's
        // progress and persist it as the newest truth.
        playerObservationJob?.cancel()

        // Load segments into player
        player.load(segments)
        preparedStart?.audioId?.let(reporter::onAudioGiven)

        // Set speed before seeking/playing
        player.setSpeed(resumeSpeed)
        playbackSpeed.value = resumeSpeed

        // Resume from saved position
        if (resumePositionMs > 0) {
            player.seekTo(resumePositionMs)
        }
        currentPositionMs.value = resumePositionMs

        // Auto-rewind-on-resume actuator (#1220) for the built-in-player (Desktop) path: the
        // reporter owns the pause-window/ladder decision, but only this function has the
        // AudioPlayer handle needed to actually seek. Re-registered every call so the closure
        // always captures the CURRENT session's player, never a stale one from a prior book.
        reporter.onAutoRewindSeek = { rewindMs ->
            val newPositionMs = reporter.withinPart(bookId, currentPositionMs.value - rewindMs)
            player.seekTo(newPositionMs)
            updatePosition(newPositionMs)
        }

        // Bridge player state and position back to PlaybackManager.
        // Both child launches are parented to playerObservationJob so a single
        // cancel() in clearPlayback stops both collectors together. (The previous
        // job was already cancelled above, before player.load.)
        playerObservationJob =
            scope.launch {
                launch {
                    // Desktop's built-in-player path has no external periodic persister — Android's
                    // is `PlaybackBookkeeper` (10 s), iOS's is `PlayerCoordinator` (5 s), and both reach
                    // this class through their own seams, NOT through this observation job (which runs
                    // ONLY on the built-in-player/Desktop path). Without a periodic writer here a
                    // desktop crash mid-session would lose everything since `onPlaybackStarted`, and
                    // the listening span's heartbeat would never advance. Persist through [reporter]
                    // every POSITION_PERSIST_INTERVAL_MS of content movement while playing. Gated by
                    // [persistTransitionsViaReporter]: this instance is the reporter-persistence owner
                    // only on the Desktop/iOS-style wiring; Android sets it false so its own loop stays
                    // the sole periodic writer (no double-drive). Driven off the position stream rather
                    // than a delay loop, so it schedules no timer task.
                    var lastPersistedPositionMs = resumePositionMs
                    player.positionMs.collect { position ->
                        // A failed player's position is not the listener's: on web, tearing hls.js down after
                        // a fatal error reloads the element, which zeroes it. Keep the last real place for the
                        // error card; a retry re-prepares from the saved position anyway.
                        if (player.state.value is PlaybackState.Error) return@collect
                        updatePosition(position)
                        val advancedMs = position - lastPersistedPositionMs
                        if (advancedMs < 0) {
                            // A backwards move is a seek — or a player reset: `load()` sets positionMs to 0
                            // synchronously on the web element. Neither is "the newest truth about where the
                            // listener is", so re-baseline and let the next POSITION_PERSIST_INTERVAL_MS of
                            // forward playback record the new position honestly. A pause in the meantime
                            // persists it anyway via [setPlaybackState].
                            lastPersistedPositionMs = position
                        } else if (persistTransitionsViaReporter &&
                            playing.value &&
                            // Second defence behind the cancel-before-load above: never file this
                            // session's position under whatever book happens to be active now.
                            currentBookId.value == bookId &&
                            advancedMs >= POSITION_PERSIST_INTERVAL_MS
                        ) {
                            lastPersistedPositionMs = position
                            reporter.onPositionUpdate(bookId, position, playbackSpeed.value)
                        }
                    }
                }
                launch {
                    player.state.collect { playbackState ->
                        setPlaybackState(playbackState)
                        setBuffering(playbackState == PlaybackState.Buffering)

                        val playing = playbackState == PlaybackState.Playing
                        setPlaying(playing)

                        // Error routing: AudioPlayer actuals emit
                        // PlaybackState.Error(error), typed at the engine edge;
                        // PlaybackManager publishes it as is on the public flow.
                        // (Android emits errors via [reportError] from MediaControllerHolder;
                        // setPlaybackState never carries Error on the Android path.)
                        // Playing/Paused → [reporter] (position + listening-event)
                        // routing lives in [setPlaybackState] so both Desktop (via this collect)
                        // and Android (via PlaybackStateWriter.setPlaybackState from
                        // MediaControllerHolder.Player.Listener) flow through one path.
                        if (playbackState is PlaybackState.Error) playbackError.value = playbackState.error

                        if (playbackState == PlaybackState.Ended) {
                            // The near-end guard lives in the tracker, which every platform's
                            // end-of-book signal reaches; a spurious Ended is ignored there.
                            reporter.onBookFinished(
                                bookId,
                                positionMs = currentPositionMs.value,
                                durationMs = totalDurationMs.value,
                            )
                        }
                    }
                }
            }

        // Start playback. The Playing transition is routed through progressTracker
        // by [setPlaybackState] when the collect above forwards the player's
        // emission; no explicit call here.
        player.play()

        logger.info { "Playback started via AudioPlayer at position ${resumePositionMs}ms, speed ${resumeSpeed}x" }
    }

    /**
     * Update playing flag. Called by platform-specific event sources
     * (Android: MediaControllerHolder's Player.Listener; Desktop: PlaybackManager's
     * own AudioPlayer.state observation in startPlayback).
     *
     * The single shared playing-transition seam for #1220's in-session auto-rewind: a
     * Playing→Paused edge marks the pause moment ([PlaybackProgressReporter.notePlaybackPaused]),
     * a Paused→Playing edge applies the graduated ladder for however long that pause lasted
     * ([PlaybackProgressReporter.notePlaybackResumed]). Unconditional — unlike
     * [setPlaybackState]'s persistence branches, these carry no persistence side effect, so they
     * run the same way regardless of [persistTransitionsViaReporter] (see that reporter's KDoc for
     * why Android is safe here too, and why iOS needs its own native wiring).
     */
    override fun setPlaying(playing: Boolean) {
        val wasPlaying = this.playing.value
        this.playing.value = playing
        when {
            wasPlaying && !playing -> reporter.notePlaybackPaused()
            !wasPlaying && playing -> reporter.notePlaybackResumed()
        }
    }

    /**
     * Update buffering flag. Called by platform-specific event sources
     * (Android: MediaControllerHolder's Player.Listener; Desktop: PlaybackManager's
     * own AudioPlayer.state observation in startPlayback).
     */
    override fun setBuffering(buffering: Boolean) {
        this.buffering.value = buffering
        // Feed the "playback preempts downloads" signal: yield bandwidth only when a
        // NOT-fully-downloaded book is buffering — a local book needs no help, a stream does.
        val streaming = currentTimeline.value?.isFullyDownloaded != true
        playbackBandwidthCoordinator.setStreamingBuffering(buffering && streaming)
    }

    /**
     * Update playback state (Idle/Buffering/Playing/Paused/Ended/Error). Same
     * caller scheme as [setBuffering].
     *
     * Every Playing/Paused transition (whether triggered by Desktop's
     * AudioPlayer state observation in [playerObservationJob] or Android's
     * [MediaControllerHolder.Player.Listener] pushing through this seam) routes
     * through [reporter] here, which persists position and (on Desktop/macOS, where a
     * recorder is bound) records the listening span. VMs no longer call it directly.
     * Playing also clears any previous [playbackError] so transient failures
     * resolve as soon as the player recovers.
     */
    override fun setPlaybackState(state: PlaybackState) {
        playbackState.value = state
        when (state) {
            PlaybackState.Playing -> {
                playbackError.value = null
                if (persistTransitionsViaReporter) {
                    currentBookId.value?.let { activeBookId ->
                        reporter.onPlaybackStarted(
                            bookId = activeBookId,
                            positionMs = currentPositionMs.value,
                            speed = playbackSpeed.value,
                            durationMs = totalDurationMs.value,
                        )
                    }
                }
            }

            PlaybackState.Paused -> {
                if (persistTransitionsViaReporter) {
                    currentBookId.value?.let { activeBookId ->
                        reporter.onPlaybackPaused(
                            bookId = activeBookId,
                            positionMs = currentPositionMs.value,
                            speed = playbackSpeed.value,
                            durationMs = totalDurationMs.value,
                        )
                    }
                }
            }

            // The player stopped without a pause: close the listen where it stopped.
            PlaybackState.Idle,
            is PlaybackState.Error,
            -> {
                reportStoppedIfRecording()
            }

            // A stall: the listen goes on (the reporter keeps the span open across it).
            PlaybackState.Buffering,
            // The end of the book is reported with its own guard, by the player observation in startPlayback.
            PlaybackState.Ended,
            -> {}
        }
    }

    /** [PlaybackProgressReporter.onPlaybackStopped] for the active book, where this instance records the session. */
    private fun reportStoppedIfRecording() {
        if (!persistTransitionsViaReporter) return
        val activeBookId = currentBookId.value ?: return
        reporter.onPlaybackStopped(
            bookId = activeBookId,
            positionMs = currentPositionMs.value,
            speed = playbackSpeed.value,
            durationMs = totalDurationMs.value,
        )
    }

    /**
     * Update current position. Called by platform-specific event sources
     * (Android: MediaControllerHolder's position polling loop; Desktop:
     * PlaybackManager's own AudioPlayer.state observation in startPlayback).
     */
    override fun updatePosition(positionMs: Long) {
        currentPositionMs.value = positionMs
        updateCurrentChapter(positionMs)
    }

    /**
     * Convert ExoPlayer per-file coordinates to a book-relative position via the active
     * [currentTimeline], then delegate to [updatePosition]. See [PlaybackStateWriter] for
     * why the raw file offset must never be stored directly. Falls back to the raw
     * [positionInItemMs] when no timeline is active (single-item/degenerate case).
     */
    override fun updatePositionFromMediaItem(
        mediaItemIndex: Int,
        positionInItemMs: Long,
    ) {
        val bookPositionMs =
            currentTimeline.value?.toBookPosition(mediaItemIndex, positionInItemMs)
                ?: positionInItemMs
        updatePosition(bookPositionMs)
    }

    /**
     * Update playback speed. Called by platform-specific event sources
     * (Android: MediaControllerHolder's Player.Listener on PlaybackParameters
     * change; Desktop: PlaybackManager's own AudioPlayer.state observation in
     * startPlayback).
     */
    override fun updateSpeed(speed: Float) {
        playbackSpeed.value = speed
    }

    /**
     * The playhead moves now; on the reporter-recording wiring (web, desktop) the seek also splits the
     * listening span, as Android's service and iOS's coordinator do from their own seek signals.
     */
    override fun onSeek(
        fromPositionMs: Long,
        toPositionMs: Long,
    ) {
        updatePosition(toPositionMs)
        if (!persistTransitionsViaReporter) return
        val bookId = currentBookId.value ?: return
        reporter.onSeek(
            bookId = bookId,
            beforeMs = fromPositionMs,
            afterMs = toPositionMs,
            speed = playbackSpeed.value,
            durationMs = totalDurationMs.value,
        )
    }

    /**
     * Called when user explicitly changes playback speed for the current book.
     *
     * Writes per-book only via [reporter] → [progressTracker.onSpeedChanged], which sets
     * `hasCustomSpeed = true`. The global default is changed only via
     * Settings → Default Speed; per-book changes do NOT mutate the global default.
     */
    override fun onSpeedChanged(speed: Float) {
        val bookId = currentBookId.value ?: return
        val positionMs = currentPositionMs.value
        playbackSpeed.value = speed
        reporter.onSpeedChanged(bookId, positionMs, speed)
    }

    /**
     * Reset book's speed to universal default.
     * Called when user explicitly resets to default speed.
     *
     * @param defaultSpeed The universal default speed from settings
     */
    override fun onSpeedReset(defaultSpeed: Float) {
        val bookId = currentBookId.value ?: return
        val positionMs = currentPositionMs.value
        playbackSpeed.value = defaultSpeed
        reporter.onSpeedReset(bookId, positionMs, defaultSpeed)
    }

    /**
     * Called when user explicitly changes volume boost for the current book.
     *
     * Writes per-book only via [reporter] → [progressTracker.onVolumeBoostChanged], which sets
     * `hasCustomBoost = true`. The global default is changed only via Settings → Default Boost;
     * per-book changes do NOT mutate the global default. Recomputes [effectiveGainDb] immediately
     * from the new boost plus this book's [measuredGainDb]/[normalizationGainDb] — never waits for
     * a fresh measurement, which the manager never observes mid-book anyway.
     */
    override fun onVolumeBoostChanged(boostDb: Float) {
        val bookId = currentBookId.value ?: return
        val positionMs = currentPositionMs.value
        volumeBoostDb.value = boostDb
        effectiveGainDb.value = VolumeGain.effectiveGainDb(measuredGainDb, normalizationGainDb, boostDb)
        reporter.onVolumeBoostChanged(bookId, positionMs, boostDb)
    }

    /**
     * Reset book's volume boost to universal default.
     * Called when user explicitly resets to default boost.
     *
     * @param defaultBoostDb The universal default boost from settings
     */
    override fun onBoostReset(defaultBoostDb: Float) {
        val bookId = currentBookId.value ?: return
        val positionMs = currentPositionMs.value
        volumeBoostDb.value = defaultBoostDb
        effectiveGainDb.value = VolumeGain.effectiveGainDb(measuredGainDb, normalizationGainDb, defaultBoostDb)
        reporter.onBoostReset(bookId, positionMs, defaultBoostDb)
    }

    /**
     * Clear current playback state.
     * Called when playback stops or when access is revoked.
     */
    override fun clearPlayback() {
        // A teardown while still playing or buffering is the end of that listen.
        reportStoppedIfRecording()
        playerObservationJob?.cancel()
        playerObservationJob = null
        currentBookId.value = null
        currentTimeline.value = null
        setChapters([])
        currentChapter.value = null
        playing.value = false
        currentPositionMs.value = 0L
        preparedStart = null
        totalDurationMs.value = 0L
        playbackSpeed.value = 1.0f
        volumeBoostDb.value = 0f
        effectiveGainDb.value = 0f
        measuredGainDb = null
        normalizationGainDb = null
        playbackError.value = null
        buffering.value = false
        // Release the download-yield signal on teardown too — this path clears `buffering`
        // directly (not via `setBuffering`), so tell the coordinator explicitly or a clear while
        // buffering could leave downloads yielded until some later state change.
        playbackBandwidthCoordinator.setStreamingBuffering(false)
        playbackState.value = PlaybackState.Idle
        reporter.resetAutoRewindWindow()
        reporter.forgetStartOffsets()
    }

    /**
     * Report a playback error to be displayed to the user.
     * Called by platform-specific error handlers.
     */
    override fun reportError(error: AppError) {
        playbackError.value = error
    }

    /**
     * Clear the current playback error.
     * Called when user dismisses the error or error condition is resolved.
     */
    override fun clearError() {
        playbackError.value = null
    }

    private fun setChapters(loaded: List<Chapter>) {
        chapterNumbers = ChapterNumbers.of(loaded)
        chapters.value = loaded
    }

    /**
     * Update current chapter based on position.
     * Called from updatePosition() to track chapter changes.
     */
    internal fun updateCurrentChapter(positionMs: Long) {
        val newChapter =
            chapterInfoAt(
                positionMs = positionMs,
                chapters = chapters.value,
                numbers = chapterNumbers,
                totalDurationMs = currentTimeline.value?.totalDurationMs,
            )
        val chapterChanged = newChapter?.index != currentChapter.value?.index
        currentChapter.value = newChapter
        // Only a change of chapter re-stamps the notification.
        if (chapterChanged && newChapter != null) onChapterChanged?.invoke(newChapter)
    }
}

/** The start of a prepared book: from [positionMs], at [speed], with the audio known as [audioId] ([PlayingParts.prepared]). */
private data class PreparedStart(
    val bookId: BookId,
    val positionMs: Long,
    val speed: Float,
    val audioId: Long?,
)
