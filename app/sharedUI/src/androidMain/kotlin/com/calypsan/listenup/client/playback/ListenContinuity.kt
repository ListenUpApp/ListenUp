package com.calypsan.listenup.client.playback

import androidx.media3.common.Player
import com.calypsan.listenup.core.BookId

/**
 * Tells a book that sounds again after waiting for audio, as on a slow network or after a seek, from one that starts
 * anew.
 *
 * The player reports both as not playing and then playing. In between it still means to play when it only waits. A
 * pause and the end of the book each make what follows a new start. Main-thread only.
 */
internal class ListenContinuity {
    private var waitingBook: BookId? = null

    /** The listener or the system paused the player: whatever sounds next is a new start. */
    fun broken() {
        waitingBook = null
    }

    /** [bookId] stopped sounding on [player]. */
    fun stopped(
        bookId: BookId?,
        player: Player?,
    ) {
        val isWaiting = player != null && player.playWhenReady && player.playbackState != Player.STATE_ENDED
        waitingBook = bookId.takeIf { isWaiting }
    }

    /** Whether [bookId] is silent only until its audio comes. */
    fun isWaiting(bookId: BookId?): Boolean = bookId != null && waitingBook == bookId

    /** [bookId] sounds. Answers whether it goes on with the listen that was waiting. */
    fun goesOn(bookId: BookId?): Boolean = isWaiting(bookId).also { waitingBook = null }
}
