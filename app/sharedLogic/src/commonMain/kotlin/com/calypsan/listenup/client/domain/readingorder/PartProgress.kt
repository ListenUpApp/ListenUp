package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.domain.BookProgress

/** A part's ending: hearing half of it finishes the part. A part shorter than this is all ending. */
private const val ENDING_MS = 2 * 60_000L

/** Resuming the next story after a night away plays this much of the one before, which mustn't start that one. */
private const val REWOUND_MS = 30_000L

/** The player stops a moment before a part's end, so a place this close to it is the end. */
private const val AT_THE_END_MS = 1_000L

/** One [stretch] of a book somebody heard without a break. */
internal data class HeardSpan(
    val stretch: BookStretch,
    val startedAtMs: Long,
    val endedAtMs: Long,
)

/** Where a book was left, and when. */
internal data class SavedPlace(
    val positionMs: Long,
    val savedAtMs: Long,
)

/**
 * What is known of someone's listening to one book.
 *
 * @property finishedAtMs when the whole book was finished; null when it isn't, or was started again since.
 * @property countsFromMs when they discarded their progress: listening begun earlier counts for no part of the book.
 */
internal data class BookListening(
    val spans: List<HeardSpan> = [],
    val place: SavedPlace? = null,
    val finishedAtMs: Long? = null,
    val countsFromMs: Long? = null,
)

/**
 * What someone set by hand on one part.
 *
 * @property finishedAtMs when they marked it as finished.
 * @property countsFromMs when they marked it as not finished although it had been heard: nothing heard earlier counts,
 *   nor does the book's finish. Recording a new finish of the book clears this, on the server and on the device. So while
 *   it is set, any finish the book has is the old one, whatever its date: a finish can be dated back, or stamped by a
 *   clock that runs ahead.
 */
internal data class PartMark(
    val finishedAtMs: Long? = null,
    val countsFromMs: Long? = null,
)

/** Where a listener is with one part of a book. */
internal sealed interface PartProgress {
    /** Heard to its end, marked as finished, or in a finished book. [atMs] is when the first of these happened. */
    data class Finished(
        val atMs: Long,
    ) : PartProgress

    /** Started, and [remainingMs] short of its end. [positionMs] is the place in the book to go on from. */
    data class InProgress(
        val positionMs: Long,
        val percent: Int,
        val remainingMs: Long,
    ) : PartProgress

    data object NotStarted : PartProgress
}

/**
 * Where a listener is with [part]. Worked out from the listening each time, so a part added today already knows what was
 * heard last year, and every device agrees.
 */
internal fun partProgressOf(
    part: BookStretch,
    book: BookListening,
    mark: PartMark = PartMark(),
    isPlaying: Boolean = false,
): PartProgress {
    val countsFrom = maxOf(mark.countsFromMs ?: 0, book.countsFromMs ?: 0)
    val heard =
        book.spans
            .filter { it.startedAtMs >= countsFrom }
            .mapNotNull { span -> span.stretch.within(part)?.let { span.copy(stretch = it) } }

    // Discarding progress ends a finish by itself, so one that is still there is newer.
    val bookFinishedAt = book.finishedAtMs?.takeIf { mark.countsFromMs == null }
    val finishedAt = listOfNotNull(mark.finishedAtMs, bookFinishedAt, endingHeardAt(part, heard)).minOrNull()

    return when {
        finishedAt != null -> {
            PartProgress.Finished(finishedAt)
        }

        isPlaying || heard.map { it.stretch }.totalMs() > REWOUND_MS -> {
            part.inProgressAt(lastPlaceIn(part, heard, book.place?.takeIf { it.savedAtMs >= countsFrom }))
        }

        else -> {
            PartProgress.NotStarted
        }
    }
}

/**
 * How far into [part] its listener is, when [place] was saved while they listened to it as an entry of its own; null when
 * there is nothing to go on with. Their latest listening decides, so a part, or a whole book, that they had finished
 * before and began again is in progress. It isn't at the part's start, where its end leaves the place, nor once half its
 * ending is past, nor when [mark] says something about the part since.
 */
internal fun progressWhereLeft(
    part: BookStretch,
    place: SavedPlace,
    mark: PartMark = PartMark(),
): PartProgress.InProgress? {
    val endingMs = minOf(ENDING_MS, part.lengthMs)
    val isInside = place.positionMs > part.startMs && place.positionMs < part.endMs - endingMs / 2
    val isMarkedSince = listOfNotNull(mark.finishedAtMs, mark.countsFromMs).any { it >= place.savedAtMs }
    return if (isInside && !isMarkedSince) part.inProgressAt(place.positionMs) else null
}

/** This mark once the part is marked as finished. */
internal fun PartMark.markedFinished(nowMs: Long): PartMark = copy(finishedAtMs = nowMs)

/**
 * This mark once [part] is marked as not finished. The part gets back the progress it had; when that alone would finish
 * it, everything before [nowMs] stops counting and it starts afresh.
 */
internal fun PartMark.markedNotFinished(
    part: BookStretch,
    book: BookListening,
    nowMs: Long,
): PartMark {
    val unmarked = copy(finishedAtMs = null)
    val isStillFinished = partProgressOf(part, book, unmarked) is PartProgress.Finished
    return if (isStillFinished) unmarked.copy(countsFromMs = nowMs) else unmarked
}

/** When enough of [part]'s ending had been [heard], in however many pieces; null when it hasn't. */
private fun endingHeardAt(
    part: BookStretch,
    heard: List<HeardSpan>,
): Long? {
    val ending = part.copy(startMs = maxOf(part.startMs, part.endMs - ENDING_MS))
    var pieces = emptyList<BookStretch>()
    return heard
        .sortedBy { it.endedAtMs }
        .firstOrNull { span ->
            val piece = span.stretch.within(ending) ?: return@firstOrNull false
            pieces = pieces + piece
            pieces.totalMs() * 2 >= ending.lengthMs
        }?.endedAtMs
}

/** The last place inside [part] that was heard or saved. Playing on past its end leaves no place inside it. */
private fun lastPlaceIn(
    part: BookStretch,
    heard: List<HeardSpan>,
    saved: SavedPlace?,
): Long =
    (heard.map { SavedPlace(it.stretch.endMs, it.endedAtMs) } + listOfNotNull(saved))
        .filter { it.positionMs >= part.startMs && it.positionMs < part.endMs - AT_THE_END_MS }
        .maxByOrNull { it.savedAtMs }
        ?.positionMs
        ?: part.startMs

private fun BookStretch.inProgressAt(positionMs: Long): PartProgress.InProgress =
    PartProgress.InProgress(
        positionMs = positionMs,
        percent = BookProgress.wholePercent(positionMs - startMs, lengthMs),
        remainingMs = (endMs - positionMs).coerceAtLeast(0),
    )
