package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.StateFlow

/**
 * The player as the listener left it for a jump.
 *
 * @property positionMs the engine's own playhead, or null when it did not hold the book: the saved place stands.
 * @property isPlaying whether audio was moving, or on its way.
 * @property isHeld whether the engine held the book ready, so a move needs no new prepare.
 */
internal data class PlayerStanding(
    val bookId: BookId,
    val positionMs: Long?,
    val isPlaying: Boolean,
    val isHeld: Boolean,
)

/**
 * [PlayerSession]'s part in undoing a jump ([PlaceJump]): how the player stands before one, and the way back to that.
 * Going back is the listener's doing, so it takes over ([takeOver]) whatever a caller had begun.
 *
 * @property seek moves the engine's playhead.
 * @property play loads a book afresh and plays it from its saved place.
 * @property rest holds a book at its saved place, ready for Play.
 */
internal class PlayerWayBack(
    private val engine: PlayerEngine,
    private val stage: StateFlow<SessionStage?>,
    private val loadedNow: () -> PlayerSessionState.Loaded?,
    private val takeOver: () -> Unit,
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
            )
        }

    /**
     * Move the book the engine holds back to [standing]. It is paused if it was paused then, and never started: a
     * listener who paused it since the jump wants it quiet. Answers false, having done nothing, when the engine no
     * longer holds the book ready to play.
     */
    fun moveBackTo(standing: PlayerStanding): Boolean {
        val positionMs = standing.positionMs ?: return false
        if (!loadedNow().resumesOnPlay(standing.bookId, stage.value)) return false
        takeOver()
        seek(positionMs)
        if (!standing.isPlaying) engine.pause()
        return true
    }

    /**
     * Go back to [bookId] at its saved place: playing it when [isPlaying], else at rest, ready for Play. It is always
     * loaded afresh, even when the engine holds it or is loading it: what the engine has is the jump's place.
     */
    fun returnTo(
        bookId: BookId,
        isPlaying: Boolean,
    ) {
        takeOver()
        if (!isPlaying) return rest(bookId)
        if (engine.loadedBookId.value == bookId) engine.pause()
        play(bookId)
    }
}
