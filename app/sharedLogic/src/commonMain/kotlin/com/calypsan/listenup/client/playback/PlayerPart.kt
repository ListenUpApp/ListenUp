package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    private val stage: StateFlow<SessionStage?>,
    private val readout: PlayerReadout,
    private val sleep: PlayerSleep,
    private val nowMillis: () -> Long,
) {
    /** The part [bookId] plays as, or null for the book itself. */
    fun of(bookId: BookId): PlayingPart? = parts.of(bookId)

    /** [PlayingParts.chosenAtMs]. */
    fun chosenAtMs(bookId: BookId): Long = parts.chosenAtMs(bookId)

    /** Whether [part] is what its book plays as already. */
    fun isChosen(part: PlayingPart): Boolean = of(part.bookId)?.entryId == part.entryId

    /** Whether a failure has stopped [loaded], so that only a load plays it again. */
    fun isStopped(loaded: PlayerSessionState.Loaded): Boolean = loaded.isStoppedByFailure(stage.value)

    /**
     * The listener picked [part]. What its book sounded as falls silent first, so that its last place is kept as what
     * it was, and no report of it is taken for the end of [part].
     */
    fun choose(part: PlayingPart) {
        if (!isChosen(part) && engine.loadedBookId.value == part.bookId) engine.pause()
        parts.choose(part.copy(chosenAtMs = nowMillis()))
    }

    /** Whether the whole of [bookId], and not only the part that it is played as, is over. */
    fun isBookOver(bookId: BookId): Boolean {
        val part = of(bookId) ?: return false
        return readout.savedPosition.value
            ?.takeIf { it.bookId == bookId.value }
            ?.isFinishedSince(part) == true
    }

    /** What Play plays, for whoever asks before it is pressed. */
    fun choice(
        heldBook: HeldBookResume,
        loadedNow: () -> PlayerSessionState.Loaded?,
        pendingStart: StateFlow<PlaybackStart>,
    ) = PlayChoice(
        parts = parts,
        heldBook = heldBook,
        loadedNow = loadedNow,
        stage = stage,
        pendingStart = pendingStart,
    )

    /** The listener picked the book [bookId] itself. */
    fun chooseBook(bookId: BookId) = parts.chooseBook(bookId, nowMillis())

    /** The player turns to [bookId], whatever that is played as. */
    fun turnTo(bookId: BookId) = parts.turnTo(bookId)

    /** The listener picked the book [bookId] itself, and it has to be loaded: the part of it falls silent first. */
    fun leaveForBook(bookId: BookId) {
        if (engine.loadedBookId.value == bookId) engine.pause()
        chooseBook(bookId)
    }

    /** Whether [part] of [bookId], or the book itself with null, is what is chosen and what the engine has. */
    fun isPlayedAs(
        bookId: BookId,
        part: PlayingPart?,
    ): Boolean = of(bookId)?.entryId == part?.entryId && parts.heldAs(bookId)?.entryId == part?.entryId

    /**
     * Whether the engine can go on as the book itself with the audio it has, from [toMs]. A place in the end credits
     * belongs to the part alone, the player's own included: the book would be finished there a moment later. And a new
     * listen of a finished book begins with a start, which only audio that sounds, or a load, makes.
     */
    fun canGoOnAsBook(
        loaded: PlayerSessionState.Loaded,
        toMs: Long,
    ): Boolean {
        val part = of(loaded.bookId) ?: return true
        if (!loaded.isEngineBound || isStopped(loaded)) return false
        val startsNoListen = readout.savedPosition.value?.isFinished == true && !loaded.phase.isUnderWay
        return !startsNoListen && part.canGoOnAsTheBook(engine.positionMs.value) && part.canGoOnAsTheBook(toMs)
    }

    /** What the engine holds goes on as the book [bookId] from [fromMs]. */
    fun goOnAsBook(
        bookId: BookId,
        fromMs: Long,
    ) {
        parts.goOnAs(bookId, part = null, atMs = nowMillis())
        // No start is reported of audio that sounds already.
        if (engine.phase.value.isSounding) parts.onBookPlaysOn(bookId, fromMs, readout.durationMs.value)
    }

    /**
     * The part [picked] is the one the engine has, and goes on to where it ends now: that may have been edited. Answers
     * false, having done nothing, when the player is not inside it any more.
     */
    fun goOnAs(picked: PlayingPart): Boolean {
        val playheadMs = engine.positionMs.value
        if (!isPlayedAs(picked.bookId, picked) || playheadMs < picked.startMs ||
            picked.isAtEnd(playheadMs)
        ) {
            return false
        }
        val nowMs = nowMillis()
        parts.goOnAs(picked.bookId, picked.copy(chosenAtMs = nowMs), atMs = nowMs)
        return true
    }

    /** Restores [part] as what its book plays as, or the book itself with null: an undo goes back to that. */
    fun goBackTo(
        bookId: BookId,
        part: PlayingPart?,
    ) = if (part == null) chooseBook(bookId) else parts.choose(part.copy(chosenAtMs = nowMillis()))

    /** Goes back to [bookId] as its saved place says, which is in [part], or in none that is known with null. */
    fun goBackToPlace(
        bookId: BookId,
        part: PlayingPart?,
    ) = parts.goBackToPlace(bookId, part)

    /**
     * Opens the book itself while [part] of it is loaded, from [startAtMs] or else from where the listener is. Answers
     * where it has to be loaded, or null when Play goes on with it as it stands.
     */
    fun openBook(
        part: PlayingPart,
        startAtMs: Long?,
        loaded: PlayerSessionState.Loaded?,
    ): PlaybackStart? {
        val bookId = part.bookId
        val held = loaded?.takeIf { it.bookId == bookId && it.isEngineBound }
        if (startAtMs == null && held != null) {
            val playheadMs = engine.positionMs.value
            if (isStopped(held)) {
                chooseBook(bookId)
                return null
            }
            if (!part.isAtEnd(playheadMs) && canGoOnAsBook(held, toMs = playheadMs)) {
                goOnAsBook(bookId, fromMs = playheadMs)
                return null
            }
        }
        leaveForBook(bookId)
        val isFinished = readout.savedPosition.value?.isFinished == true
        return when {
            startAtMs != null -> PlaybackStart.At(startAtMs)
            held != null && !isFinished -> PlaybackStart.At(part.placeToSave(engine.positionMs.value))
            else -> PlaybackStart.Resume
        }
    }

    /** Once the whole of [bookId] is over, opens the book instead of the part of it that is loaded, as [openBook] does. */
    fun openBookIfOver(
        bookId: BookId,
        loaded: PlayerSessionState.Loaded?,
    ): PlaybackStart? = of(bookId)?.takeIf { isBookOver(bookId) }?.let { openBook(it, startAtMs = null, loaded) }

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

    /** Calls [onAnother] once another book is loaded, or the same one as another part. For the session's lifetime. */
    suspend fun followWhatIsLoaded(onAnother: () -> Unit) {
        combine(readout.stageBookId, parts.loaded) { bookId, part -> bookId to part?.entryId }
            .distinctUntilChanged()
            .collect { onAnother() }
    }

    /** Whether the sleep timer was up as the part ended. False again once it plays on. */
    val endedWithTimer: StateFlow<Boolean>
        field = MutableStateFlow(false)

    /** Stops at the end of the part, however the player got there, and lets go of the sleep timer. For the session's lifetime. */
    suspend fun stopAtTheEnd() {
        var wasOver = false
        combine(readout.partStanding, parts.loaded, engine.phase) { standing, part, phase ->
            Triple(standing, part?.entryId, phase.isSounding)
        }.distinctUntilChanged().collect { [standing, _, isSounding] ->
            // Audio of something else, which the next queue is about to replace, has an end of its own.
            val part = parts.loaded.value?.takeIf { isPlayedAs(it.bookId, it) }
            // The playhead as it was read may be one from before a move or another start: the engine knows better.
            val isAtEnd =
                part != null && engine.loadedBookId.value == part.bookId && part.isAtEnd(engine.positionMs.value)
            val isOver = standing == PartStanding.Over && (isAtEnd || engine.phase.value == EnginePhase.ENDED)
            if (isOver && isSounding) {
                engine.pause()
                if (part != null && engine.positionMs.value != part.stopMs) engine.seekTo(part.stopMs)
            }
            if (isOver != wasOver) endedWithTimer.value = isOver && sleep.isUpAtTheEnd
            if (isOver && !wasOver) sleep.close()
            wasOver = isOver
        }
    }
}

internal val EnginePhase.isSounding: Boolean get() = this == EnginePhase.PLAYING || this == EnginePhase.BUFFERING
