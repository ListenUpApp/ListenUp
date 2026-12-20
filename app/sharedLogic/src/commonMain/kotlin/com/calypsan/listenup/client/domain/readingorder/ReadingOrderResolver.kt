package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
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
        val all = order.placesAmong(hierarchy.subtreeBookIds(order.seriesId.value))
        val booksHere = hierarchy.subtreeBookIds(pageId.value)
        val here = all.filter { it.bookId.value in booksHere }
        // An order with no books yet still shows on the page it was made for, so it can be filled.
        val isBeingFilled = chooser == pageId && order.seriesId == pageId
        if (here.isEmpty() && !isBeingFilled) return null
        return ShownOrder.UserMade(decidedBy = chooser, order = order, places = here, total = all.bookCount())
    }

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
