package com.calypsan.listenup.client.domain.readingorder

/**
 * The longest stretch outside the finished parts that still counts as covered. A collection's preface and essays stay
 * under it; most stories don't.
 */
private const val LONGEST_GAP_MS = 15 * 60_000L

/**
 * True when [finishedParts] cover a book of [bookDurationMs] apart from its preface, essays and credits, so that it is
 * worth asking whether the whole book is finished. It goes by time, because a book's chapters may have no names.
 */
internal fun partsCoverBook(
    finishedParts: List<BookStretch>,
    bookDurationMs: Long,
): Boolean {
    if (finishedParts.isEmpty() || bookDurationMs <= 0) return false
    val covered = finishedParts.merged()
    val gapStarts = [0L] + covered.map { it.endMs }
    val gapEnds = covered.map { it.startMs } + bookDurationMs
    return gapStarts.zip(gapEnds).all { [start, end] -> end - start <= LONGEST_GAP_MS }
}
