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
    scope: CoroutineScope,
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
    private val rewoundStarts = RewoundStarts()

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

    /** What the loaded book is played as, and so what each place is a place in. */
    val parts = PlayingParts()

    /** How long each book has been playing in the listens that have ended; [heardMs] adds the one under way. */
    private val heardBefore = atomic(emptyMap<BookId, Long>())

    /**
     * The preparer is starting [bookId] at [startMs], backed up by auto-rewind from the saved [resumedFromMs]
     * (equal to [startMs] when no rewind applied, which forgets any earlier note for the book). The rewind is
     * a start offset, never a saved position: a save made while the player still sits at [startMs] stores
     * [resumedFromMs] instead (see [RewoundStarts.placeToSave]). Without this, the start save stored the rewound value beside
     * the row's unchanged lastPlayedAt, and every process death before the next save rewound the book again
     * from it on the next start.
     *
     * A book paused here and prepared again now sits at [startMs] without the listener having moved it, so it has
     * still rested since it was paused: saving that place unplayed must not outrank what another device does next.
     *
     * The book starts again here, so what the player reports about it from now on is saved (see [PlaceGuard]).
     */
    internal fun noteStartOffset(
        bookId: BookId,
        startMs: Long,
        resumedFromMs: Long,
    ) {
        rewoundStarts.note(bookId, startMs = startMs, resumedFromMs = resumedFromMs)
        // What still sounds is what was chosen before, so a book that is playing keeps that until it starts again.
        if (listeningTo(bookId) == null) parts.started(bookId)
        places.started(bookId)
        sessionState.update { current ->
            val paused = (current as? SessionState.Paused)?.takeIf { it.bookId == bookId }
            paused?.copy(positionMs = startMs) ?: current
        }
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
    internal fun forgetStartOffsets() = rewoundStarts.forget()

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

    /** The listen under way, if there is one, is over where nobody saw it end: nothing plays any more. */
    internal fun endListen() {
        if (sessionState.value !is SessionState.Active) return
        closeListen()
        sessionState.value = SessionState.Idle
    }

    private suspend fun save(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> = places.save(bookId, update)

    /**
     * The player is letting go of [bookId] at [positionMs] (a Close). A book that was playing is paused there, so its
     * session does not outlive it: left playing, a later save of the book loaded again would count as listening.
     * [wasPlaying] is the player's own word for it, which counts even when the start was never reported here. A book
     * that was not playing has its resting place saved.
     *
     * What to save is decided before this returns, because the teardown that follows forgets the book's rewound
     * start (see [noteStartOffset]).
     */
    internal fun onClosed(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
        wasPlaying: Boolean,
    ) {
        if (wasPlaying || isListeningTo(bookId)) {
            onPlaybackPaused(bookId = bookId, positionMs = positionMs, speed = speed, durationMs = durationMs)
            return
        }
        saveRestingPlaceLater(bookId, restingPlace(bookId, positionMs, durationMs))
    }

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
        val start = openSession(bookId, positionMs, speed)
        places.later(bookId) { recordStart(start, durationMs) }
    }

    /**
     * [bookId] sounds again after only waiting for audio, as on a slow network or where the listener moved it, with no
     * pause between. The listen goes on, so a finished book stays finished, unless they jumped there from the history.
     */
    fun onPlaybackWentOn(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        val start = openSession(bookId, positionMs, speed)
        places.later(bookId) {
            recordStart(start.copy(isStillFinished = start.isStillFinished || !start.hasJumped), durationMs)
        }
    }

    /**
     * [onPlaybackStarted], suspending until the start is stored: for a teardown that finds a book playing whose start
     * was never reported, where the process may not outlive a launched save.
     */
    suspend fun onPlaybackStartedNow(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        recordStart(openSession(bookId, positionMs, speed), durationMs)
    }

    /** Whether [bookId] is playing, as far as this has been told. */
    fun isListeningTo(bookId: BookId): Boolean = listeningTo(bookId) != null

    /** Makes [bookId] the book being listened to from [positionMs], and answers what to store of that. */
    private fun openSession(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
    ): ReportedStart {
        val now = nowMillis()
        closeListen()
        parts.started(bookId)
        sessionState.value =
            SessionState.Active(
                bookId = bookId,
                playbackStartPositionMs = positionMs,
                playbackStartedAt = now,
                speed = speed,
            )
        logger.info { "🎧 LISTENING SESSION STARTED: book=${bookId.value}, position=$positionMs, speed=$speed" }
        val savedPositionMs = rewoundStarts.placeToSave(bookId, positionMs, spendAtStart = true)
        if (savedPositionMs != positionMs) {
            logger.info { "Start is an auto-rewind of $savedPositionMs: saving that, not the start" }
        }
        val jumpedMs = jumpedTo.take(bookId)
        return ReportedStart(
            bookId = bookId,
            positionMs = positionMs,
            saved = placeIn(bookId, savedPositionMs),
            speed = speed,
            isJump = jumpedMs != null && isSamePlace(positionMs, jumpedMs),
            hasJumped = jumpedMs != null,
            isStillFinished = stillFinishedAt.spend(bookId, positionMs) || partAt(bookId, positionMs) != null,
        )
    }

    /**
     * Stores [start], so the book appears in Continue Listening right away and even a brief session is tracked. Uses
     * PlaybackStarted (not PeriodicUpdate) so the handler can insert a new row when none exists (never-played book
     * first-play).
     */
    private suspend fun recordStart(
        start: ReportedStart,
        durationMs: Long,
    ) {
        val bookId = start.bookId
        if (!start.isStillFinished) {
            startRelistenIfPlayingAgain(
                bookId = bookId,
                positionMs = start.positionMs,
                durationMs = durationMs,
                savedPositionMs = start.saved.positionMs,
            )
        }
        when (
            val r =
                save(
                    bookId = bookId,
                    update =
                        PlaybackUpdate.PlaybackStarted(
                            positionMs = start.saved.positionMs,
                            speed = start.speed,
                            readingOrderEntryId = start.saved.entryId,
                        ),
                )
        ) {
            is AppResult.Success -> {
                consecutivePeriodicFailures.value = 0
                logger.debug { "Initial position recorded: book=${bookId.value}" }
                if (start.isJump) {
                    savePosition(bookId, start.saved.listenedTo(start.speed))
                }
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

    /**
     * Called when playback pauses/stops. Saves the position immediately — or, when the listener
     * stopped inside the end credits ([FinishedPolicy.isFinished] on [positionMs] of [durationMs]),
     * finishes the book: the credits are not the story, and no end-of-book signal will ever come.
     *
     * A pause of a book that is already paused (Android's service reports one when it stops itself after idling) is
     * not a new claim about where the listener is, so it is saved as the resting place it is.
     */
    open fun onPlaybackPaused(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        val now = nowMillis()
        val priorState = sessionState.value // capture for transition logging
        if ((priorState as? SessionState.Active)?.bookId == bookId) closeListen()
        sessionState.update { current ->
            if (current is SessionState.Active && current.bookId == bookId) {
                SessionState.Paused(
                    bookId = current.bookId,
                    playbackStartPositionMs = current.playbackStartPositionMs,
                    playbackStartedAt = current.playbackStartedAt,
                    positionMs = positionMs,
                    restingSince = now,
                    speed = current.speed,
                )
            } else {
                current
            }
        }

        logPausedTransition(bookId, positionMs, priorState)

        if (priorState is SessionState.Paused && priorState.bookId == bookId) {
            saveRestingPlaceLater(bookId, restingPlace(bookId, positionMs, durationMs))
            return
        }
        if (isInEndCredits(bookId, positionMs, durationMs)) {
            markFinished(bookId, finalPositionMs = durationMs)
            return
        }
        // A book loaded paused at its rewound start (web and desktop report the load as a pause) keeps the note.
        val place = placeToSave(bookId, positionMs)
        places.later(bookId) {
            // Save position immediately
            savePosition(bookId, place.listenedTo(speed))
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
        savedPositionMs: Long = positionMs,
    ) {
        if (durationMs <= 0L || FinishedPolicy.isFinished(positionMs, durationMs, flag = false)) return
        val stored = (positionRepository.get(bookId) as? AppResult.Success)?.data ?: return
        if (stored.isFinished) startRelisten(bookId, savedPositionMs)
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
        saveWherePlaying(bookId, positionMs, speed)
    }

    /** Saves [positionMs] like a tick, once [first] is done: whatever that writes, this place stands. */
    private fun saveWherePlaying(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        first: suspend () -> Unit = {},
    ) {
        val place = placeToSave(bookId, positionMs)
        places.later(bookId) {
            first()
            // Save position locally. Periodic (fires every 5-10s) — gated so a persistent
            // failure is surfaced once, not spammed every tick.
            savePosition(
                bookId = bookId,
                update = place.listenedTo(speed),
                isPeriodicTick = true,
            )
        }
    }

    /**
     * The listener moved the playhead to [positionMs]. A seek while playing is saved like a tick: the listener is
     * still listening, and the pause or the end of the book will decide. A seek while paused is where the book now
     * rests, so a place inside the end credits finishes it, as a pause there does.
     *
     * A jump from the history ([noteJump]) into a book that is playing makes no new start, so a finished book's
     * re-listen begins here instead (see [startRelistenIfPlayingAgain]). Any other seek leaves the finish alone.
     */
    fun onSeek(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        if (listeningTo(bookId) == null && isInEndCredits(bookId, positionMs, durationMs)) {
            markFinished(bookId, finalPositionMs = durationMs)
            return
        }
        noteResting(bookId, positionMs)
        val isJump = listeningTo(bookId) != null && jumpedTo.spend(bookId, positionMs)
        if (isJump && partAt(bookId, positionMs) == null) {
            saveWherePlaying(bookId, positionMs, speed) { startRelistenIfPlayingAgain(bookId, positionMs, durationMs) }
        } else {
            saveWherePlaying(bookId, positionMs, speed)
        }
    }

    /**
     * A paused [bookId] is at [positionMs]. When that is not where it was, the listener has moved it, and it has
     * rested there only since now. Not every platform reports such a move as it happens: Android's player can be
     * moved from a notification or a headset, so a save that finds it elsewhere is the first this hears of it.
     */
    private fun noteResting(
        bookId: BookId,
        positionMs: Long,
    ) {
        sessionState.update { current ->
            if (current is SessionState.Paused && current.bookId == bookId &&
                !isSamePlace(current.positionMs, positionMs)
            ) {
                current.copy(positionMs = positionMs, restingSince = nowMillis())
            } else {
                current
            }
        }
    }

    /** The session of [bookId] while it is playing; null when it is paused, or the session is another book's or none. */
    private fun listeningTo(bookId: BookId): SessionState.Active? =
        (sessionState.value as? SessionState.Active)?.takeIf { it.bookId == bookId }

    /**
     * The player's [positionMs] while [bookId] is playing, else null. A preference can change while the book rests,
     * and the player's place may then be behind another device, so it must not travel with the change.
     */
    private fun placeIfListening(
        bookId: BookId,
        positionMs: Long,
    ): Long? = placeIn(bookId, positionMs).positionMs.takeIf { listeningTo(bookId) != null }

    /** The part of [bookId] that was playing at [positionMs], or null when that is a place in the book itself. */
    private fun partAt(
        bookId: BookId,
        positionMs: Long,
    ): PlayingPart? = parts.heardAs(bookId)?.takeIf { it.holds(positionMs) }

    /** [positionMs] of [bookId] as it is kept: in a part, where that keeps its places ([PlayingPart.placeToSave]). */
    private fun placeIn(
        bookId: BookId,
        positionMs: Long,
    ): KeptPlace {
        val part = partAt(bookId, positionMs) ?: return KeptPlace(positionMs, entryId = null)
        return KeptPlace(part.placeToSave(positionMs), part.entryId.value)
    }

    /** The place to save for a player at [positionMs], which may still sit at a rewound start ([RewoundStarts]). */
    private fun placeToSave(
        bookId: BookId,
        positionMs: Long,
    ): KeptPlace = placeIn(bookId, rewoundStarts.placeToSave(bookId, positionMs, spendAtStart = false))

    /**
     * Whether a resting place of [positionMs] in a book of [durationMs] is inside its end credits. Every path that
     * persists a place the listener left the book at (a pause, a seek while paused, a save-now) asks this, so a
     * book left in its credits is finished however it was left: the credits are not the story, and no end-of-book
     * signal will ever come. Readers that see only the flag (the preparer, the player's phase) rely on it. The end of
     * the last part of a book is no finish of the book, so nowhere in a part is.
     */
    private fun isInEndCredits(
        bookId: BookId,
        positionMs: Long,
        durationMs: Long,
    ): Boolean =
        FinishedPolicy.isFinished(positionMs, durationMs, flag = false) && partAt(bookId, positionMs) == null

    /**
     * Save a place, described by [update], via the repository seam
     * ([PlaybackPositionRepository.savePlaybackState]).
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
     * @param update The place, and how much it claims to know
     * @param isPeriodicTick true when called from the 5-10s [onPositionUpdate] poll
     */
    private suspend fun savePosition(
        bookId: BookId,
        update: PlaybackUpdate,
        isPeriodicTick: Boolean = false,
    ) {
        when (val r = save(bookId, update)) {
            is AppResult.Success -> {
                consecutivePeriodicFailures.value = 0
                logger.info { "Position save done: book=${bookId.value}, $update" }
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

        val playingAtMs = placeIfListening(bookId, positionMs)
        places.later(bookId) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.Speed(positionMs = playingAtMs, speed = newSpeed, custom = true),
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

        val playingAtMs = placeIfListening(bookId, positionMs)
        places.later(bookId) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.SpeedReset(positionMs = playingAtMs, defaultSpeed = defaultSpeed),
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
        val playingAtMs = placeIfListening(bookId, positionMs)
        places.later(bookId) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update =
                            PlaybackUpdate.VolumeBoost(
                                boostDb = newBoostDb,
                                custom = true,
                                positionMs = playingAtMs,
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
        val playingAtMs = placeIfListening(bookId, positionMs)
        places.later(bookId) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.BoostReset(defaultBoostDb = defaultBoostDb, positionMs = playingAtMs),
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
        val playingAtMs = placeIfListening(bookId, positionMs)
        places.later(bookId) {
            when (
                val r =
                    save(
                        bookId = bookId,
                        update = PlaybackUpdate.MeasuredGain(gainDb = gainDb, positionMs = playingAtMs),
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
     *
     * None of those callers knows whether the book is playing, so this asks the session. A book that is playing is
     * where the listener is now. A book that is not has rested where it is for a while, and another device may have
     * moved on since, so its place counts from when it came to rest (see [PlaybackUpdate.RestingPlace]).
     */
    suspend fun savePositionNow(
        bookId: BookId,
        positionMs: Long,
        durationMs: Long,
    ) {
        val session = listeningTo(bookId)
        if (session == null) {
            saveRestingPlace(bookId, restingPlace(bookId, positionMs, durationMs))
            return
        }
        val place = placeToSave(bookId, positionMs)
        if (isInEndCredits(bookId, positionMs, durationMs)) {
            closeListen()
            sessionState.update { _ -> SessionState.Idle }
            finishBook(bookId, finalPositionMs = durationMs)
            return
        }
        savePosition(bookId, place.listenedTo(session.speed))
    }

    /** What [positionMs] of [durationMs] says about [bookId], which is not playing: where it rests, and since when. */
    private fun restingPlace(
        bookId: BookId,
        positionMs: Long,
        durationMs: Long,
    ): PlaybackUpdate.RestingPlace {
        noteResting(bookId, positionMs)
        val place = placeToSave(bookId, positionMs)
        val inEndCredits = isInEndCredits(bookId, positionMs, durationMs)
        val paused = (sessionState.value as? SessionState.Paused)?.takeIf { it.bookId == bookId }
        return PlaybackUpdate.RestingPlace(
            positionMs = if (inEndCredits) durationMs else place.positionMs,
            observedAt = paused?.restingSince,
            finished = inEndCredits,
            readingOrderEntryId = place.entryId,
        )
    }

    private fun saveRestingPlaceLater(
        bookId: BookId,
        place: PlaybackUpdate.RestingPlace,
    ) {
        places.later(bookId) { saveRestingPlace(bookId, place) }
    }

    private suspend fun saveRestingPlace(
        bookId: BookId,
        place: PlaybackUpdate.RestingPlace,
    ) {
        savePosition(bookId, place)
        // Newer listening may have kept the book unfinished, and then its download choices stand.
        if (place.finished && getResumePosition(bookId)?.isFinished == true) clearDeletedDownloads(bookId)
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
     * was accepted — when it was, the book is marked finished at its full [durationMs]. When it ended the last part of
     * the book instead, that part is over and the book is not finished.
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
        val part = partAt(bookId, positionMs)
        if (part == null) {
            markFinished(bookId, finalPositionMs = durationMs)
        } else {
            // The audio can run out a moment before the length the book is said to have.
            onPlaybackPaused(
                bookId = bookId,
                positionMs = if (part.endsInCredits) part.stopMs else positionMs,
                speed = getCurrentSpeed(),
                durationMs = durationMs,
            )
        }
        return true
    }

    /**
     * A re-listen of a finished book is starting at [positionMs]: clear the finished flag so this listen-through
     * resumes where the listener gets to, instead of taking the re-read branch (start at 0) on
     * every open. The earlier finish stays in the book's reading history on the server.
     */
    suspend fun startRelisten(
        bookId: BookId,
        positionMs: Long,
    ) {
        when (val r = save(bookId, PlaybackUpdate.Restart(positionMs))) {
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
        places.later(bookId) { finishBook(bookId, finalPositionMs) }
    }

    /** Record [bookId] finished at [finalPositionMs], suspending until the write has landed. */
    private suspend fun finishBook(
        bookId: BookId,
        finalPositionMs: Long,
    ) {
        logger.info { "Book finished: ${bookId.value}, finalPosition=$finalPositionMs" }

        clearDeletedDownloads(bookId)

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
     * Clear only the DELETED tombstones of a finished [bookId], so a re-listen auto-downloads again (default stream +
     * download behavior). COMPLETED rows and their local files MUST survive — wiping them here would orphan the
     * multi-GB files on disk and force every future play to stream, failing offline.
     */
    private suspend fun clearDeletedDownloads(bookId: BookId) {
        try {
            downloadRepository.deleteDeletedRecordsForBook(bookId.value)
            logger.debug { "Cleared DELETED download tombstones for finished book: ${bookId.value}" }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn { "Failed to clear download tombstones for ${bookId.value} (non-fatal): $e" }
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
 * How far apart two reported positions of a player nobody moved can be. The gap is only reporting jitter: a few ms on
 * Android and iOS, and the web player truncates to whole milliseconds. A deliberate move (a skip, a chapter) lands
 * seconds away.
 */
private const val SAME_PLACE_TOLERANCE_MS = 1_000L

private fun isSamePlace(
    positionMs: Long,
    otherMs: Long,
): Boolean = abs(positionMs - otherMs) <= SAME_PLACE_TOLERANCE_MS

/** An auto-rewound start: playback begins at [startMs], backed up from the saved [resumedFromMs]. */
private data class RewoundStart(
    val startMs: Long,
    val resumedFromMs: Long,
) {
    /** Whether a player reporting [positionMs] still sits at this start. */
    fun isAt(positionMs: Long): Boolean = isSamePlace(positionMs, startMs)
}

/** A place as it is kept: [positionMs] in the book, and the part it is in, null for the book itself. */
private data class KeptPlace(
    val positionMs: Long,
    val entryId: String?,
) {
    /** The save of someone listening here at [speed]. */
    fun listenedTo(speed: Float) =
        PlaybackUpdate.PeriodicUpdate(positionMs = positionMs, speed = speed, readingOrderEntryId = entryId)
}

/**
 * A start the player reported, at [positionMs], as it is to be stored.
 *
 * @property saved the place to save for it: where an auto-rewind backed up from, else [positionMs].
 * @property isJump whether the listener picked the place out of their history.
 * @property hasJumped whether they jumped into the book from there since it last sounded, wherever they went on to.
 * @property isStillFinished whether a finished book goes on from here, which is no re-listen: an undo sent it on, it
 * had only been waiting for audio, or only a part of it plays.
 */
private data class ReportedStart(
    val bookId: BookId,
    val positionMs: Long,
    val saved: KeptPlace,
    val speed: Float,
    val isJump: Boolean,
    val hasJumped: Boolean,
    val isStillFinished: Boolean,
)

/** Per book, the auto-rewound start its next play makes. */
private class RewoundStarts {
    private val starts = atomic(emptyMap<BookId, RewoundStart>())

    /** [bookId] is about to start at [startMs], backed up from [resumedFromMs]; the same place forgets an earlier note. */
    fun note(
        bookId: BookId,
        startMs: Long,
        resumedFromMs: Long,
    ) = starts.update { notes ->
        if (resumedFromMs == startMs) notes - bookId else notes + (bookId to RewoundStart(startMs, resumedFromMs))
    }

    fun forget() {
        starts.value = emptyMap()
    }

    /**
     * The position to save for [bookId] at [positionMs]: the position the rewind backed up from while the player
     * still sits at the book's rewound start, else [positionMs] as it is. A save anywhere else spends the note, a
     * place the listener moved to. A save at the start spends it only when [spendAtStart] — the start itself; a
     * pause, tick or save-now there leaves it for the first play, which is still the rewound start. Only
     * [bookId]'s own note is read or spent, so another book's start, pause or tick never touches it.
     */
    fun placeToSave(
        bookId: BookId,
        positionMs: Long,
        spendAtStart: Boolean,
    ): Long {
        var place = positionMs
        starts.update { notes ->
            val note = notes[bookId]
            val atStart = note?.takeIf { it.isAt(positionMs) }
            place = atStart?.resumedFromMs ?: positionMs
            if (note == null || (atStart != null && !spendAtStart)) notes else notes - bookId
        }
        return place
    }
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
        val notedMs = take(bookId) ?: return false
        return isSamePlace(positionMs, notedMs)
    }

    /** The place noted for [bookId], which this spends. */
    fun take(bookId: BookId): Long? = places.getAndUpdate { it - bookId }[bookId]
}

/** How long this listen has lasted at [nowMs]; never negative, whatever the clock did. */
private fun SessionState.Active.playedForMs(nowMs: Long): Long = (nowMs - playbackStartedAt).coerceAtLeast(0L)
