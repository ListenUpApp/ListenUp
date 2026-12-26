package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether the loaded book is played as a part of it, and whether that part has reached its end. */
internal enum class PartStanding { None, UnderWay, Over }

/**
 * [PlayerSession]'s hold on the part it plays: what a choice or a move of the listener makes of it, and its end. The
 * session owns the commands; this answers for the part. Touched only on the player scope.
 */
internal class PlayerPart(
    private val parts: PlayingParts,
    private val engine: PlayerEngine,
    private val readout: PlayerReadout,
    private val sleep: PlayerSleep,
    private val nowMillis: () -> Long,
) {
    /** The part [bookId] plays as, or null for the book itself. */
    fun of(bookId: BookId): PlayingPart? = parts.of(bookId)

    /** Whether [part] is what its book plays as already. */
    fun isChosen(part: PlayingPart): Boolean = of(part.bookId)?.entryId == part.entryId

    /**
     * The listener picked [part]. What its book sounded as falls silent first, so that its last place is kept as what
     * it was, and no report of it is taken for the end of [part].
     */
    fun choose(part: PlayingPart) {
        if (!isChosen(part) && engine.loadedBookId.value == part.bookId) engine.pause()
        parts.choose(part.copy(chosenAtMs = nowMillis()))
    }

    /** The listener picked the book [bookId] itself. */
    fun chooseBook(bookId: BookId) = parts.chooseBook(bookId, nowMillis())

    /** What the engine holds goes on as the book [bookId] from [fromMs]. */
    fun goOnAsBook(
        bookId: BookId,
        fromMs: Long,
    ) {
        parts.goOnAsBook(bookId, nowMillis())
        if (engine.phase.value.isSounding) parts.playsOnAsBook(bookId, fromMs, readout.durationMs.value)
    }

    /** Restores [part] as what its book plays as, or the book itself with null: an undo goes back to that. */
    fun goBackTo(
        bookId: BookId,
        part: PlayingPart?,
    ) = if (part == null) chooseBook(bookId) else parts.choose(part.copy(chosenAtMs = nowMillis()))

    /**
     * Opens [bookId] itself while [part] of it is loaded, from [startAtMs] or else from where the listener is. Answers
     * where it has to be loaded, or null when it goes on as it stands. A place in the end credits belongs to the part
     * alone: the book would be finished there a moment later, so it starts where such a place is kept.
     */
    fun openBook(
        part: PlayingPart,
        startAtMs: Long?,
        loaded: PlayerSessionState.Loaded?,
    ): PlaybackStart? {
        val bookId = part.bookId
        val playheadMs = engine.positionMs.value
        val keptMs = part.placeToSave(playheadMs)
        val isHeld = loaded != null && loaded.bookId == bookId && loaded.isEngineBound
        val isFinished = readout.savedPosition.value?.isFinished == true
        val goesOnAsItStands =
            startAtMs == null && isHeld && keptMs == playheadMs && !part.isAtEnd(playheadMs) &&
                (loaded.phase.isUnderWay || !isFinished)
        if (goesOnAsItStands) {
            goOnAsBook(bookId, fromMs = playheadMs)
            return null
        }
        if (isHeld) engine.pause()
        chooseBook(bookId)
        return when {
            startAtMs != null -> PlaybackStart.At(startAtMs)
            isHeld && !isFinished -> PlaybackStart.At(keptMs)
            else -> PlaybackStart.Resume
        }
    }

    /** Where a move of the listener to [positionMs] takes [bookId]: no further than the ends of the part it plays as. */
    fun target(
        bookId: BookId,
        positionMs: Long,
    ): Long = of(bookId)?.clamp(positionMs) ?: positionMs.coerceAtLeast(0L)

    /** Whether [positionMs] is where the part [bookId] plays as ends. */
    fun endsAt(
        bookId: BookId,
        positionMs: Long,
    ): Boolean = of(bookId)?.isAtEnd(positionMs) == true

    /** Stops at the end of the part, however the player got there, and lets go of the sleep timer. For the session's lifetime. */
    suspend fun stopAtTheEnd() {
        var wasOver = false
        combine(readout.partStanding, parts.loaded, engine.phase) { standing, part, phase ->
            Triple(standing, part?.entryId, phase.isSounding)
        }.distinctUntilChanged().collect { [standing, _, isSounding] ->
            val part = parts.loaded.value
            // The playhead as it was read may be one from before a move or another start: the engine knows better.
            val isAtEnd =
                part != null && engine.loadedBookId.value == part.bookId && part.isAtEnd(engine.positionMs.value)
            val isOver = standing == PartStanding.Over && (isAtEnd || engine.phase.value == EnginePhase.ENDED)
            if (isOver && isSounding) {
                engine.pause()
                if (part != null && engine.positionMs.value != part.stopMs) engine.seekTo(part.stopMs)
            }
            if (isOver && !wasOver) sleep.close()
            wasOver = isOver
        }
    }
}

private val EnginePhase.isSounding: Boolean get() = this == EnginePhase.PLAYING || this == EnginePhase.BUFFERING
