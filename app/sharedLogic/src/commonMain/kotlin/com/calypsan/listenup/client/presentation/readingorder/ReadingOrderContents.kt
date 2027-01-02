package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderAccess
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.EntryBooks
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesBookSection
import com.calypsan.listenup.client.presentation.seriesdetail.bookPlaces
import com.calypsan.listenup.client.presentation.seriesdetail.observeEntryBooks
import com.calypsan.listenup.client.presentation.seriesdetail.pageBooks
import com.calypsan.listenup.client.presentation.seriesdetail.rowOf
import com.calypsan.listenup.client.presentation.seriesdetail.unfoldedSections
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
     * @property rows the entries of the order the reader can see, in order: books, parts of books, and books from
     *   outside the series.
     * @property entryBooks what is known of the books behind [rows] that [series] doesn't say.
     * @property dividableBooks the books of the whole library that a part can be taken of.
     */
    data class Open(
        val order: ReadingOrder,
        val isFollowed: Boolean,
        val series: OrderSeries,
        val rows: List<OrderedBookRow>,
        val entryBooks: EntryBooks = EntryBooks(),
        val dividableBooks: Set<BookId> = emptySet(),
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
) {
    val books: Map<BookId, BookListItem> = sections.flatMap { it.books }.associateBy { it.id }
}

/** Order [orderId] and its books, live, for as long as [access] lets the reader change it. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeReadingOrderContents(
    orderId: ReadingOrderId,
    readingOrders: ReadingOrderRepository,
    seriesRepository: SeriesRepository,
    bookRepository: BookRepository,
    access: Flow<ReadingOrderAccess>,
): Flow<ReadingOrderContents> {
    val editable: Flow<EditableOrder?> =
        combine(readingOrders.observeReadingOrders(), access) { all, reader ->
            all.orders
                .firstOrNull { it.id == orderId && reader.mayEdit(it) }
                ?.let { order ->
                    EditableOrder(
                        order = order,
                        isFollowed = all.choices.values.any { it.readingOrderIdOrNull() == orderId },
                        readableBooks = all.readableBooks,
                    )
                }
        }.distinctUntilChanged()

    return flow {
        // An order never moves to another series, so its books are watched once, not again after every edit.
        val seriesId = editable.first()?.run { order.seriesId }
        if (seriesId == null) {
            emit(ReadingOrderContents.Gone)
        } else {
            emitAll(
                combine(editable, observeOrderSeries(seriesId, seriesRepository), ::Pair)
                    .flatMapLatest { [current, series] ->
                        if (current == null || series == null) {
                            flowOf(ReadingOrderContents.Gone)
                        } else {
                            val entries = current.visibleEntries(series)
                            combine(
                                bookRepository.observeEntryBooks(entries, ofSeries = series.books.keys),
                                readingOrders.observeDividableBooks(),
                            ) { entryBooks, dividable ->
                                ReadingOrderContents.Open(
                                    order = current.order,
                                    isFollowed = current.isFollowed,
                                    series = series,
                                    rows = entries.toRows(series, entryBooks),
                                    entryBooks = entryBooks,
                                    dividableBooks = dividable,
                                )
                            }
                        }
                    },
            )
        }
    }
}

private data class EditableOrder(
    val order: ReadingOrder,
    val isFollowed: Boolean,
    val readableBooks: Set<BookId>,
) {
    /**
     * The entries of the order whose book the reader can see. A part its book has become too short for is among them:
     * here is where its chapters can be chosen again.
     */
    fun visibleEntries(series: OrderSeries): List<ReadingOrderEntry> =
        order.entries.filter { it.bookId in series.books || it.bookId in readableBooks }
}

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

private fun List<ReadingOrderEntry>.toRows(
    series: OrderSeries,
    entryBooks: EntryBooks,
): List<OrderedBookRow> =
    mapNotNull { entryBooks.rowOf(entry = it, number = 0, books = series.books, places = series.places) }.numbered()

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
