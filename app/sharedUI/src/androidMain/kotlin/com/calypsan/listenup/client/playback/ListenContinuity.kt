package com.calypsan.listenup.client.playback

import androidx.media3.common.Player
import com.calypsan.listenup.core.BookId

/**
 * Tells a book that sounds again after waiting for audio, as on a slow network, from one that starts anew.
 *
 * The player reports both as not playing and then playing. In between it still means to play when it only waits, and
 * nothing has moved it. A listener's pause, a seek and the end of the book each make what follows a new start. A seek
 * is reported before the stop it causes, so it counts from then until the book sounds again. The app moves the player
 * itself too, to rewind a little or to free one that is stuck, and that is no new start. Main-thread only.
 */
internal class ListenContinuity {
    private var waitingBook: BookId? = null
    private var isBroken = false

    /** Where the app is about to move the player to, until the player tells of it or of anything else. */
    private var ownSeek: Pair<Int, Long>? = null

    /** The listener or the system paused the player, or moved it: whatever sounds next is a new start. */
    fun broken() {
        isBroken = true
    }

    /** The app, not the listener, is about to move the player to [positionMs] in the file at [mediaItemIndex]. */
    fun appSeeks(
        mediaItemIndex: Int,
        positionMs: Long,
    ) {
        ownSeek = mediaItemIndex to positionMs
    }

    /**
     * The player was moved to [positionMs] in the file at [mediaItemIndex]: a new start, unless the app did it. The
     * place is compared so that a seek of the app's own that came to nothing can't hide one by the listener.
     */
    fun moved(
        mediaItemIndex: Int,
        positionMs: Long,
    ) {
        if (ownSeek != mediaItemIndex to positionMs) broken()
        ownSeek = null
    }

    /** [bookId] stopped sounding on [player]. */
    fun stopped(
        bookId: BookId?,
        player: Player?,
    ) {
        ownSeek = null
        val isWaiting = player != null && player.playWhenReady && player.playbackState != Player.STATE_ENDED
        waitingBook = bookId.takeIf { isWaiting }
    }

    /** [bookId] sounds. Answers whether it goes on with the listen that was waiting. */
    fun goesOn(bookId: BookId?): Boolean {
        val isSameListen = bookId != null && waitingBook == bookId && !isBroken
        waitingBook = null
        isBroken = false
        ownSeek = null
        return isSameListen
    }
}
