package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId

/** How many Up next cards Home shows at most. */
internal const val MAX_UP_NEXT = 3

/**
 * The next book in an order the reader follows: number [number] of [total] in it.
 *
 * @property seriesId the series page to open for the order.
 */
internal data class UpNext(
    val orderId: ReadingOrderId,
    val orderName: String,
    val number: Int,
    val total: Int,
    val seriesId: SeriesId,
    val bookId: BookId,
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
 * Up next on Home: the next book of each order in [followed] with a finished book, none in progress and one left to
 * read. The order with the most recent finish comes first. A book two orders point to belongs to the first of them.
 *
 * @param states the reader's books by id. One that isn't there is unfinished.
 */
internal fun upNextCards(
    followed: List<FollowedOrder>,
    states: Map<BookId, BookReadingState>,
): List<UpNext> =
    followed
        .asSequence()
        .mapNotNull { order -> order.lastFinishedAt(states)?.let { order to it } }
        .sortedWith(
            compareByDescending<Pair<FollowedOrder, Long>> { [_, at] -> at }.thenBy(followedByName) { it.first },
        ).mapNotNull { [order, _] -> order.takeUnless { it.hasBookInProgress(states) }?.next(states) }
        .distinctBy { it.bookId }
        .take(MAX_UP_NEXT)
        .toList()

/**
 * The book to go on to after [finished], from an order the reader follows that holds it: the one the order's own page
 * would continue with. An order with nothing in progress answers first, because that is the one with an Up next card;
 * after that they go by name. Null when they follow none, or have finished every one of them.
 */
internal fun nextAfter(
    finished: BookId,
    followed: List<FollowedOrder>,
    states: Map<BookId, BookReadingState>,
): UpNext? {
    // Its own finish may not be saved yet. When it was doesn't matter here.
    val read = states + (finished to BookReadingState.Finished(atMs = 0))
    return followed
        .filter { order -> order.places.any { it.bookId == finished } }
        .sortedWith(compareBy<FollowedOrder> { it.hasBookInProgress(read) }.then(followedByName))
        .firstNotNullOfOrNull { it.next(read) }
}

private val followedByName = compareBy<FollowedOrder>({ it.order.name.lowercase() }, { it.order.id.value })

private fun FollowedOrder.lastFinishedAt(states: Map<BookId, BookReadingState>): Long? =
    places.mapNotNull { (states[it.bookId] as? BookReadingState.Finished)?.atMs }.maxOrNull()

private fun FollowedOrder.hasBookInProgress(states: Map<BookId, BookReadingState>): Boolean =
    places.any { states[it.bookId] is BookReadingState.InProgress }

private fun FollowedOrder.next(states: Map<BookId, BookReadingState>): UpNext? {
    val place =
        places.nextToRead(
            isInProgress = { states[it.bookId] is BookReadingState.InProgress },
            isFinished = { states[it.bookId] is BookReadingState.Finished },
        ) ?: return null
    val page = pageHolding(place.bookId) ?: return null
    return UpNext(
        orderId = order.id,
        orderName = order.name,
        number = place.number,
        total = total,
        seriesId = page,
        bookId = place.bookId,
    )
}
