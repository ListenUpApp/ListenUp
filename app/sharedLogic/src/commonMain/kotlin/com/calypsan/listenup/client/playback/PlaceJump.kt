package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.core.BookId
import kotlin.math.abs

/**
 * Plays a book from a place the listener picked out of their history, and can take it back.
 *
 * A jump overwrites the place of the book it goes into, so the place is read first, and [JumpUndo] puts it back. A
 * process-lifetime object, like the [PlayerSession] it drives: an Undo still works after the screen that offered it
 * has gone.
 *
 * Called on the player's thread, inside the tap: a browser only lets a page start sound there.
 */
internal class PlaceJump(
    private val session: PlayerSession,
    private val progressTracker: ProgressTracker,
    private val positions: PlaybackPositionRepository,
) {
    /**
     * The place in [bookId] that playing it from [toMs] would lose, or null when none would be: it was never started,
     * it is finished, or it already stands there.
     */
    suspend fun placeLostBy(
        bookId: BookId,
        toMs: Long,
    ): Long? {
        val saved = (positions.get(bookId) as? AppResult.Success)?.data?.takeUnless { it.isFinished } ?: return null
        val standsAt = session.standing?.takeIf { it.bookId == bookId }?.positionMs ?: saved.positionMs
        return standsAt.takeIf { it > 0L && abs(it - toMs) > NEWER_POSITION_TOLERANCE_MS }
    }

    /** Play [bookId] from [toMs], and answer the way back. */
    fun jump(
        bookId: BookId,
        toMs: Long,
    ): JumpUndo {
        val before = session.standing
        val place = progressTracker.placeNow(bookId)
        session.playBook(bookId, toMs)
        return JumpUndo {
            val heldBefore = before?.takeIf { it.bookId == bookId && it.isHeld }
            if (heldBefore == null || !session.moveBackTo(heldBefore)) {
                val isStillLoaded = session.currentBookId == bookId
                progressTracker.putBack(bookId, place, livePositionMs = heldBefore?.positionMs)
                // Once the listener has moved on to another book, the player is theirs: only the place goes back.
                if (isStillLoaded) goBackTo(before, bookId)
            }
        }
    }

    private fun goBackTo(
        before: PlayerStanding?,
        jumpedInto: BookId,
    ) {
        when {
            before == null -> session.restOn(jumpedInto)
            before.isPlaying -> session.playBook(before.bookId, before.positionMs)
            else -> session.restOn(before.bookId)
        }
    }
}

/** Takes one jump back: see [PlaceJump]. Only the first [undo] does anything. */
class JumpUndo internal constructor(
    takeBack: () -> Unit,
) {
    private var pending: (() -> Unit)? = takeBack

    /** Put the book back where it was, and the player back to what it was doing. */
    fun undo() {
        val takeBack = pending ?: return
        pending = null
        takeBack()
    }
}
