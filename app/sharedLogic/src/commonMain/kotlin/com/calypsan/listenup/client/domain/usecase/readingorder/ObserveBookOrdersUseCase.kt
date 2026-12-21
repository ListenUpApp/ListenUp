package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.domain.model.BookOrders
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderResolver
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * The reading orders that hold a book, live from Room. Progress plays no part, so listening changes nothing here. The
 * library's series hierarchy is read only for a book some order names.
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
                    seriesRepository.observeHierarchy().map { ReadingOrderResolver(it, readingOrders).bookOrders(id) }
                }
            }.distinctUntilChanged()
            .flowOn(IODispatcher) // places every order in the library's hierarchy: keep it off the collector (Main).
    }
}

private fun ReadingOrderResolver.bookOrders(bookId: BookId): BookOrders {
    val orders = ordersOf(bookId)
    return BookOrders(
        lines =
            orders.followed.map {
                BookOrderLine(
                    orderId = it.order.id.value,
                    orderName = it.order.name,
                    number = it.number,
                    total = it.total,
                    seriesId = it.seriesId.value,
                )
            },
        others =
            orders.others.map {
                BookOrderRow(
                    orderId = it.order.id.value,
                    orderName = it.order.name,
                    makerName = it.order.makerName,
                    number = it.number,
                    total = it.total,
                    seriesId = it.seriesId.value,
                    seriesName = seriesName(it.seriesId),
                )
            },
    )
}
