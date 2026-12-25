package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderAccess
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesBookSection
import com.calypsan.listenup.client.presentation.seriesdetail.bookPlaces
import com.calypsan.listenup.client.presentation.seriesdetail.pageBooks
import com.calypsan.listenup.client.presentation.seriesdetail.unfoldedSections
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** The order being edited, as stored on this device. */
internal sealed interface ReadingOrderContents {
    /** Not read yet. */
    data object Loading : ReadingOrderContents

    /** There is no such order, or the reader may not change it. */
    data object Gone : ReadingOrderContents

    /**
     * The order and the books it can hold.
     *
     * @property isFollowed whether the reader follows it, on any series.
     * @property rows the books of the order the reader can see, in order.
     */
    data class Open(
        val order: ReadingOrder,
        val isFollowed: Boolean,
        val series: OrderSeries,
        val rows: List<OrderedBookRow>,
    ) : ReadingOrderContents
}

/**
 * The series an order was made for, with the books the reader can see in it and below it.
 *
 * @property sections the books under the series page's own headings, every one unfolded.
 */
internal data class OrderSeries(
    val name: String,
    val sections: List<SeriesBookSection>,
    val places: Map<BookId, BookPlaceUi>,
    val hasSubSeries: Boolean,
)

/** Order [orderId] and its books, live, for as long as [access] lets the reader change it. */
internal fun observeReadingOrderContents(
    orderId: ReadingOrderId,
    readingOrders: ReadingOrderRepository,
    seriesRepository: SeriesRepository,
    access: Flow<ReadingOrderAccess>,
): Flow<ReadingOrderContents> {
    val editable: Flow<EditableOrder?> =
        combine(readingOrders.observeReadingOrders(), access) { all, reader ->
            all.orders
                .firstOrNull { it.id == orderId && reader.mayEdit(it) }
                ?.let { order ->
                    EditableOrder(order, isFollowed = all.choices.values.any { it.readingOrderIdOrNull() == orderId })
                }
        }.distinctUntilChanged()

    return flow {
        // An order never moves to another series, so its books are watched once, not again after every edit.
        val seriesId = editable.first()?.run { order.seriesId }
        if (seriesId == null) {
            emit(ReadingOrderContents.Gone)
        } else {
            emitAll(
                combine(editable, observeOrderSeries(seriesId, seriesRepository)) { current, series ->
                    if (current == null || series == null) {
                        ReadingOrderContents.Gone
                    } else {
                        ReadingOrderContents.Open(
                            order = current.order,
                            isFollowed = current.isFollowed,
                            series = series,
                            rows = current.order.rowsFrom(series),
                        )
                    }
                },
            )
        }
    }
}

private data class EditableOrder(
    val order: ReadingOrder,
    val isFollowed: Boolean,
)

private fun observeOrderSeries(
    seriesId: SeriesId,
    seriesRepository: SeriesRepository,
): Flow<OrderSeries?> =
    combine(
        seriesRepository.observeSeriesWithBooks(seriesId.value),
        seriesRepository.observeSeriesLineage(seriesId.value),
        seriesRepository.observeHierarchy().map { it.subtreeBookIds(seriesId.value) }.distinctUntilChanged(),
    ) { seriesWithBooks, lineage, visibleIds ->
        if (seriesWithBooks == null) return@combine null
        // The hierarchy leaves out books held for review; the series' own lists may not.
        val books = pageBooks(seriesWithBooks, lineage).filter { it.id.value in visibleIds }
        val sections = unfoldedSections(seriesWithBooks.series, lineage, books)
        OrderSeries(
            name = seriesWithBooks.series.name,
            sections = sections,
            places = bookPlaces(sections, lineage),
            hasSubSeries = lineage.children.isNotEmpty(),
        )
    }

private fun ReadingOrder.rowsFrom(series: OrderSeries): List<OrderedBookRow> {
    val books = series.sections.flatMap { it.books }.associateBy { it.id }
    return entries
        // Part of a book is not that book: never list it as one.
        .filterIsInstance<ReadingOrderEntry.WholeBook>()
        .mapNotNull { entry ->
            val book = books[entry.bookId] ?: return@mapNotNull null
            val place = series.places[entry.bookId] ?: return@mapNotNull null
            OrderedBookRow(entryId = entry.id.value, number = 0, book = book, place = place)
        }.numbered()
}

/**
 * These rows in the sequence [entryIds] gives, by the rule a save follows: one it doesn't name, which another device
 * has just put in, stays beside the row it follows; one it names that is no longer here is passed over.
 */
internal fun List<OrderedBookRow>.arrangedBy(entryIds: List<String>): List<OrderedBookRow> {
    val byId = associateBy { it.entryId }
    return ReadingOrderArrangement.arrange(byId.keys.toList(), entryIds).map(byId::getValue).numbered()
}

/** These rows with their numbers counted again from 1. */
internal fun List<OrderedBookRow>.numbered(): List<OrderedBookRow> =
    mapIndexed { index, row ->
        row.copy(number = index + 1)
    }
