package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId

/**
 * The player's Retry, offered to a surface that shows the loaded book outside the player: Book Detail's "Can't reach
 * your server" Retry is the player's own when it is about the book the player holds, so the two never disagree about
 * what Retry does.
 */
interface LoadedBookRetry {
    /**
     * Retry [bookId] as the player's Retry does (re-probe the server, prepare the book again and play it) when it is
     * the loaded book and a failure Retry can cure has stopped it. Returns whether it did; when it did not, the
     * caller's Retry is its own.
     */
    fun retryLoadedBook(bookId: BookId): Boolean
}
