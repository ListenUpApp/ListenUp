package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesChild
import com.calypsan.listenup.client.domain.model.SeriesLineage
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.readingorder.OfferedOrders
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderResolver
import com.calypsan.listenup.client.domain.readingorder.ShownOrder
import com.calypsan.listenup.client.domain.readingorder.asChoice
import com.calypsan.listenup.client.domain.readingorder.publicationOrder
import com.calypsan.listenup.client.domain.readingorder.publicationYear
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId

/** What the reading orders say about one page: what it shows, and what it offers. */
internal data class PageOrders(
    val shown: ShownOrder,
    val offered: List<OfferedOrders>,
)

internal fun ReadingOrderResolver.ordersOn(seriesId: SeriesId) = PageOrders(shownOn(seriesId), offeredOn(seriesId))

/**
 * Everything on a series page that playback doesn't change: its books, where each one sits, and the order they
 * are listed in. The page is redrawn on every playback position, so all the sorting happens once, here.
 *
 * @property books every book on the page, in Series order.
 * @property order the switcher and its list, the "not in this order" group at its default fold.
 */
internal class SeriesPage(
    val series: Series,
    val lineage: SeriesLineage,
    val books: List<BookListItem>,
    val order: SeriesOrderUi,
    private val places: Map<BookId, BookPlaceUi>,
) {
    /** The books Continue walks, in the order the page lists them. */
    private val listed: List<BookListItem> =
        when (val list = order.list) {
            is SeriesOrderList.Sections -> books
            is SeriesOrderList.ByPublication -> list.rows.map { it.book }
            is SeriesOrderList.Numbered -> list.rows.map { it.book }
        }

    /**
     * The book Continue resumes: the first in progress, else the first unfinished, in the order the page lists
     * them. Books outside a user-made order wait until everything in it is finished. Null when all are.
     */
    fun nextBook(
        inProgress: Set<BookId>,
        finished: Set<BookId>,
    ): BookListItem? {
        fun List<BookListItem>.next() = firstOrNull { it.id in inProgress } ?: firstOrNull { it.id !in finished }
        return listed.next() ?: order.numberedList?.run { notInOrder.next() }
    }

    /** [book] for the Continue button, with the series it sits in and its place in the order being followed. */
    fun resume(
        book: BookListItem,
        hasStarted: Boolean,
    ): SeriesResumeUi? =
        places[book.id]?.let { place ->
            SeriesResumeUi(
                bookId = book.id.value,
                title = book.title,
                seriesName = place.seriesName,
                sequence = place.sequence,
                hasStarted = hasStarted,
                order = placeInOrder(book),
            )
        }

    private fun placeInOrder(book: BookListItem): ResumeOrderUi? {
        val list = order.numberedList ?: return null
        return list.rows.firstOrNull { it.book.id == book.id }?.let { ResumeOrderUi(list.name, it.number) }
    }
}

/** The page of [seriesWithBooks], with its books listed as [orders] say. */
internal fun seriesPage(
    seriesWithBooks: SeriesWithBooks,
    lineage: SeriesLineage,
    orders: PageOrders,
): SeriesPage {
    // A series with sub-series shows its whole subtree, already in series order; a flat
    // series keeps its own books by sequence, exactly as before the hierarchy existed.
    val books = if (lineage.children.isEmpty()) seriesWithBooks.booksSortedBySequence() else lineage.subtreeBooks
    val places = bookPlaces(seriesWithBooks.series, lineage, books)
    return SeriesPage(
        series = seriesWithBooks.series,
        lineage = lineage,
        books = books,
        order =
            SeriesOrderUi(
                selected = orders.shown.asChoice().toUi(),
                inheritedFrom = orders.shown.decidedBy?.let(lineage::crumbAbove),
                groups = orders.offered.map { it.toUi(pageId = seriesWithBooks.series.id, shown = orders.shown) },
                list = orders.shown.listing(books, places, lineage),
            ),
        places = places,
    )
}

/** Where each book is listed in Series order: the first heading it appears under. */
private fun bookPlaces(
    series: Series,
    lineage: SeriesLineage,
    books: List<BookListItem>,
): Map<BookId, BookPlaceUi> =
    seriesBookSections(
        pageId = series.id.value,
        pageName = series.name,
        lineage = lineage,
        flatBooks = books,
        booksById = books.associateBy { it.id.value },
        // Only the headings' counts and default folds read this, and neither is used here.
        finishedBookIds = emptySet(),
        // Every group open: a book has a place whether or not its group is folded.
        expandOverrides = lineage.allSeriesIds().associateWith { true },
    ).flatMap { section ->
        section.books.map { book ->
            book.id to
                BookPlaceUi(
                    seriesName = section.title,
                    isAlsoIn = section.kind == SeriesSectionKind.OWN_BOOKS && lineage.children.isNotEmpty(),
                    sequence = book.series.firstOrNull { it.seriesId == section.seriesId }?.sequenceLabel,
                )
        }
    }.toMap()

private fun ShownOrder.listing(
    books: List<BookListItem>,
    bookPlaces: Map<BookId, BookPlaceUi>,
    lineage: SeriesLineage,
): SeriesOrderList =
    when (this) {
        is ShownOrder.SeriesOrder -> {
            SeriesOrderList.Sections
        }

        is ShownOrder.Publication -> {
            SeriesOrderList.ByPublication(publicationOrder(books).map { DatedBookRow(it, it.publicationYear) })
        }

        is ShownOrder.UserMade -> {
            val booksById = books.associateBy { it.id }
            val rows =
                places.mapNotNull { entry ->
                    val book = booksById[entry.bookId] ?: return@mapNotNull null
                    val place = bookPlaces[entry.bookId] ?: return@mapNotNull null
                    OrderedBookRow(entryId = entry.entryId.value, number = entry.number, book = book, place = place)
                }
            val inOrder = rows.mapTo(HashSet()) { it.book.id }
            SeriesOrderList.Numbered(
                name = order.name,
                rows = rows,
                total = total,
                fullOrderOn = lineage.crumbAbove(order.seriesId),
                notInOrder = books.filter { it.id !in inOrder },
                isNotInOrderCollapsed = rows.isNotEmpty(),
            )
        }
    }

private fun OfferedOrders.toUi(
    pageId: SeriesId,
    shown: ShownOrder,
) = SeriesOrderGroupUi(
    seriesId = seriesId.value,
    seriesName = seriesName,
    isOwn = seriesId == pageId,
    options =
        orders.map { offered ->
            SeriesOrderOptionUi(
                orderId = offered.order.id.value,
                name = offered.order.name,
                makerName = offered.order.makerName,
                booksHere = offered.booksHere,
                total = offered.total,
                isSelected = shown is ShownOrder.UserMade && shown.order.id == offered.order.id,
            )
        },
)

/** The list when it is a user-made order's, else null. */
internal val SeriesOrderUi.numberedList: SeriesOrderList.Numbered? get() = list as? SeriesOrderList.Numbered

/** [id] as a step of the page's breadcrumb, or null when it is the page itself. */
private fun SeriesLineage.crumbAbove(id: SeriesId): SeriesCrumb? =
    ancestors.firstOrNull { it.id == id }?.run { SeriesCrumb(id = id.value, name = name) }

/** Every series id below the page, for opening every group at once. */
private fun SeriesLineage.allSeriesIds(): List<String> {
    fun walk(children: List<SeriesChild>): List<String> =
        children.flatMap { child ->
            [child.series.id.value] +
                walk(child.children)
        }
    return walk(children)
}

private fun ReadingOrderChoice.toUi(): SeriesOrderChoiceUi =
    when (this) {
        is ReadingOrderChoice.SeriesOrder -> SeriesOrderChoiceUi.Series
        is ReadingOrderChoice.PublicationOrder -> SeriesOrderChoiceUi.Publication
        is ReadingOrderChoice.UserMade -> SeriesOrderChoiceUi.UserMade(readingOrderId.value)
    }

internal fun SeriesOrderChoiceUi.toChoice(): ReadingOrderChoice =
    when (this) {
        is SeriesOrderChoiceUi.Series -> ReadingOrderChoice.SeriesOrder
        is SeriesOrderChoiceUi.Publication -> ReadingOrderChoice.PublicationOrder
        is SeriesOrderChoiceUi.UserMade -> ReadingOrderChoice.UserMade(ReadingOrderId(orderId))
    }
