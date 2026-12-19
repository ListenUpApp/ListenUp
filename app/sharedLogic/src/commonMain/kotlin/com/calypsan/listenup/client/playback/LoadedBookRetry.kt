package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId

/**
 * Book Detail's "Can't reach your server" Retry, answered by the player: when it is about the book the player holds and
 * a Play the listener asked for is what stopped that book, it is the player's own Retry, so the page and the player
 * never disagree about what Retry does.
 */
interface LoadedBookRetry {
    /**
     * Ask the server again, for [bookId]'s page. When [bookId] is the loaded book and a Play of it was refused for lack
     * of a server or failed, also prepare it again and play it. Nothing the listener did not ask for starts: a book
     * merely restored, paused, or whose error was dismissed stays where it is.
     */
    fun retryServerFor(bookId: BookId)
}
