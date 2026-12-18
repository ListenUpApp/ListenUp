package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.core.BookId
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

private val logger = KotlinLogging.logger {}

/** Remember [bookId] as this device's loaded book. Best-effort: a failed write never stops a book playing. */
internal suspend fun LoadedBookRepository.rememberLoaded(bookId: BookId) {
    try {
        setLoaded(bookId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.warn(e) { "Could not remember ${bookId.value} as the loaded book" }
    }
}

/**
 * A scrub made while the book prepared ([PlayerSession.seekTo]) lands on the engine now that it holds the book.
 * Answers the pending start left after: spent ([PlaybackStart.Resume]) once its seek is made, else [pending] as it was.
 */
internal fun PlayerEngine.applySeekQueuedWhilePreparing(pending: PlaybackStart): PlaybackStart {
    val queued = pending as? PlaybackStart.At ?: return pending
    val lastMs = durationMs.value - 1
    seekTo(if (lastMs > 0) queued.positionMs.coerceIn(0L, lastMs) else queued.positionMs)
    return PlaybackStart.Resume
}
