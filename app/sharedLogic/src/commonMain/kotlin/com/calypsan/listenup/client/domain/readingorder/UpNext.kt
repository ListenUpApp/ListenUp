package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId

/** How many Up next cards Home shows at most. */
internal const val MAX_UP_NEXT = 3

/**
 * The next entry in an order the reader follows: number [number] of [total] in it.
 *
 * @property seriesId the series page to open for the order.
 * @property part the part of [bookId] to go on to, or null for the whole book.
 */
internal data class UpNext(
    val orderId: ReadingOrderId,
    val orderName: String,
    val number: Int,
    val total: Int,
    val seriesId: SeriesId,
    val bookId: BookId,
    val part: ReadingOrderEntry.Part? = null,
)

/**
 * The book to read next in a list: the first in progress, else the first unfinished, else null. The one rule behind
 * Continue on a series page, Up next on Home, and the next book offered after a finished one.
 */
internal inline fun <T> List<T>.nextToRead(
    isInProgress: (T) -> Boolean,
    isFinished: (T) -> Boolean,
): T? = firstOrNull(isInProgress) ?: firstOrNull { !isFinished(it) }

/**
 * Up next on Home: the next entry of each order in [followed] with something finished, nothing in progress and one left
 * to read. The order with the most recent finish comes first. A book, or the same part of one, that two orders point to
 * belongs to the first of them.
 *
 * @param states the reader's books by id. One that isn't there is unfinished.
 * @param partStates the same for parts of books, by entry.
 */
internal fun upNextCards(
    followed: List<FollowedOrder>,
    states: Map<BookId, BookReadingState>,
    partStates: Map<ReadingOrderEntryId, BookReadingState> = emptyMap(),
): List<UpNext> {
    val read = ReadingStates(states, partStates)
    return followed
        .asSequence()
        .mapNotNull { order -> order.lastFinishedAt(read)?.let { order to it } }
        .sortedWith(
            compareByDescending<Pair<FollowedOrder, Long>> { [_, at] -> at }.thenBy(followedByName) { it.first },
        ).mapNotNull { [order, _] -> order.takeUnless { it.hasEntryInProgress(read) }?.next(read) }
        .distinctBy { it.bookId to it.part?.stretch }
        .take(MAX_UP_NEXT)
        .toList()
}

/**
 * The entry to go on to after the whole book [finished], from an order the reader follows that holds it: the one the
 * order's own page would continue with. An order with nothing in progress answers first, because that is the one with an
 * Up next card; after that they go by name. Null when they follow none, or have finished every one of them.
 */
internal fun nextAfter(
    finished: BookId,
    followed: List<FollowedOrder>,
    states: Map<BookId, BookReadingState>,
    partStates: Map<ReadingOrderEntryId, BookReadingState> = emptyMap(),
): UpNext? {
    val holding = followed.filter { order -> order.places.any { it.bookId == finished } }
    // Its own finish may not be saved yet, and finishes its parts too. When it was doesn't matter here.
    val parts = holding.flatMap { it.places }.filter { it.bookId == finished && it.part != null }
    return holding.next(
        ReadingStates(
            states + (finished to JUST_FINISHED),
            partStates + parts.associate { it.entryId to JUST_FINISHED },
        ),
    )
}

/** The entry to go on to after the part [finished] of a book, in the order that holds it, as [nextAfter] picks one. */
internal fun nextAfterPart(
    finished: ReadingOrderEntryId,
    followed: List<FollowedOrder>,
    states: Map<BookId, BookReadingState>,
    partStates: Map<ReadingOrderEntryId, BookReadingState>,
): UpNext? =
    followed
        .filter { order -> order.places.any { it.entryId == finished } }
        .next(ReadingStates(states, partStates + (finished to JUST_FINISHED)))

/** The name of an order the reader follows that the part [finished] was the last thing left in, or null. */
internal fun orderCompletedByPart(
    finished: ReadingOrderEntryId,
    followed: List<FollowedOrder>,
    states: Map<BookId, BookReadingState>,
    partStates: Map<ReadingOrderEntryId, BookReadingState>,
): String? {
    val read = ReadingStates(states, partStates + (finished to JUST_FINISHED))
    val holding = followed.filter { order -> order.places.any { it.entryId == finished } }.sortedWith(followedByName)
    return holding
        .takeIf { orders -> orders.all { order -> order.places.all { read.of(it) is BookReadingState.Finished } } }
        ?.firstOrNull()
        ?.run { order.name }
}

private val JUST_FINISHED = BookReadingState.Finished(atMs = 0)

/** Where the reader is with whole books, and with parts of them, which have a state of their own. */
private class ReadingStates(
    private val books: Map<BookId, BookReadingState>,
    private val parts: Map<ReadingOrderEntryId, BookReadingState>,
) {
    fun of(place: OrderPlace): BookReadingState? = if (place.part == null) books[place.bookId] else parts[place.entryId]
}

private val followedByName = compareBy<FollowedOrder>({ it.order.name.lowercase() }, { it.order.id.value })

private fun List<FollowedOrder>.next(states: ReadingStates): UpNext? =
    sortedWith(compareBy<FollowedOrder> { it.hasEntryInProgress(states) }.then(followedByName))
        .firstNotNullOfOrNull { it.next(states) }

private fun FollowedOrder.lastFinishedAt(states: ReadingStates): Long? =
    places.mapNotNull { (states.of(it) as? BookReadingState.Finished)?.atMs }.maxOrNull()

private fun FollowedOrder.hasEntryInProgress(states: ReadingStates): Boolean =
    places.any { states.of(it) is BookReadingState.InProgress }

private fun FollowedOrder.next(states: ReadingStates): UpNext? {
    val place =
        places.nextToRead(
            isInProgress = { states.of(it) is BookReadingState.InProgress },
            isFinished = { states.of(it) is BookReadingState.Finished },
        ) ?: return null
    val page = pageHolding(place.bookId) ?: return null
    return UpNext(
        orderId = order.id,
        orderName = order.name,
        number = place.number,
        total = total,
        seriesId = page,
        bookId = place.bookId,
        part = place.part,
    )
}
