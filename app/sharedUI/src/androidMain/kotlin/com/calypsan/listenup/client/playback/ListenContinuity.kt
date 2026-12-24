package com.calypsan.listenup.client.playback

import androidx.media3.common.Player
import com.calypsan.listenup.core.BookId

/**
 * Tells a book that sounds again after waiting for audio, as on a slow network, from one that starts anew.
 *
 * The player reports both as not playing and then playing. In between it still means to play when it only waits, and
 * nothing has moved it. A listener's pause, a seek and the end of the book each make what follows a new start. A seek
 * is reported before the stop it causes, so it counts from then until the book sounds again. Main-thread only.
 */
internal class ListenContinuity {
    private var waitingBook: BookId? = null
    private var isBroken = false

    /** The listener or the system paused the player, or moved it: whatever sounds next is a new start. */
    fun broken() {
        isBroken = true
    }

    /** [bookId] stopped sounding on [player]. */
    fun stopped(
        bookId: BookId?,
        player: Player?,
    ) {
        val isWaiting = player != null && player.playWhenReady && player.playbackState != Player.STATE_ENDED
        waitingBook = bookId.takeIf { isWaiting }
    }

    /** [bookId] sounds. Answers whether it goes on with the listen that was waiting. */
    fun goesOn(bookId: BookId?): Boolean {
        val isSameListen = bookId != null && waitingBook == bookId && !isBroken
        waitingBook = null
        isBroken = false
        return isSameListen
    }
}
