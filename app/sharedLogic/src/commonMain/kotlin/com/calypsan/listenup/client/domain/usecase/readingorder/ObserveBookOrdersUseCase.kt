package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.domain.model.BookOrders
import com.calypsan.listenup.client.domain.readingorder.BookInOrder
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderResolver
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * The reading orders that hold a book or parts of it, live from Room. Listening only changes which of its parts is named
 * first. The library's series hierarchy is read only for a book some order names.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ObserveBookOrdersUseCase(
    private val readingOrderRepository: ReadingOrderRepository,
    private val seriesRepository: SeriesRepository,
) {
    operator fun invoke(bookId: String): Flow<BookOrders> {
        val id = BookId(bookId)
        return readingOrderRepository
            .observeReadingOrders()
            .flatMapLatest { readingOrders ->
                if (readingOrders.orders.none { order -> order.entries.any { it.bookId == id } }) {
                    flowOf(BookOrders())
                } else {
                    seriesRepository
                        .observeHierarchy()
                        .flatMapLatest { ReadingOrderResolver(it, readingOrders).observeBookOrders(id) }
                }
            }.distinctUntilChanged()
            .flowOn(IODispatcher) // places every order in the library's hierarchy: keep it off the collector (Main).
    }

    private fun ReadingOrderResolver.observeBookOrders(bookId: BookId): Flow<BookOrders> {
        val orders = ordersOf(bookId)
        val parts = (orders.followed + orders.others).flatMap { it.parts }
        val progress = if (parts.isEmpty()) flowOf(emptyMap()) else readingOrderRepository.observePartProgress(parts)
        return progress.map { known ->
            val finished = known.filterValues { it is PartProgress.Finished }.keys
            BookOrders(
                lines = orders.followed.map { it.toLine(finished) },
                others = orders.others.map { toRow(it, finished) },
            )
        }
    }
}

/** The names of the parts, those still to hear first. */
private fun BookInOrder.partNames(finished: Set<ReadingOrderEntryId>): List<String> {
    val [done, toHear] = parts.partition { it.id in finished }
    return (toHear + done).map { it.name }
}

private fun BookInOrder.toLine(finished: Set<ReadingOrderEntryId>) =
    BookOrderLine(
        orderId = order.id.value,
        orderName = order.name,
        number = number,
        total = total,
        seriesId = seriesId.value,
        parts = partNames(finished),
    )

private fun ReadingOrderResolver.toRow(
    place: BookInOrder,
    finished: Set<ReadingOrderEntryId>,
) = BookOrderRow(
    orderId = place.order.id.value,
    orderName = place.order.name,
    makerName = place.order.makerName,
    number = place.number,
    total = place.total,
    seriesId = place.seriesId.value,
    seriesName = seriesName(place.seriesId),
    followingOn = place.followedElsewhere?.let(::seriesName),
    parts = place.partNames(finished),
)
