package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.core.BookId
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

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

/** A scrub made while the book prepared ([PlayerSession.seekTo]) lands on the engine now that it holds the book. */
internal fun PlayerEngine.applySeekQueuedWhilePreparing(pendingStart: MutableStateFlow<PlaybackStart>) {
    val queued = pendingStart.value as? PlaybackStart.At ?: return
    pendingStart.value = PlaybackStart.Resume
    val lastMs = durationMs.value - 1
    seekTo(if (lastMs > 0) queued.positionMs.coerceIn(0L, lastMs) else queued.positionMs)
}
