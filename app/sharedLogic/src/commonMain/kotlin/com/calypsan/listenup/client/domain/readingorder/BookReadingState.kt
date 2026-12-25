package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.domain.BookProgress

/**
 * Where the reader is with a book, as far as picking the next one goes. It holds no position, so playing changes nothing
 * until the end credits: there each save moves [Finished.atMs], unless the book has been marked finished.
 */
internal sealed interface BookReadingState {
    /** Finished, at [atMs]: when it was marked finished, else when it was last played. */
    data class Finished(
        val atMs: Long,
    ) : BookReadingState

    /** Past the start and not finished, the way Continue Listening counts it: a book of unknown length is included. */
    data object InProgress : BookReadingState

    /** Not started, or put back to the start. */
    data object Unfinished : BookReadingState
}

/**
 * The reading state of a book of [durationMs] whose saved position is [positionMs].
 *
 * @param isPlaceInPart true when that place was reached in a part of the book, as an entry of its own in a reading
 *   order. It then says nothing about the book itself, which is finished only if it was marked so.
 */
internal fun bookReadingStateOf(
    positionMs: Long,
    durationMs: Long,
    isFinished: Boolean,
    finishedAtMs: Long?,
    lastPlayedAtMs: Long,
    isPlaceInPart: Boolean = false,
): BookReadingState =
    when {
        isPlaceInPart && !isFinished -> {
            BookReadingState.Unfinished
        }

        BookProgress.of(positionMs, durationMs, isFinished) is BookProgress.Finished -> {
            BookReadingState.Finished(finishedAtMs ?: lastPlayedAtMs)
        }

        positionMs > 0 -> {
            BookReadingState.InProgress
        }

        else -> {
            BookReadingState.Unfinished
        }
    }

/** This part's progress as picking the next entry sees it. */
internal fun PartProgress.toReadingState(): BookReadingState =
    when (this) {
        is PartProgress.Finished -> BookReadingState.Finished(atMs)
        is PartProgress.InProgress -> BookReadingState.InProgress
        is PartProgress.NotStarted -> BookReadingState.Unfinished
    }
