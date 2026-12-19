package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId

/** Book Detail's "Can't reach your server" Retry, answered by the player: it alone knows what the listener asked for. */
interface LoadedBookRetry {
    /**
     * Ask the server again, for [bookId]'s page, and play [bookId] if the listener asked for that and never got it. A
     * book merely restored, paused, dismissed, or started by an assistant stays where it is.
     */
    fun retryServerFor(bookId: BookId)
}
