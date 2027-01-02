package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.core.BookId

/**
 * Puts a book back at its beginning for Book Detail, and the player with it when it has the book: left where it was, it
 * would save its old place over the new one.
 */
interface BookStartOver {
    /** "Restart from the beginning": a new listen of [bookId] starts now. */
    suspend fun restart(bookId: BookId): AppResult<Unit>

    /** "Mark as not started": the progress in [bookId] is gone. */
    suspend fun markNotStarted(bookId: BookId): AppResult<Unit>
}

/**
 * [BookStartOver] through the [session], which plays on from the beginning if it was playing, and stays quiet if not.
 *
 * Called on the player's thread, inside the tap: a browser only lets a page start sound there.
 */
internal class PlayerStartOver(
    private val session: PlayerSession,
    private val progressTracker: ProgressTracker,
    private val positions: PlaybackPositionRepository,
) : BookStartOver {
    override suspend fun restart(bookId: BookId): AppResult<Unit> = startOver(bookId) { positions.restartBook(bookId) }

    override suspend fun markNotStarted(bookId: BookId): AppResult<Unit> =
        startOver(bookId) { positions.discardProgress(bookId) }

    private suspend fun startOver(
        bookId: BookId,
        write: suspend () -> AppResult<Unit>,
    ): AppResult<Unit> {
        // A finish they gave before this must not land after it.
        progressTracker.heldFinish.saveNow()
        val standing = session.wayBack.standing?.takeIf { it.bookId == bookId }
        progressTracker.forgetStartOffset(bookId)
        // The whole book starts over, so a part of it that was loaded is left.
        val hasMoved = standing?.let { session.wayBack.moveBackTo(it.copy(positionMs = 0L, part = null)) } == true
        val written = progressTracker.places.startOver(bookId, keepsPlaying = hasMoved, write = write)
        if (standing != null && !hasMoved) {
            session.wayBack.returnTo(
                bookId = bookId,
                isPlaying = standing.isPlaying,
                playedAs = null,
                isAsPlaced = false,
            )
        }
        return written.await()
    }
}
