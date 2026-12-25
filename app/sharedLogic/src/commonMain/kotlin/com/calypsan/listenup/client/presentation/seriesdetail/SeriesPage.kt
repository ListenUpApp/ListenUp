package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesChild
import com.calypsan.listenup.client.domain.model.SeriesLineage
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.readingorder.OfferedOrders
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderAccess
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderResolver
import com.calypsan.listenup.client.domain.readingorder.ShownOrder
import com.calypsan.listenup.client.domain.readingorder.asChoice
import com.calypsan.listenup.client.domain.readingorder.nextToRead
import com.calypsan.listenup.client.domain.readingorder.publicationOrder
import com.calypsan.listenup.client.domain.readingorder.publicationYear
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId

/**
 * What the reading orders say about one page: what it shows, and what it offers.
 *
 * @property followed what the page would show, while the reader is only looking at [shown]; null when they follow it.
 * @property visible the books the reader can see on the page. Books held for review are not among them.
 * @property access what the reader may do with them.
 */
internal data class PageOrders(
    val shown: ShownOrder,
    val followed: ShownOrder?,
    val offered: List<OfferedOrders>,
    val visible: Set<String>,
    val access: ReadingOrderAccess,
)

/** @param lookingAt the order to show without following it. One the page can't show changes nothing. */
internal fun ReadingOrderResolver.ordersOn(
    seriesId: SeriesId,
    access: ReadingOrderAccess,
    lookingAt: ReadingOrderId? = null,
): PageOrders {
    val followed = shownOn(seriesId)
    val lookedAt =
        lookingAt
            ?.let { lookAt(seriesId, it) }
            ?.takeUnless { it.asChoice() == followed.asChoice() }
    return PageOrders(
        shown = lookedAt ?: followed,
        followed = followed.takeIf { lookedAt != null },
        offered = offeredOn(seriesId),
        visible = visibleOn(seriesId),
        access = access,
    )
}

/**
 * Everything on a series page that playback doesn't change: its books, where each one sits, and the order they
 * are listed in. The page is redrawn on every playback position, so all the sorting happens once, here.
 *
 * @property books every book on the page, in Series order.
 * @property order the switcher and its list, the "not in this order" group at its default fold.
 * @property canMakeOrders whether the reader may make reading orders.
 */
internal class SeriesPage(
    val series: Series,
    val lineage: SeriesLineage,
    val books: List<BookListItem>,
    val order: SeriesOrderUi,
    val canMakeOrders: Boolean,
    val nudge: NewBooksNudgeUi?,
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
        fun List<BookListItem>.next() = nextToRead({ it.id in inProgress }, { it.id in finished })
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
    val books = pageBooks(seriesWithBooks, lineage)
    val places = bookPlaces(unfoldedSections(seriesWithBooks.series, lineage, books), lineage)
    return SeriesPage(
        series = seriesWithBooks.series,
        lineage = lineage,
        books = books,
        order =
            SeriesOrderUi(
                selected = orders.shown.asChoice().toUi(),
                inheritedFrom = orders.shown.decidedBy?.let(lineage::crumbAbove),
                groups = orders.offered.map { it.toUi(seriesWithBooks.series.id, orders) },
                list = orders.shown.listing(books, places, lineage),
                justLooking = orders.followed?.toJustLooking(lineage),
            ),
        canMakeOrders = orders.access.canMake,
        nudge = newBooksNudge(seriesWithBooks.series, orders, books),
        places = places,
    )
}

/** What the maker of the order showing is told. Only on the page it was made for, whose books are the ones it can hold. */
private fun newBooksNudge(
    series: Series,
    orders: PageOrders,
    books: List<BookListItem>,
): NewBooksNudgeUi? {
    val order = (orders.shown as? ShownOrder.UserMade)?.order
    if (order == null || order.seriesId != series.id) return null
    val count = orders.access.newBooks(order, books.filter { it.id.value in orders.visible }).size
    return if (count == 0) null else NewBooksNudgeUi(orderId = order.id.value, seriesName = series.name, count = count)
}

/**
 * Every book of a series' page, in Series order. A series with sub-series shows its whole subtree, already in that
 * order; a flat one shows its own books by sequence.
 */
internal fun pageBooks(
    seriesWithBooks: SeriesWithBooks,
    lineage: SeriesLineage,
): List<BookListItem> =
    if (lineage.children.isEmpty()) seriesWithBooks.booksSortedBySequence() else lineage.subtreeBooks

/** The headings of [series]' page with [books] under them, every group open. */
internal fun unfoldedSections(
    series: Series,
    lineage: SeriesLineage,
    books: List<BookListItem>,
): List<SeriesBookSection> =
    seriesBookSections(
        pageId = series.id.value,
        pageName = series.name,
        lineage = lineage,
        flatBooks = books,
        booksById = books.associateBy { it.id.value },
        // Only the headings' counts and default folds read this, and neither is used here.
        finishedBookIds = emptySet(),
        expandOverrides = lineage.allSeriesIds().associateWith { true },
    )

/** Where each book is listed in Series order: the first of [sections] it appears under. */
internal fun bookPlaces(
    sections: List<SeriesBookSection>,
    lineage: SeriesLineage,
): Map<BookId, BookPlaceUi> =
    sections
        .flatMap { section ->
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
                // Part of a book is not that book: never list it as one.
                places.filter { it.part == null }.mapNotNull { entry ->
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

private fun ShownOrder.toJustLooking(lineage: SeriesLineage) =
    JustLookingUi(
        followed = decidedBy?.let { asChoice().toUi() },
        followedName = (this as? ShownOrder.UserMade)?.run { order.name },
        followedInheritedFrom = decidedBy?.let(lineage::crumbAbove),
    )

private fun OfferedOrders.toUi(
    pageId: SeriesId,
    page: PageOrders,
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
                isSelected = page.shown is ShownOrder.UserMade && page.shown.order.id == offered.order.id,
                canEdit = seriesId == pageId && page.access.mayEdit(offered.order),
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
