package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.core.ReadingOrderEntryId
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

/** Where a book was left, and when: in the part [entryId] of it, or in the book itself. */
internal data class SavedPlace(
    val positionMs: Long,
    val savedAtMs: Long,
    val entryId: ReadingOrderEntryId? = null,
)

/** The [SavedPlace] a stored position tells of, which names its part by [entryId]. */
internal fun savedPlaceOf(
    positionMs: Long,
    savedAtMs: Long,
    entryId: String?,
) = SavedPlace(positionMs, savedAtMs, entryId?.let(::ReadingOrderEntryId))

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
 * What someone set by hand on one part, or by getting to its end past what they didn't hear.
 *
 * @property finishedAtMs when they marked it as finished, or got to its end.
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
 *
 * @param entryId the part's entry, which the places reached in it name.
 */
internal fun partProgressOf(
    part: BookStretch,
    book: BookListening,
    mark: PartMark = PartMark(),
    isPlaying: Boolean = false,
    entryId: ReadingOrderEntryId? = null,
): PartProgress {
    val [heard, place] = book.countedIn(part, mark)

    // Discarding progress ends a finish by itself, so one that is still there is newer.
    val bookFinishedAt = book.finishedAtMs?.takeIf { mark.countsFromMs == null }
    val finishedAt = listOfNotNull(mark.finishedAtMs, bookFinishedAt, endingHeardAt(part, heard)).minOrNull()

    return when {
        finishedAt != null -> {
            PartProgress.Finished(finishedAt)
        }

        isPlaying || heard.map { it.stretch }.totalMs() > REWOUND_MS || place.isWellInto(part, entryId) -> {
            part.inProgressAt(lastPlaceIn(part, heard, place))
        }

        else -> {
            PartProgress.NotStarted
        }
    }
}

/**
 * Whether this is a place reached in the part [entryId] itself, further in than a rewind goes and short of its end,
 * which is marked as finished by whoever got there. What was heard is stored only at a pause, and the place while it
 * plays, so another device can know this first.
 */
private fun SavedPlace?.isWellInto(
    part: BookStretch,
    entryId: ReadingOrderEntryId?,
): Boolean =
    this != null && entryId != null && this.entryId == entryId &&
        positionMs > part.startMs + REWOUND_MS && positionMs < part.endMs - AT_THE_END_MS

/**
 * Where to go on in [part] when the listener picks it: the last place they reached inside it, or null when it starts at
 * its beginning, because there is none or they are done with it. A finished part they started again goes on too, until
 * they reach its ending.
 *
 * @param entryId the part's entry, which the places reached in it name.
 */
internal fun placeToGoOnFrom(
    part: BookStretch,
    book: BookListening,
    mark: PartMark,
    entryId: ReadingOrderEntryId? = null,
): Long? {
    val progress = partProgressOf(part, book, mark)
    val [heard, place] = book.countedIn(part, mark)
    if (progress is PartProgress.Finished) {
        return place
            ?.takeIf {
                it.savedAtMs > progress.atMs && it.isWellInto(part, entryId) && it.positionMs < part.endMs - ENDING_MS
            }?.positionMs
    }
    return lastPlaceIn(part, heard, place).takeIf { it > part.startMs }
}

/** When a part was heard, from its beginning on. */
internal data class HeardWhen(
    val startedAtMs: Long,
    val endedAtMs: Long,
)

/**
 * When the listener last heard [part], which they have finished: from the last time they began it, however far they had
 * come before. Null while it isn't finished, as once they have marked it so, or nothing heard of it counts.
 */
internal fun lastHeard(
    part: BookStretch,
    book: BookListening,
    mark: PartMark,
): HeardWhen? {
    if (partProgressOf(part, book, mark) !is PartProgress.Finished) return null
    val heard = book.countedIn(part, mark).spans
    if (heard.isEmpty()) return null
    val lastBegun = heard.filter { it.stretch.startMs <= part.startMs + REWOUND_MS }.maxOfOrNull { it.startedAtMs }
    return HeardWhen(
        startedAtMs = lastBegun ?: heard.minOf { it.startedAtMs },
        endedAtMs = heard.maxOf { it.endedAtMs },
    )
}

/** What was heard inside [part] and where the book was left, leaving out all from before the listener started afresh. */
private fun BookListening.countedIn(
    part: BookStretch,
    mark: PartMark,
): BookListening {
    val countsFrom = maxOf(mark.countsFromMs ?: 0, countsFromMs ?: 0)
    return copy(
        spans =
            spans
                .filter { it.startedAtMs >= countsFrom }
                .mapNotNull { span -> span.stretch.within(part)?.let { span.copy(stretch = it) } },
        place = place?.takeIf { it.savedAtMs >= countsFrom },
    )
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

/** How far through this part a listener is at [positionMs], a place in it. */
internal fun BookStretch.inProgressAt(positionMs: Long): PartProgress.InProgress =
    PartProgress.InProgress(
        positionMs = positionMs,
        percent = BookProgress.wholePercent(positionMs - startMs, lengthMs),
        remainingMs = (endMs - positionMs).coerceAtLeast(0),
    )
