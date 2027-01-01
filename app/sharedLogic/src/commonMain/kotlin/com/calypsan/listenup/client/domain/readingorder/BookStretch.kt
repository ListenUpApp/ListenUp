package com.calypsan.listenup.client.domain.readingorder

/** A stretch of one book, from [startMs] up to [endMs]. */
internal data class BookStretch(
    val startMs: Long,
    val endMs: Long,
) {
    val lengthMs: Long get() = endMs - startMs
}

/** What this stretch and [other] share, or null when they share nothing. */
internal fun BookStretch.within(other: BookStretch): BookStretch? =
    BookStretch(maxOf(startMs, other.startMs), minOf(endMs, other.endMs)).takeIf { it.lengthMs > 0 }

/** The same ground in order and without overlaps, so that nothing heard twice counts twice. */
internal fun List<BookStretch>.merged(): List<BookStretch> =
    buildList {
        for (next in this@merged.sortedBy { it.startMs }) {
            val last = lastOrNull()
            if (last == null || next.startMs > last.endMs) {
                add(next)
            } else {
                set(lastIndex, last.copy(endMs = maxOf(last.endMs, next.endMs)))
            }
        }
    }

/** Whether these stretches together hold all of [other]. */
internal fun List<BookStretch>.holdAllOf(other: BookStretch): Boolean =
    merged().any { it.startMs <= other.startMs && it.endMs >= other.endMs }

/** How much of the book these stretches hold together. */
internal fun List<BookStretch>.totalMs(): Long = merged().sumOf { it.lengthMs }
