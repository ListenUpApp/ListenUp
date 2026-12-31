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

/** What is in the player: the whole [book], or the [part] of one. */
internal data class LoadedReading(
    val book: BookId? = null,
    val part: ReadingOrderEntryId? = null,
) {
    fun holds(place: OrderPlace): Boolean = if (place.part == null) place.bookId == book else place.entryId == part
}

/**
 * What of a book Home shows already, on its Continue listening shelf: one stretch of it when it is there as a part, else
 * the whole book.
 *
 * @property positionMs where the whole book was left, or null when that isn't known.
 */
internal data class OnTheShelf(
    val bookId: BookId,
    val stretch: BookStretch? = null,
    val positionMs: Long? = null,
) {
    /** Whether that is [place]. A book left inside a part is the same listening, so it is the part too. */
    fun shows(place: OrderPlace): Boolean {
        if (place.bookId != bookId) return false
        val part = place.part?.stretch
        return when {
            part == null || stretch != null -> part == stretch
            else -> positionMs == null || positionMs in part.startMs..<part.endMs
        }
    }
}

/**
 * Up next on Home: one entry of each order in [followed] that has been started and has one left to read. That is the
 * entry in progress, when the [shelf] doesn't have it: the shelf has one place in each book, so another part of the same
 * book takes it. An order whose entry in progress is on the shelf has no card. Nor has one with nothing but the [loaded]
 * entry in progress, which the player shows. With nothing in progress it is the first unfinished entry, once something
 * is finished. The order with the most recent finish comes first. A book, or the same part of one, that two orders point
 * to belongs to the first of them.
 *
 * @param states the reader's books by id. One that isn't there is unfinished.
 * @param partStates the same for parts of books, by entry.
 */
internal fun upNextCards(
    followed: List<FollowedOrder>,
    states: Map<BookId, BookReadingState>,
    partStates: Map<ReadingOrderEntryId, BookReadingState> = emptyMap(),
    shelf: List<OnTheShelf> = [],
    loaded: LoadedReading = LoadedReading(),
): List<UpNext> {
    val read = ReadingStates(states, partStates)
    return followed
        .sortedWith(compareByDescending<FollowedOrder> { it.lastFinishedAt(read) }.then(followedByName))
        .asSequence()
        .mapNotNull { it.offShelf(read, shelf, loaded) }
        .distinctBy { it.bookId to it.part?.stretch }
        .take(MAX_UP_NEXT)
        .toList()
}

/**
 * The entry to go on to after the whole book [finished], from an order the reader follows that holds it: the one the
 * order's own page would continue with. An order with nothing in progress answers first, because the others are being
 * read already; after that they go by name. Null when they follow none, or have finished every one of them.
 */
internal fun nextAfter(
    finished: BookId,
    followed: List<FollowedOrder>,
    states: Map<BookId, BookReadingState>,
    partStates: Map<ReadingOrderEntryId, BookReadingState> = emptyMap(),
): UpNext? {
    val holding = followed.filter { order -> order.places.any { it.bookId == finished } }
    // Its own finish may not be saved yet.
    return holding.next(
        ReadingStates(
            books = states + (finished to JUST_FINISHED),
            parts = partStates + holding.partsFinishedWith(finished),
        ),
    )
}

/** The states that the parts of [book] in these orders have once the whole of it is finished: it finishes them too. */
internal fun List<FollowedOrder>.partsFinishedWith(book: BookId): Map<ReadingOrderEntryId, BookReadingState> =
    flatMap { it.places }.filter { it.bookId == book && it.part != null }.associate { it.entryId to JUST_FINISHED }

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

/** Finished a moment ago, wherever nothing hangs on when that was. */
internal val JUST_FINISHED = BookReadingState.Finished(atMs = 0)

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

private fun FollowedOrder.next(states: ReadingStates): UpNext? =
    places
        .nextToRead(
            isInProgress = { states.of(it) is BookReadingState.InProgress },
            isFinished = { states.of(it) is BookReadingState.Finished },
        )?.let(::upNextAt)

/** The card this order has on Home beside the [shelf], as [upNextCards] says. */
private fun FollowedOrder.offShelf(
    states: ReadingStates,
    shelf: List<OnTheShelf>,
    loaded: LoadedReading,
): UpNext? {
    val inProgress = places.filter { states.of(it) is BookReadingState.InProgress }
    return when {
        inProgress.isEmpty() -> if (lastFinishedAt(states) == null) null else next(states)
        inProgress.any { place -> shelf.any { it.shows(place) } } -> null
        else -> inProgress.firstOrNull { !loaded.holds(it) }?.let(::upNextAt)
    }
}

private fun FollowedOrder.upNextAt(place: OrderPlace): UpNext? {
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
