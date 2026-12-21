package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId

/** Which order a series page shows, and why. */
internal sealed interface ShownOrder {
    /** The series whose choice decided this: the page's own, one above it, or null when nobody chose. */
    val decidedBy: SeriesId?

    /** Each sub-series in turn, then the series' own books. */
    data class SeriesOrder(
        override val decidedBy: SeriesId?,
    ) : ShownOrder

    /** The page's books by release date. */
    data class Publication(
        override val decidedBy: SeriesId,
    ) : ShownOrder

    /**
     * An order someone made.
     *
     * @property places the order's places that hold one of this page's books, first to last.
     * @property total how many books the full order has for this reader. One it holds twice counts once.
     */
    data class UserMade(
        override val decidedBy: SeriesId,
        val order: ReadingOrder,
        val places: List<OrderPlace>,
        val total: Int,
    ) : ShownOrder
}

/** One place in a user-made order. [number] counts from 1 over the books this reader can see in the full order. */
internal data class OrderPlace(
    val entryId: ReadingOrderEntryId,
    val bookId: BookId,
    val number: Int,
)

/** The orders a page offers that were made for one series: the page's own, or one above it. */
internal data class OfferedOrders(
    val seriesId: SeriesId,
    val seriesName: String,
    val orders: List<OfferedOrder>,
)

/** One [order] a page offers: [booksHere] of its [total] books are on the page. One it holds twice counts once. */
internal data class OfferedOrder(
    val order: ReadingOrder,
    val booksHere: Int,
    val total: Int,
)

/**
 * An order the reader follows: it is their own choice on [pages], and those pages can show it.
 *
 * @property pages the series they chose it on, outermost first, each with the books the reader can see there.
 * @property places the order's places that hold a book from any of [pages], first to last.
 * @property total how many places the full order has for this reader.
 */
internal data class FollowedOrder(
    val order: ReadingOrder,
    val pages: List<FollowedPage>,
    val places: List<OrderPlace>,
    val total: Int,
) {
    /** The page that shows this order with [bookId] on it: the outermost, which shows the most. Null when none does. */
    fun pageHolding(bookId: BookId): SeriesId? = pages.firstOrNull { bookId.value in it.books }?.seriesId
}

/** A series page the reader follows an order on, and the [books] they can see there, by id. */
internal data class FollowedPage(
    val seriesId: SeriesId,
    val books: Set<String>,
)

/**
 * One [order] that holds a book, at [number] of [total].
 *
 * @property seriesId the page to open for it.
 * @property followedElsewhere the outermost series the reader follows it on, when none of those holds the book.
 */
internal data class BookInOrder(
    val order: ReadingOrder,
    val number: Int,
    val total: Int,
    val seriesId: SeriesId,
    val followedElsewhere: SeriesId? = null,
)

/**
 * The orders that hold one book, those made for outer series first, then by name.
 *
 * @property followed those the reader follows on a page that holds the book.
 * @property others the rest.
 */
internal data class OrdersOfBook(
    val followed: List<BookInOrder> = [],
    val others: List<BookInOrder> = [],
)

/**
 * Decides which reading order a series page shows, and which it offers. Pure: the same [hierarchy] and
 * [readingOrders] always give the same answers.
 *
 * A reader can see the books [SeriesHierarchy.subtreeBookIds] returns, which already leaves out held books and
 * books they have no access to. Every count and number here covers those books only, so a hidden book leaves
 * neither a gap nor a hint. A book that has left the order's series is hidden the same way.
 */
internal class ReadingOrderResolver(
    private val hierarchy: SeriesHierarchy,
    private val readingOrders: ReadingOrders,
) {
    private val ordersById = readingOrders.orders.associateBy { it.id }
    private val ordersBySeries = readingOrders.orders.groupBy { it.seriesId }

    private val outerSeriesThenName: Comparator<BookInOrder> =
        compareBy({ depthOf(it.order.seriesId) }, { it.order.name.lowercase() }, { it.order.id.value })

    /** Every order's places for the books the reader can see. Worked out once, and only when asked for. */
    private val placesByOrder: Map<ReadingOrderId, List<OrderPlace>> by lazy {
        ordersBySeries
            .flatMap { [seriesId, orders] ->
                val visible = hierarchy.subtreeBookIds(seriesId.value)
                orders.map { it.id to it.placesAmong(visible) }
            }.toMap()
    }

    private val followed: List<FollowedOrder> by lazy {
        readingOrders.choices.keys
            .mapNotNull { page -> (shownOn(page) as? ShownOrder.UserMade)?.takeIf { it.decidedBy == page } }
            .groupBy { it.order }
            .map { [order, shown] ->
                val pages =
                    shown
                        .map { FollowedPage(it.decidedBy, visibleOn(it.decidedBy)) }
                        .sortedWith(compareBy({ depthOf(it.seriesId) }, { it.seriesId.value }))
                val all = placesOf(order)
                FollowedOrder(
                    order = order,
                    pages = pages,
                    places = all.filter { place -> pages.any { place.bookId.value in it.books } },
                    total = all.size,
                )
            }
    }

    /** The reader's own stored choice on [seriesId], whether or not it can be shown; null when it inherits. */
    fun ownChoice(seriesId: SeriesId): ReadingOrderChoice? = readingOrders.choices[seriesId]

    /** The name of the order [choice] picks; null for a built-in one, or an order this device doesn't have. */
    fun nameOf(choice: ReadingOrderChoice): String? = choice.readingOrderIdOrNull()?.let { ordersById[it]?.name }

    /** The books the reader can see in [seriesId] and everything below it, by id. */
    fun visibleOn(seriesId: SeriesId): Set<String> = hierarchy.subtreeBookIds(seriesId.value)

    /** The name of [seriesId]; empty when it is gone. */
    fun seriesName(seriesId: SeriesId): String = hierarchy.byId(seriesId.value)?.name.orEmpty()

    /**
     * The order [seriesId]'s page shows: its own choice, else the nearest choice above it, else Series order.
     * A choice that has nothing to show here is passed over and the search goes on upwards.
     */
    fun shownOn(seriesId: SeriesId): ShownOrder = resolve(seriesId, lineageOf(seriesId))

    /**
     * [seriesId]'s page as it would show the order [orderId] were it chosen there, without choosing it. Null when the
     * page can't show it.
     */
    fun lookAt(
        seriesId: SeriesId,
        orderId: ReadingOrderId,
    ): ShownOrder.UserMade? = userMade(seriesId, seriesId, ReadingOrderChoice.UserMade(orderId))

    /**
     * The orders to offer on [seriesId]'s page: its own by name, then those of each series above it, nearest
     * first, that hold a book from this page.
     */
    fun offeredOn(seriesId: SeriesId): List<OfferedOrders> {
        val booksHere = hierarchy.subtreeBookIds(seriesId.value)
        return lineageOf(seriesId).mapNotNull { owner ->
            val orders = ordersBySeries[owner] ?: return@mapNotNull null
            val visible = hierarchy.subtreeBookIds(owner.value)
            val offered =
                orders
                    .map { it.offeredAmong(visible, booksHere) }
                    .filter { owner == seriesId || it.booksHere > 0 }
                    .sortedWith(compareBy({ it.order.name.lowercase() }, { it.order.id.value }))
            OfferedOrders(owner, seriesName = seriesName(owner), orders = offered).takeIf { offered.isNotEmpty() }
        }
    }

    /** The orders the reader follows, in no particular order. A choice its page can't show doesn't count. */
    fun followed(): List<FollowedOrder> = followed

    /**
     * The orders that hold [bookId]. A followed one opens the page it is followed on; any other, the series it was
     * made for. An order followed only on series without this book is among the others.
     */
    fun ordersOf(bookId: BookId): OrdersOfBook {
        val [following, others] =
            readingOrders.orders
                .mapNotNull { order ->
                    val places = placesOf(order)
                    val place = places.firstOrNull { it.bookId == bookId } ?: return@mapNotNull null
                    val following = followed.firstOrNull { it.order.id == order.id }
                    val page = following?.pageHolding(bookId)
                    BookInOrder(
                        order = order,
                        number = place.number,
                        total = places.size,
                        seriesId = page ?: order.seriesId,
                        followedElsewhere = if (page == null) following?.run { pages.first().seriesId } else null,
                    ) to (page != null)
                }.sortedWith(compareBy(outerSeriesThenName) { [inOrder, _] -> inOrder })
                .partition { it.second }
        return OrdersOfBook(followed = following.map { it.first }, others = others.map { it.first })
    }

    /**
     * What to store when the reader picks [choice] on [seriesId]: null when the series would inherit exactly
     * that. It then keeps following the series above, where a stored copy would cut it off for good.
     */
    fun choiceToStore(
        seriesId: SeriesId,
        choice: ReadingOrderChoice,
    ): ReadingOrderChoice? {
        val inherited = resolve(seriesId, lineageOf(seriesId).drop(1)).asChoice()
        return choice.takeIf { it != inherited }
    }

    /** The first choice made on [choosers] that [pageId]'s page can show. */
    private fun resolve(
        pageId: SeriesId,
        choosers: List<SeriesId>,
    ): ShownOrder =
        choosers.firstNotNullOfOrNull { chooser ->
            when (val choice = readingOrders.choices[chooser]) {
                null -> null
                is ReadingOrderChoice.SeriesOrder -> ShownOrder.SeriesOrder(chooser)
                is ReadingOrderChoice.PublicationOrder -> ShownOrder.Publication(chooser)
                is ReadingOrderChoice.UserMade -> userMade(pageId, chooser, choice)
            }
        } ?: ShownOrder.SeriesOrder(decidedBy = null)

    /** [choice] as [pageId]'s page shows it, or null when it can't be shown there. */
    private fun userMade(
        pageId: SeriesId,
        chooser: SeriesId,
        choice: ReadingOrderChoice.UserMade,
    ): ShownOrder.UserMade? {
        // Missing: deleted, or not synced yet.
        val order = ordersById[choice.readingOrderId] ?: return null
        // The series may have moved to another parent since the choice was made.
        if (order.seriesId !in lineageOf(chooser)) return null
        val all = placesOf(order)
        val booksHere = hierarchy.subtreeBookIds(pageId.value)
        val here = all.filter { it.bookId.value in booksHere }
        // An order with no books yet still shows on the page it was made for, so it can be filled.
        val isBeingFilled = chooser == pageId && order.seriesId == pageId
        if (here.isEmpty() && !isBeingFilled) return null
        return ShownOrder.UserMade(decidedBy = chooser, order = order, places = here, total = all.bookCount())
    }

    private fun placesOf(order: ReadingOrder): List<OrderPlace> = placesByOrder[order.id].orEmpty()

    /** How many series are above [seriesId]. */
    private fun depthOf(seriesId: SeriesId): Int = hierarchy.ancestorsOf(seriesId.value).size

    /** [seriesId], then the series above it, nearest first. */
    private fun lineageOf(seriesId: SeriesId): List<SeriesId> =
        [seriesId] + hierarchy.ancestorsOf(seriesId.value).asReversed().map { it.id }
}

/** This order as something a reader can pick. */
internal fun ShownOrder.asChoice(): ReadingOrderChoice =
    when (this) {
        is ShownOrder.SeriesOrder -> ReadingOrderChoice.SeriesOrder
        is ShownOrder.Publication -> ReadingOrderChoice.PublicationOrder
        is ShownOrder.UserMade -> ReadingOrderChoice.UserMade(order.id)
    }

private fun ReadingOrder.offeredAmong(
    visible: Set<String>,
    booksHere: Set<String>,
): OfferedOrder {
    val places = placesAmong(visible)
    return OfferedOrder(
        order = this,
        booksHere = places.filter { it.bookId.value in booksHere }.bookCount(),
        total = places.bookCount(),
    )
}

/** How many books these places hold: an order may give a book two places. */
private fun List<OrderPlace>.bookCount(): Int = distinctBy { it.bookId }.size

/** This order's places for the books in [visible], numbered from 1 with no gaps. */
private fun ReadingOrder.placesAmong(visible: Set<String>): List<OrderPlace> =
    entries
        .filter { it.bookId.value in visible }
        .mapIndexed { index, entry -> OrderPlace(entry.id, entry.bookId, number = index + 1) }
