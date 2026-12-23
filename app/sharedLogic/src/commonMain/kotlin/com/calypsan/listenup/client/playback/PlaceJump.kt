package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.core.BookId
import kotlin.math.abs

/**
 * How much is heard at a new place before it is the listener's place in the book. Until then they are still looking
 * around, and Undo takes them back to where they were before the first of their jumps.
 */
internal const val HEARD_TO_SETTLE_MS = 60_000L

/**
 * Plays a book from a place the listener picked out of their history, and can take it back.
 *
 * A jump overwrites the place of the book it goes into, so the place is kept first, and [JumpUndo] puts it back.
 * Several jumps in one book share the place kept at the first ([HEARD_TO_SETTLE_MS]), and once that is put back the
 * others have nothing left to undo. A process-lifetime object, like the [PlayerSession] it drives: an Undo still works
 * after the screen that offered it has gone.
 *
 * Called on the player's thread, inside the tap: a browser only lets a page start sound there.
 */
internal class PlaceJump(
    private val session: PlayerSession,
    private val progressTracker: ProgressTracker,
    private val positions: PlaybackPositionRepository,
    private val server: PlaybackPrepareRepository,
) {
    private val places: PlaceGuard get() = progressTracker.places

    /** What can still be undone, oldest first. */
    private val undoPoints = mutableListOf<UndoPoint>()

    /**
     * The place in [bookId] that playing it from [toMs] would lose, or null when none would be: it was never started,
     * it is finished, or it already stands there. Asks the server too, briefly, for a place another device got to.
     */
    suspend fun placeLostBy(
        bookId: BookId,
        toMs: Long,
    ): Long? {
        val standing = session.standing?.takeIf { it.bookId == bookId }
        val here = (positions.get(bookId) as? AppResult.Success)?.data
        // A book playing here is wherever it is playing.
        val elsewhere =
            if (standing?.isPlaying == true) {
                null
            } else {
                (server.getPosition(bookId) as? AppResult.Success)?.data?.toPlace()
            }
        val place = newerPlace(here, elsewhere)?.takeUnless { it.isFinished } ?: return null
        val standsAt = standing?.playheadBeside(place) ?: place.positionMs
        return standsAt.takeIf { it > 0L && abs(it - toMs) > NEWER_POSITION_TOLERANCE_MS }
    }

    /** Play [bookId] from [toMs], and answer the way back. */
    fun jump(
        bookId: BookId,
        toMs: Long,
    ): JumpUndo {
        val point = undoPointFor(bookId)
        progressTracker.noteJump(bookId, toMs)
        session.playBook(bookId, toMs)
        return JumpUndo { if (point in undoPoints) goBackTo(point) }
    }

    /** The point the last jump into [bookId] made, while the listener has not settled there since; else a new one. */
    private fun undoPointFor(bookId: BookId): UndoPoint {
        val standing = session.standing
        val heardMs = progressTracker.heardMs(bookId)
        val open = undoPoints.lastOrNull { it.bookId == bookId && heardMs - it.heardMs < HEARD_TO_SETTLE_MS }
        if (open == null) {
            return UndoPoint(
                kept = places.placeBefore(bookId),
                standingInBook = standing?.takeIf { it.bookId == bookId },
                playerBefore = standing,
                heardMs = heardMs,
            ).also(undoPoints::add)
        }
        places.checkStillCurrent(open.kept)
        open.heardMs = heardMs
        // Another book has been on the player since: that is where this jump leaves from.
        if (standing?.bookId != bookId) open.playerBefore = standing
        return open
    }

    private fun goBackTo(point: UndoPoint) {
        // Going further back takes the later jumps into this book with it.
        val undone = undoPoints.dropWhile { it !== point }.filter { it.bookId == point.bookId }
        undoPoints.removeAll(undone)

        val isStillLoaded = session.currentBookId == point.bookId
        val playheadMs = point.playheadMs
        val movedBack = point.heldStanding?.let(session::moveBackTo) == true
        places.putBack(point.kept, livePositionMs = playheadMs, keepsPlaying = movedBack)
        // Once the listener has moved on to another book, the player is theirs: only the place goes back.
        if (movedBack || !isStillLoaded) return
        val before = point.playerBefore
        session.returnTo(before?.bookId ?: point.bookId, isPlaying = before?.isPlaying == true)
    }
}

/**
 * Where a listener was before they jumped into a book.
 *
 * @property kept the place the book had.
 * @property standingInBook the player as it stood in the same book, or null when it had another book or none.
 * @property playerBefore the player as it stood before the last jump that came from outside the book; null when empty.
 * @property heardMs how much of the book had been heard, in all, at the last jump into it.
 */
private class UndoPoint(
    val kept: PlaceBefore,
    val standingInBook: PlayerStanding?,
    var playerBefore: PlayerStanding?,
    var heardMs: Long,
) {
    val bookId: BookId get() = kept.bookId

    /** The playhead at the jump, where it knows better than the saved place; null where the saved place does. */
    val playheadMs: Long?
        get() = standingInBook?.takeIf { kept.fromElsewhere == null }?.playheadBeside(kept.saved)

    /**
     * Where to move the player when it still holds the book, or null when only a fresh load will do: the player had
     * another book, or none ready, or the place to go back to is a finish or came from another device.
     */
    val heldStanding: PlayerStanding?
        get() {
            val stoodHere =
                playerBefore?.bookId == bookId && kept.place?.isFinished != true && kept.fromElsewhere == null
            val held = standingInBook?.takeIf { it.isHeld && stoodHere } ?: return null
            return held.copy(positionMs = playheadMs ?: kept.saved?.positionMs)
        }
}

/**
 * This standing's playhead, unless the saved [place] knows better. A playing book is ahead of its last save. A paused
 * one was saved as it paused, so a row far from its playhead is newer: another device listened on.
 */
private fun PlayerStanding.playheadBeside(place: PlaybackPosition?): Long? =
    positionMs?.takeIf { isPlaying || place == null || abs(it - place.positionMs) <= NEWER_POSITION_TOLERANCE_MS }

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
