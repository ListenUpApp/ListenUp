package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [PlayerSession]'s moves of the playhead: skips, chapters and seeks, on a book the engine holds and on one it doesn't
 * yet. While a part of the book plays, only a chapter picked from outside it leaves the part. Touched only on the player
 * scope.
 *
 * @property startLoad loads a book at a place.
 * @property loadFor the same, because the listener asked for the book anew.
 */
internal class PlayerMoves(
    private val engine: PlayerEngine,
    private val stage: StateFlow<SessionStage?>,
    private val pendingStart: MutableStateFlow<PlaybackStart>,
    private val readout: PlayerReadout,
    private val retries: PlayerRetry,
    private val part: PlayerPart,
    private val sleep: PlayerSleep,
    private val placeKeeper: PlaceLeftKeeper,
    private val loadedNow: () -> PlayerSessionState.Loaded?,
    private val startLoad: (BookId, PlaybackStart) -> Unit,
    private val loadFor: (BookId, PlaybackStart) -> Unit,
) {
    private val positionMs get() = readout.positionMs.value
    private val chapters get() = readout.chapters.value

    fun skipBy(
        seconds: Int,
        forward: Boolean,
    ) {
        val loaded = loadedNow() ?: return
        if (loaded.phase is PlayerPhase.Finished || loaded.phase is PlayerPhase.Preparing) return
        val duration = readout.durationMs.value
        if (duration <= 0) return
        val speed = readout.speed.value
        if (loaded.isEngineBound) {
            to(
                skipTargetMs(
                    currentPositionMs = positionMs,
                    seconds = seconds,
                    speed = speed,
                    totalDurationMs = duration,
                    forward = forward,
                ),
            )
        } else {
            val distanceMs = skipDistanceMs(seconds, speed)
            carry(PlaybackMove.Skip(if (forward) distanceMs else -distanceMs))
        }
    }

    fun toPreviousChapter() {
        if (movesThePlayhead()) {
            ChapterNavigation.previousStartMs(positionMs, chapters)?.let(::to)
        } else {
            carry(PlaybackMove.PreviousChapter)
        }
    }

    fun toNextChapter() {
        if (movesThePlayhead()) {
            val partEndMs = loadedNow()?.let { part.of(it.bookId) }?.stopMs
            (ChapterNavigation.nextStartMs(positionMs, chapters) ?: partEndMs)?.let(::to)
        } else {
            carry(PlaybackMove.NextChapter)
        }
    }

    /** The start of chapter [index], also out of the part that plays; an index the list no longer has is ignored. */
    fun toChapter(index: Int) {
        val startMs = chapters.getOrNull(index)?.startTime ?: return
        val loaded = loadedNow() ?: return
        val isInPart = part.of(loaded.bookId)?.holds(startMs) ?: true
        when {
            isInPart -> {
                to(startMs)
            }

            // Past its end, it takes a load to play again.
            loaded.phase != PlayerPhase.Finished && part.canGoOnAsBook(loaded, toMs = startMs) -> {
                part.goOnAsBook(loaded.bookId, fromMs = startMs)
                to(startMs)
            }

            // Nothing plays or is on its way there, so Play decides when it starts.
            part.isStopped(loaded) || loaded.isAtRest() -> {
                part.chooseBook(loaded.bookId)
                to(startMs)
            }

            else -> {
                part.leaveForBook(loaded.bookId)
                loadFor(loaded.bookId, PlaybackStart.At(startMs))
            }
        }
    }

    /** [PlayerSession.seekTo]. */
    fun to(positionMs: Long) {
        val loaded = loadedNow() ?: return
        val target = part.target(loaded.bookId, positionMs)
        val endsPart = part.endsAt(loaded.bookId, target)
        if (endsPart && loaded.phase is PlayerPhase.Finished) return
        val start = PlaybackStart.At(target, isGoingOn = retries.goesOn(loaded.bookId))
        retries.movedTo(loaded, start)
        placeKeeper.moved(loaded.bookId, fromMs = this.positionMs, toMs = target)
        when {
            loaded.phase is PlayerPhase.Finished -> {
                startLoad(loaded.bookId, start)
            }

            loaded.isEngineBound && !loaded.isStoppedByFailure(stage.value) -> {
                if (endsPart) {
                    // Silent first: closing a timer that fades out puts the volume back.
                    engine.pause()
                    // The listener ended it, so it was not the sleep timer.
                    sleep.close()
                }
                seekEngineTo(target)
            }

            else -> {
                pendingStart.value = start
            }
        }
    }

    /**
     * Seek the engine for a move the listener made. The sleep timer hears the chapter it lands in first, so an
     * end-of-chapter timer counts from there instead of taking the move for a chapter that ended.
     */
    fun seekEngineTo(positionMs: Long) {
        if (chapters.isNotEmpty()) {
            sleep.onUserMovedTo(chapterWindowAt(positionMs, chapters, readout.durationMs.value).index)
        }
        engine.seekTo(positionMs)
    }

    /** Whether a relative move seeks now: the engine holds the book, or it is finished (a move re-listens from there). */
    private fun movesThePlayhead(): Boolean {
        val loaded = loadedNow() ?: return false
        return loaded.isEngineBound || loaded.phase is PlayerPhase.Finished
    }

    /**
     * A relative move on a book that is not prepared: carried to Play, which replays it from the reconciled saved
     * position. Measured from this device's row alone it could resume from a stale place and overwrite another
     * device's newer progress (position is sacred).
     */
    private fun carry(move: PlaybackMove) {
        val loaded = loadedNow() ?: return
        if (loaded.phase is PlayerPhase.Preparing) return
        retries.takenBack()
        pendingStart.value =
            pendingStart.value.then(
                move = move,
                chapters = readout.roomChapters.value,
                durationMs = readout.roomDurationMs.value,
                part = part.of(loaded.bookId),
            )
    }
}

/** Whether nothing is loaded into the engine or on its way there. */
private fun PlayerSessionState.Loaded.isAtRest(): Boolean =
    !isEngineBound && phase != PlayerPhase.Preparing && phase != PlayerPhase.Finished

/**
 * Whether a failure has stopped this engine-bound book: it shows the failure, or a dismissed one halted it. Nothing
 * playable is behind it, so a seek is where Retry starts rather than an engine seek (#1743).
 */
internal fun PlayerSessionState.Loaded.isStoppedByFailure(stage: SessionStage?): Boolean =
    phase is PlayerPhase.Failed || (stage as? SessionStage.Engine)?.halted == true
