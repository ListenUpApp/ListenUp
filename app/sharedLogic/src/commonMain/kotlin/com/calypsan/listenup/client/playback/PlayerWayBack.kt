package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.StateFlow

/**
 * The player as the listener left it for a jump.
 *
 * @property positionMs the engine's own playhead, or null when it did not hold the book: the saved place stands.
 * @property isPlaying whether audio was moving, or on its way.
 * @property isHeld whether the engine held the book ready, so a move needs no new prepare.
 * @property part the part of the book that was loaded, or null for the book itself.
 * @property chosenAtMs when the listener chose to play it as that.
 */
internal data class PlayerStanding(
    val bookId: BookId,
    val positionMs: Long?,
    val isPlaying: Boolean,
    val isHeld: Boolean,
    val part: PlayingPart?,
    val chosenAtMs: Long,
) {
    /**
     * Whether [place] says better than [part] what the book is to be played as: another device has listened to
     * something else of it since, or the whole book was finished.
     */
    fun isOutdatedBy(place: PlaybackPosition): Boolean =
        when {
            part != null && place.isFinishedSince(part) -> true
            place.effectiveLastPlayedAtMs <= chosenAtMs -> false
            else -> place.readingOrderEntryId != part?.run { entryId.value }
        }
}

/**
 * [PlayerSession]'s part in undoing a jump ([PlaceJump]): how the player stands before one, and the way back to that.
 *
 * @property takeOver going back is the listener's doing, so it takes over whatever a caller had begun. It is told the
 * book that plays on after it, or null when the player falls quiet.
 * @property seek moves the engine's playhead.
 * @property play loads a book afresh and plays on from its saved place, a finished one still finished.
 * @property rest holds a book at its saved place, ready for Play.
 */
internal class PlayerWayBack(
    private val engine: PlayerEngine,
    private val stage: StateFlow<SessionStage?>,
    private val loadedNow: () -> PlayerSessionState.Loaded?,
    private val part: PlayerPart,
    private val takeOver: (playing: BookId?) -> Unit,
    private val seek: (Long) -> Unit,
    private val play: (BookId) -> Unit,
    private val rest: (BookId) -> Unit,
) {
    /** The player as it is now, to come back to; null with nothing loaded. */
    val standing: PlayerStanding?
        get() {
            val loaded = loadedNow() ?: return null
            return PlayerStanding(
                bookId = loaded.bookId,
                positionMs = engine.positionMs.value.takeIf { loaded.isEngineBound },
                isPlaying = loaded.phase.isUnderWay,
                isHeld = loaded.resumesOnPlay(loaded.bookId, stage.value),
                part = part.of(loaded.bookId),
                chosenAtMs = part.chosenAtMs(loaded.bookId),
            )
        }

    /**
     * Move the book the engine holds back to [standing]. It is paused if it was paused then, and never started: a
     * listener who paused it since the jump wants it quiet. Answers false, having done nothing, when the engine no
     * longer holds the book ready to play.
     */
    fun moveBackTo(standing: PlayerStanding): Boolean {
        val positionMs = standing.positionMs ?: return false
        if (!isHeldReady(standing.bookId)) return false
        // The jump went into another part of the book, or out of one: only a load goes back to what it was played as.
        if (!part.isPlayedAs(standing.bookId, standing.part)) return false
        takeOver(standing.bookId.takeIf { standing.isPlaying })
        seek(positionMs)
        if (!standing.isPlaying) engine.pause()
        return true
    }

    /** Whether the engine can go on with [bookId] from anywhere. Only a Play starts one paused on its finish over. */
    private fun isHeldReady(bookId: BookId): Boolean {
        val loaded = loadedNow()
        val isPausedOnFinish =
            loaded?.bookId == bookId && loaded.isEngineBound && loaded.phase == PlayerPhase.Finished &&
                engine.phase.value == EnginePhase.PAUSED
        return isPausedOnFinish || loaded.resumesOnPlay(bookId, stage.value)
    }

    /**
     * Go back to [bookId] at its saved place: playing it when [isPlaying], else at rest, ready for Play. It is always
     * loaded afresh, even when the engine holds it or is loading it: what the engine has is the jump's place. It is
     * played as [playedAs] again, the part that was loaded then, or null for the book itself. With [isAsPlaced] the saved
     * place decides that instead, and [playedAs] is the part it is in, if that is known.
     */
    fun returnTo(
        bookId: BookId,
        isPlaying: Boolean,
        playedAs: PlayingPart?,
        isAsPlaced: Boolean,
    ) {
        takeOver(bookId.takeIf { isPlaying })
        if (isAsPlaced) part.goBackToPlace(bookId, playedAs) else part.goBackTo(bookId, playedAs)
        if (!isPlaying) return rest(bookId)
        if (engine.loadedBookId.value == bookId) engine.pause()
        play(bookId)
    }
}
