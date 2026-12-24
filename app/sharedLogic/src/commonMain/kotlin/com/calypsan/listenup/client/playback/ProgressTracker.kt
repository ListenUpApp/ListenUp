package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.domain.FinishedPolicy
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.getAndUpdate
import kotlinx.atomicfu.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Clock

private val logger = KotlinLogging.logger {}

/**
 * Consecutive periodic-tick position-save failures before the listener is told.
 *
 * The 5-10s periodic tick ([ProgressTracker.onPositionUpdate]) must never surface a snackbar on
 * a single transient failure — that would be noisier than the silence it replaces. Three in a row
 * is a genuinely persistent problem (disk full, corruption) rather than one blip, and is surfaced
 * exactly once per streak (see [ProgressTracker.savePosition]) rather than on every failure past
 * the threshold, so a still-failing disk does not spam a snackbar every tick. The explicit
 * pause/seek path is not gated by this constant — see [ProgressTracker.onPlaybackPaused].
 */
internal const val POSITION_SAVE_FAILURES_TO_SURFACE = 3

/**
 * Coordinates position persistence and playback-session tracking.
 *
 * Position is sacred: saves immediately on every pause/seek. Listening-event
 * history is owned exclusively by the canonical recording path
 * ([ListeningEventRecorder]) — this tracker never records listening events.
 *
 * Note on `open`: this class (and its overridable methods below) are `open`
 * solely so seam-level tests can substitute a hand-rolled
 * [com.calypsan.listenup.client.test.fake.FakeProgressTracker] (see Testing
 * rubric: "seam-level tests use fakes with in-memory state, not mocks"). No
 * production subclasses exist; revert to `class`/`fun` once
 * [ProgressTracker] lives behind an interface.
 */
open class ProgressTracker(
    private val downloadRepository: DownloadRepository,
    private val positionRepository: PlaybackPositionRepository,
    private val scope: CoroutineScope,
    /**
     * Global error surface. Deliberately REQUIRED — no default. A defaulted, unwired [ErrorBus]
     * would let a dropped DI binding silently reintroduce exactly the swallowed-failure bug this
     * class was fixed for, and Koin's `module.verify()` cannot catch it because a parameter with a
     * default is not a missing dependency. Making it required means a wiring mistake fails to
     * compile instead of failing quietly at 3am on someone's commute.
     */
    private val errorBus: ErrorBus,
    /**
     * Wall-clock read seam. Defaults to the system clock; tests inject a virtual clock so
     * session-start/pause/finish timestamps are deterministic.
     */
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /**
     * Runs the reads and saves of the listener's places, in order. Never the main thread: Android blocks that on a
     * save as its service is torn down (see [PlaceGuard]). Tests pass their own, to keep virtual time.
     */
    saveDispatcher: CoroutineDispatcher = IODispatcher.limitedParallelism(1),
) {
    val sessionState: StateFlow<SessionState>
        field = MutableStateFlow<SessionState>(SessionState.Idle)

    /** Consecutive periodic-tick failures since the last success — see [POSITION_SAVE_FAILURES_TO_SURFACE]. */
    private val consecutivePeriodicFailures = atomic(0)

    /** Per book, the auto-rewound start the preparer last handed out — see [noteStartOffset]. */
    private val rewoundStarts = atomic(emptyMap<BookId, RewoundStart>())

    /** Per book, where the listener last jumped to from their history, until the book next starts: see [noteJump]. */
    private val jumpedTo = NotedStarts()

    /** Per book, where a finished book is about to go on from, still finished: see [noteStillFinished]. */
    private val stillFinishedAt = NotedStarts()

    /** Every save goes through here, and so does undoing a jump (see [PlaceJump]). */
    internal val places =
        PlaceGuard(
            positionRepository = positionRepository,
            scope = scope,
            errorBus = errorBus,
            turns = saveDispatcher,
        )

    /** How long each book has been playing in the listens that have ended; [heardMs] adds the one under way. */
    private val heardBefore = atomic(emptyMap<BookId, Long>())

    /**
     * The preparer is starting [bookId] at [startMs], backed up by auto-rewind from the saved [resumedFromMs]
     * (equal to [startMs] when no rewind applied, which forgets any earlier note for the book). The rewind is
     * a start offset, never a saved position: a save made while the player still sits at [startMs] stores
     * [resumedFromMs] instead (see [placeToSave]). Without this, the start save stored the rewound value beside
     * the row's unchanged lastPlayedAt, and every process death before the next save rewound the book again
     * from it on the next start.
     *
     * The book starts again here, so what the player reports about it from now on is saved (see [PlaceGuard]).
     */
    internal fun noteStartOffset(
        bookId: BookId,
        startMs: Long,
        resumedFromMs: Long,
    ) {
        rewoundStarts.update { notes ->
            if (resumedFromMs == startMs) notes - bookId else notes + (bookId to RewoundStart(startMs, resumedFromMs))
        }
        places.started(bookId)
    }

    /**
     * The listener picked [toMs] out of their history for [bookId] to play from. Choosing a place says where they
     * are, which starting to play does not, so a start there is saved as the newest place at once. Left to the next
     * tick, an app closed before it would keep a place the server had refused as older than the one it left.
     */
    internal fun noteJump(
        bookId: BookId,
        toMs: Long,
    ) = jumpedTo.note(bookId, toMs)

    /**
     * An undo sends the finished [bookId] back to [positionMs], where it was playing on after its finish. Going on there
     * is no re-listen, so the start it makes keeps the finish.
     */
    internal fun noteStillFinished(
        bookId: BookId,
        positionMs: Long,
    ) = stillFinishedAt.note(bookId, positionMs)

    /** Forgets every rewound start: playback was torn down, so no start is pending. */
    internal fun forgetStartOffsets() {
        rewoundStarts.value = emptyMap()
    }

    /** How long [bookId] has been playing on this device since the app started, in clock time. */
    internal fun heardMs(bookId: BookId): Long {
        val underWay = (sessionState.value as? SessionState.Active)?.takeIf { it.bookId == bookId }
        return (heardBefore.value[bookId] ?: 0L) + (underWay?.playedForMs(nowMillis()) ?: 0L)
    }

    /** Adds the listen under way to [heardMs], as it ends or another one takes over from it. */
    private fun closeListen() {
        val ending = sessionState.value as? SessionState.Active ?: return
        val playedMs = ending.playedForMs(nowMillis())
        heardBefore.update { it + (ending.bookId to (it[ending.bookId] ?: 0L) + playedMs) }
    }

    /** The listen under way is over: nothing plays any more. No place is saved here. */
    internal fun endListen() {
        val ending = sessionState.value as? SessionState.Active ?: return
        closeListen()
        sessionState.value =
            SessionState.Paused(
                bookId = ending.bookId,
                playbackStartPositionMs = ending.playbackStartPositionMs,
                playbackStartedAt = ending.playbackStartedAt,
                pausedAt = nowMillis(),
                speed = ending.speed,
            )
    }

    private suspend fun save(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> = places.save(bookId, update)

    /**
     * The position to save for [bookId] at [positionMs]: the position the rewind backed up from while the player
     * still sits at the book's rewound start, else [positionMs] as it is. A save anywhere else spends the note, a
     * place the listener moved to. A save at the start spends it only when [spendAtStart] — the start itself; a
     * pause, tick or save-now there leaves it for the first play, which is still the rewound start. Only
     * [bookId]'s own note is read or spent, so another book's start, pause or tick never touches it.
     */
    private fun placeToSave(
        bookId: BookId,
        positionMs: Long,
        spendAtStart: Boolean,
    ): Long {
        var place = positionMs
        rewoundStarts.update { notes ->
            val note = notes[bookId]
            val atStart = note?.takeIf { it.isAt(positionMs) }
            place = atStart?.resumedFromMs ?: positionMs
            if (note == null || (atStart != null && !spendAtStart)) notes else notes - bookId
        }
        return place
    }

    /**
     * The place a Close records for [bookId] at [positionMs], resolved now, because the teardown that follows
     * forgets the book's rewound start (see [noteStartOffset]) before the save runs.
     */
    internal fun placeOnClose(
        bookId: BookId,
        positionMs: Long,
    ): Long = placeToSave(bookId, positionMs, spendAtStart = false)

    /**
     * Called when playback starts/resumes. When a finished book plays again outside the end credits
     * of [durationMs], a re-listen has begun (see [startRelistenIfPlayingAgain]).
     */
    open fun onPlaybackStarted(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        val now = nowMillis()
        closeListen()
        sessionState.value =
            SessionState.Active(
                bookId = bookId,
                playbackStartPositionMs = positionMs,
                playbackStartedAt = now,
                speed = speed,
            )
        logger.info { "🎧 LISTENING SESSION STARTED: book=${bookId.value}, position=$positionMs, speed=$speed" }
        val savedPositionMs = placeToSave(bookId, positionMs, spendAtStart = true)
        val isJump = jumpedTo.spend(bookId, positionMs)
        val isStillFinished = stillFinishedAt.spend(bookId, positionMs)
        if (savedPositionMs != positionMs) {
            logger.info { "Start is an auto-rewind of $savedPositionMs: saving that, not the start" }
        }

        // Save position immediately so the book appears in Continue Listening right away
        // This ensures even brief playback sessions are tracked.
        // Uses PlaybackStarted (not PeriodicUpdate) so the handler can insert a new row
        // when none exists (never-played book first-play).
        scope.launch(places.askedNow(bookId)) {
            if (!isStillFinished) startRelistenIfPlayingAgain(bookId, positionMs, durationMs)
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.PlaybackStarted(positionMs = savedPositionMs, speed = speed),
                    )
            ) {
                is AppResult.Success -> {
                    consecutivePeriodicFailures.value = 0
                    logger.debug { "Initial position recorded: book=${bookId.value}" }
                    if (isJump) savePosition(bookId, savedPositionMs, speed)
                }

                is AppResult.Failure -> {
                    logger.warn {
                        "Failed to record initial position for ${bookId.value}: ${r.error.message}"
                    }
                    // Explicit, low-frequency event (one per play tap) — honest-over-silent surfaces
                    // it immediately, unlike the gated periodic-tick path below.
                    errorBus.emit(r.error)
                }
            }
        }
    }

    /**
     * Called when playback pauses/stops. Saves the position immediately — or, when the listener
     * stopped inside the end credits ([FinishedPolicy.isFinished] on [positionMs] of [durationMs]),
     * finishes the book: the credits are not the story, and no end-of-book signal will ever come.
     */
    open fun onPlaybackPaused(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        val priorState = sessionState.value // capture for transition logging
        if ((priorState as? SessionState.Active)?.bookId == bookId) endListen()

        logPausedTransition(bookId, positionMs, priorState)

        if (isInEndCredits(positionMs, durationMs)) {
            markFinished(bookId, finalPositionMs = durationMs)
            return
        }
        // A book loaded paused at its rewound start (web and desktop report the load as a pause) keeps the note.
        val placeMs = placeToSave(bookId, positionMs, spendAtStart = false)
        scope.launch(places.askedNow(bookId)) {
            // Save position immediately
            savePosition(bookId, placeMs, speed)
        }
    }

    /**
     * A finished book that plays again outside its end credits is a re-listen, however playback got
     * there. Opening the book reaches [startRelisten] through the preparer, but a chapter tap, a scrub
     * or a skip back on a book that has just finished plays on without a prepare — and without this
     * the flag would survive the whole re-listen, so the next open would start it over at 0.
     *
     * Playing on inside the credits is not a re-listen, and an unknown duration cannot say where the
     * credits are, so neither changes anything.
     */
    private suspend fun startRelistenIfPlayingAgain(
        bookId: BookId,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (durationMs <= 0L || FinishedPolicy.isFinished(positionMs, durationMs, flag = false)) return
        val stored = (positionRepository.get(bookId) as? AppResult.Success)?.data ?: return
        if (stored.isFinished) startRelisten(bookId)
    }

    private fun logPausedTransition(
        bookId: BookId,
        positionMs: Long,
        priorState: SessionState,
    ) {
        when (priorState) {
            is SessionState.Active -> {
                if (priorState.bookId != bookId) {
                    logger.warn { "🎧 PAUSE BOOK MISMATCH: state=${priorState.bookId.value}, paused=${bookId.value}" }
                }
            }

            is SessionState.Paused -> {
                logger.warn { "🎧 PAUSE FROM PAUSED — no-op" }
            }

            SessionState.Idle -> {
                logger.warn { "🎧 PAUSE FROM IDLE — no-op" }
            }
        }
        logger.info {
            "🎧 PLAYBACK PAUSED: book=${bookId.value}, position=$positionMs, prior=$priorState"
        }
    }

    /**
     * Called periodically during playback (every 5-10 seconds, by platform).
     * Updates local position so the user's place is never lost.
     */
    fun onPositionUpdate(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
    ) {
        val placeMs = placeToSave(bookId, positionMs, spendAtStart = false)
        scope.launch(places.askedNow(bookId)) {
            // Save position locally. Periodic (fires every 5-10s) — gated so a persistent
            // failure is surfaced once, not spammed every tick.
            savePosition(bookId = bookId, positionMs = placeMs, speed = speed, isPeriodicTick = true)
        }
    }

    /**
     * The listener moved the playhead to [positionMs]. A seek while playing is saved like a tick: the listener is
     * still listening, and the pause or the end of the book will decide. A seek while paused is where the book now
     * rests, so a place inside the end credits finishes it, as a pause there does.
     */
    fun onSeek(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        val listening = (sessionState.value as? SessionState.Active)?.bookId == bookId
        if (!listening && isInEndCredits(positionMs, durationMs)) {
            markFinished(bookId, finalPositionMs = durationMs)
            return
        }
        onPositionUpdate(bookId, positionMs, speed)
    }

    /**
     * Whether a resting place of [positionMs] in a book of [durationMs] is inside its end credits. Every path that
     * persists a place the listener left the book at (a pause, a seek while paused, a save-now) asks this, so a
     * book left in its credits is finished however it was left: the credits are not the story, and no end-of-book
     * signal will ever come. Readers that see only the flag (the preparer, the player's phase) rely on it.
     */
    private fun isInEndCredits(
        positionMs: Long,
        durationMs: Long,
    ): Boolean = FinishedPolicy.isFinished(positionMs, durationMs, flag = false)

    /**
     * Save position via the repository seam.
     * Routes through [PlaybackPositionRepository.savePlaybackState] with [PlaybackUpdate.PeriodicUpdate].
     *
     * Position is sacred, so every failure is logged — but how loudly it is surfaced to the
     * listener depends on [isPeriodicTick]:
     * - **Explicit pause/seek** (`isPeriodicTick = false`, the default — [savePositionNow] and
     *   [onPlaybackPaused] both land here): a low-frequency, user-triggered event, so every
     *   failure is surfaced immediately via [errorBus].
     * - **Periodic tick** (`isPeriodicTick = true`, [onPositionUpdate] only): fires every 5-10s
     *   during ordinary playback, so surfacing every failure would be worse than the silence it
     *   replaces. Gated on [POSITION_SAVE_FAILURES_TO_SURFACE] consecutive failures, and only at
     *   the moment the streak crosses that threshold — not on every failure after — so a
     *   still-failing disk tells the listener once rather than every tick.
     *
     * @param bookId The book to save position for
     * @param positionMs Current position in milliseconds
     * @param speed Current playback speed
     * @param isPeriodicTick true when called from the 5-10s [onPositionUpdate] poll
     */
    private suspend fun savePosition(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        isPeriodicTick: Boolean = false,
    ) {
        when (
            val r =
                save(
                    bookId = bookId,
                    update = PlaybackUpdate.PeriodicUpdate(positionMs = positionMs, speed = speed),
                )
        ) {
            is AppResult.Success -> {
                consecutivePeriodicFailures.value = 0
                logger.info { "Position saved: book=${bookId.value}, position=$positionMs" }
            }

            is AppResult.Failure -> {
                logger.warn { "Failed to save position for ${bookId.value}: ${r.error.message}" }
                if (isPeriodicTick) {
                    // Emit exactly once per streak — at the crossing, not every failure past it.
                    if (consecutivePeriodicFailures.incrementAndGet() == POSITION_SAVE_FAILURES_TO_SURFACE) {
                        errorBus.emit(r.error)
                    }
                } else {
                    errorBus.emit(r.error)
                }
            }
        }
    }

    /**
     * Called when user explicitly changes playback speed.
     * Marks this book as having a custom speed (not using universal default).
     */
    fun onSpeedChanged(
        bookId: BookId,
        positionMs: Long,
        newSpeed: Float,
    ) {
        // Update session speed atomically if active/paused for this book
        sessionState.update { current ->
            when {
                current is SessionState.Active && current.bookId == bookId -> current.copy(speed = newSpeed)
                current is SessionState.Paused && current.bookId == bookId -> current.copy(speed = newSpeed)
                else -> current
            }
        }

        scope.launch(places.askedNow(bookId)) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.Speed(positionMs = positionMs, speed = newSpeed, custom = true),
                    )
            ) {
                is AppResult.Success -> {
                    consecutivePeriodicFailures.value = 0
                    logger.debug { "Speed changed: book=${bookId.value}, speed=$newSpeed" }
                }

                is AppResult.Failure -> {
                    logger.warn { "Failed to change speed for ${bookId.value}: ${r.error.message}" }
                    errorBus.emit(r.error)
                }
            }
        }
    }

    /**
     * Reset a book's speed to use the universal default.
     * Called when user explicitly resets to default.
     */
    fun onSpeedReset(
        bookId: BookId,
        positionMs: Long,
        defaultSpeed: Float,
    ) {
        // Update session speed atomically if active/paused for this book
        sessionState.update { current ->
            when {
                current is SessionState.Active && current.bookId == bookId -> current.copy(speed = defaultSpeed)
                current is SessionState.Paused && current.bookId == bookId -> current.copy(speed = defaultSpeed)
                else -> current
            }
        }

        scope.launch(places.askedNow(bookId)) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.SpeedReset(positionMs = positionMs, defaultSpeed = defaultSpeed),
                    )
            ) {
                is AppResult.Success -> {
                    consecutivePeriodicFailures.value = 0
                    logger.debug { "Speed reset: book=${bookId.value}, speed=$defaultSpeed" }
                }

                is AppResult.Failure -> {
                    logger.warn { "Failed to reset speed for ${bookId.value}: ${r.error.message}" }
                    errorBus.emit(r.error)
                }
            }
        }
    }

    /**
     * Called when user explicitly changes this book's volume boost.
     * Marks this book as having a custom boost (not using universal default).
     */
    fun onVolumeBoostChanged(
        bookId: BookId,
        positionMs: Long,
        newBoostDb: Float,
    ) {
        scope.launch(places.askedNow(bookId)) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update =
                            PlaybackUpdate.VolumeBoost(
                                boostDb = newBoostDb,
                                custom = true,
                                positionMs = positionMs,
                            ),
                    )
            ) {
                is AppResult.Success -> {
                    logger.debug {
                        "Volume boost changed: book=${bookId.value}, boostDb=$newBoostDb"
                    }
                }

                is AppResult.Failure -> {
                    logger.warn {
                        "Failed to change volume boost for ${bookId.value}: ${r.error.message}"
                    }
                }
            }
        }
    }

    /**
     * Reset a book's volume boost to use the universal default.
     * Called when user explicitly resets to default.
     */
    fun onBoostReset(
        bookId: BookId,
        positionMs: Long,
        defaultBoostDb: Float,
    ) {
        scope.launch(places.askedNow(bookId)) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.BoostReset(defaultBoostDb = defaultBoostDb, positionMs = positionMs),
                    )
            ) {
                is AppResult.Success -> logger.debug { "Boost reset: book=${bookId.value}, boostDb=$defaultBoostDb" }
                is AppResult.Failure -> logger.warn { "Failed to reset boost for ${bookId.value}: ${r.error.message}" }
            }
        }
    }

    /**
     * Called when a refined loudness measurement arrives for this book.
     * Records the measurement only — never touches the custom-boost flag.
     */
    fun onMeasuredGain(
        bookId: BookId,
        positionMs: Long,
        gainDb: Float,
    ) {
        scope.launch(places.askedNow(bookId)) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.MeasuredGain(gainDb = gainDb, positionMs = positionMs),
                    )
            ) {
                is AppResult.Success -> {
                    logger.debug { "Measured gain recorded: book=${bookId.value}, gainDb=$gainDb" }
                }

                is AppResult.Failure -> {
                    logger.warn {
                        "Failed to record measured gain for ${bookId.value}: ${r.error.message}"
                    }
                }
            }
        }
    }

    /**
     * Save position immediately (blocking for critical saves): teardown, Close, a hidden tab, before error
     * handling — so position is never lost. A place inside the end credits of [durationMs] finishes the book
     * instead, and that write too has landed when this returns. An unknown duration (`<= 0`) only saves.
     */
    suspend fun savePositionNow(
        bookId: BookId,
        positionMs: Long,
        durationMs: Long,
    ) {
        val placeMs = placeToSave(bookId, positionMs, spendAtStart = false)
        if (isInEndCredits(positionMs, durationMs)) {
            closeListen()
            sessionState.update { _ -> SessionState.Idle }
            finishBook(bookId, finalPositionMs = durationMs)
            return
        }
        val speed =
            when (val s = sessionState.value) {
                is SessionState.Active -> s.speed
                is SessionState.Paused -> s.speed
                SessionState.Idle -> 1.0f
            }
        savePosition(bookId, placeMs, speed)
    }

    /**
     * Get resume position for a book.
     *
     * Reads the local Room row — kept current by
     * [com.calypsan.listenup.client.data.sync.domains.playbackPositionsDomain] (live
     * firehose events) and catch-up on reconnect. The synchronous HTTP read that
     * previously blocked ExoPlayer startup has been removed: `PlaybackService.prepare`
     * returns the server-authoritative resume position in the same call that signs the
     * stream URLs, so there is no need for a separate progress read at resume time.
     *
     * @param bookId Book to get resume position for
     * @return Position to resume from, or null if never played
     */
    open suspend fun getResumePosition(bookId: BookId): PlaybackPosition? {
        val result = places.read(bookId)
        return if (result is AppResult.Success) result.data else null
    }

    /**
     * Playback reports the end of the book. The guard lives HERE, not at the call sites: Android's
     * `STATE_ENDED`, iOS's book-ended handler and the shared player's `Ended` all arrive through this
     * method, and a player can report end-of-media on release or stop. Returns whether the signal
     * was accepted — when it was, the book is marked finished at its full [durationMs].
     *
     * @param positionMs where the listener actually was when the signal arrived
     * @param durationMs the book's total duration
     */
    @IgnorableReturnValue
    fun onBookFinished(
        bookId: BookId,
        positionMs: Long,
        durationMs: Long,
    ): Boolean {
        if (!FinishedPolicy.acceptsEndedSignal(positionMs, durationMs)) {
            logger.warn {
                "Ignoring end-of-book for ${bookId.value}: position=${positionMs}ms is not near the end " +
                    "(duration=${durationMs}ms)"
            }
            return false
        }
        markFinished(bookId, finalPositionMs = durationMs)
        return true
    }

    /**
     * A re-listen of a finished book is starting: clear the finished flag so this listen-through
     * resumes where the listener gets to, instead of taking the re-read branch (start at 0) on
     * every open. The earlier finish stays in the book's reading history on the server.
     */
    suspend fun startRelisten(bookId: BookId) {
        when (val r = save(bookId, PlaybackUpdate.Restart)) {
            is AppResult.Success -> logger.info { "Re-listen started: ${bookId.value}" }
            is AppResult.Failure -> logger.warn { "Failed to start re-listen for ${bookId.value}: ${r.error.message}" }
        }
    }

    private fun markFinished(
        bookId: BookId,
        finalPositionMs: Long,
    ) {
        closeListen()
        sessionState.update { _ -> SessionState.Idle }
        scope.launch(places.askedNow(bookId)) { finishBook(bookId, finalPositionMs) }
    }

    /** Record [bookId] finished at [finalPositionMs], suspending until the write has landed. */
    private suspend fun finishBook(
        bookId: BookId,
        finalPositionMs: Long,
    ) {
        logger.info { "Book finished: ${bookId.value}, finalPosition=$finalPositionMs" }

        // Clear only DELETED tombstones so a re-listen auto-downloads again (default stream +
        // download behavior). COMPLETED rows and their local files MUST survive — wiping them
        // here would orphan the multi-GB files on disk and force every future play to stream,
        // failing offline. This is the "finishing a book destroys its offline copy" fix.
        try {
            downloadRepository.deleteDeletedRecordsForBook(bookId.value)
            logger.debug { "Cleared DELETED download tombstones for finished book: ${bookId.value}" }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn { "Failed to clear download tombstones for ${bookId.value} (non-fatal): $e" }
        }

        // Mark book as complete. Routes through BookFinished (not markComplete) so the
        // stored row lands on the true final position — handleBookFinished sets positionMs,
        // markComplete never does, leaving the position up to one heartbeat behind the
        // end.
        when (
            val r =
                save(
                    bookId = bookId,
                    update = PlaybackUpdate.BookFinished(finalPositionMs = finalPositionMs),
                )
        ) {
            is AppResult.Success -> {
                logger.info { "Book marked complete: ${bookId.value}" }
            }

            is AppResult.Failure -> {
                logger.warn {
                    "Failed to mark book ${bookId.value} complete: ${r.error.message}"
                }
            }
        }
    }

    /**
     * Clear progress for a book (reset to beginning).
     */
    suspend fun clearProgress(bookId: BookId) {
        when (val r = positionRepository.delete(bookId)) {
            is AppResult.Success -> {
                logger.info { "Progress cleared for book: ${bookId.value}" }
            }

            is AppResult.Failure -> {
                logger.warn {
                    "Failed to clear progress for book ${bookId.value}: ${r.error.message}"
                }
            }
        }
    }

    /**
     * Get the current session's playback speed.
     * Returns 1.0 if no active session.
     */
    fun getCurrentSpeed(): Float =
        when (val s = sessionState.value) {
            is SessionState.Active -> s.speed
            is SessionState.Paused -> s.speed
            SessionState.Idle -> 1.0f
        }
}

/**
 * How far a reported position may sit from a rewound start and still be that start. Every caller reports at the
 * moment play begins, so the gap is only reporting jitter: a few ms on Android and iOS, and the web player
 * truncates to whole milliseconds. A deliberate move before Play (a skip, a chapter) lands seconds away.
 */
private const val START_MATCH_TOLERANCE_MS = 1_000L

/** An auto-rewound start: playback begins at [startMs], backed up from the saved [resumedFromMs]. */
private data class RewoundStart(
    val startMs: Long,
    val resumedFromMs: Long,
) {
    /** Whether a player reporting [positionMs] still sits at this start. */
    fun isAt(positionMs: Long): Boolean = abs(positionMs - startMs) <= START_MATCH_TOLERANCE_MS
}

/** A start each book is about to make, by the place it makes it at. The book's next start spends it, wherever it is. */
private class NotedStarts {
    private val places = atomic(emptyMap<BookId, Long>())

    fun note(
        bookId: BookId,
        positionMs: Long,
    ) = places.update { it + (bookId to positionMs) }

    /** Whether [bookId], starting at [positionMs], makes the start that was noted. */
    fun spend(
        bookId: BookId,
        positionMs: Long,
    ): Boolean {
        val notedMs = places.getAndUpdate { it - bookId }[bookId] ?: return false
        return abs(positionMs - notedMs) <= START_MATCH_TOLERANCE_MS
    }
}

/** How long this listen has lasted at [nowMs]; never negative, whatever the clock did. */
private fun SessionState.Active.playedForMs(nowMs: Long): Long = (nowMs - playbackStartedAt).coerceAtLeast(0L)
