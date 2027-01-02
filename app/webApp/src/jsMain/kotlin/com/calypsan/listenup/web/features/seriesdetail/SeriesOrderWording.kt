package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderGroupUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderOptionUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesSectionKind

// What a series page says about reading orders: en.json's `series.order_*`, word for word.

/** One heading of the order picker, and the orders under it. */
internal data class OrderGroup(
    val label: String,
    val rows: List<OrderRow>,
)

/** One order as the picker words it. */
internal data class OrderRow(
    val choice: SeriesOrderChoiceUi,
    val name: String,
    val detail: String,
)

/** Everything the picker lists: the built-in two, the page's own orders, then those of each series above it. */
internal fun orderGroups(state: SeriesDetailUiState.Ready): List<OrderGroup> {
    val inheritedFrom = state.order.inheritedFrom
    val following = inheritedFrom?.let { followingOn(it.name) } ?: "Following"
    val builtIn =
        [
            OrderRow(SeriesOrderChoiceUi.Series, SERIES_ORDER, seriesOrderDetail(state)),
            OrderRow(SeriesOrderChoiceUi.Publication, PUBLICATION_ORDER, "By first release date"),
        ].map { row ->
            // A built-in order says whose choice it is only when that is a series above: "Following" alone would be
            // news to a reader who never picked one.
            val isInherited = inheritedFrom != null && row.choice == state.order.selected
            if (isInherited) row.copy(detail = facts(row.detail, following)) else row
        }
    return [OrderGroup("Built in", builtIn)] + state.order.groups.map { it.toOrderGroup(state.order, following) }
}

/** The groups with only the orders whose name holds [query], dropping a group left with none. */
internal fun List<OrderGroup>.matching(query: String): List<OrderGroup> =
    map { group -> group.copy(rows = group.rows.filter { it.name.contains(query, ignoreCase = true) }) }
        .filter { it.rows.isNotEmpty() }

/** The name of the order the page shows. */
internal fun shownOrderName(state: SeriesDetailUiState.Ready): String =
    orderName(state.order.selected, state.order.featured?.name)

/** "Following Ultimate Read Order for Cosmere". */
internal fun followedLine(event: SeriesDetailEvent.OrderFollowed): String =
    "Following ${orderName(event.choice, event.orderName)} for ${event.seriesName}"

internal fun followingOn(seriesName: String): String = "Following on $seriesName"

internal fun fromSeries(seriesName: String): String = "From $seriesName"

/** "By Simon · 12 of 23 books", for an order made for the page's own series. */
internal fun ownOrderLine(
    state: SeriesDetailUiState.Ready,
    list: SeriesOrderList.Numbered,
): String {
    val booksInOrder = state.booksInOrder
    val coverage =
        when {
            list.rows.isEmpty() -> EMPTY_ORDER

            booksInOrder == state.books.size -> seriesBookCount(booksInOrder)

            // All it holds is from outside the series.
            booksInOrder == 0 -> seriesBookCount(list.totalBooks)

            else -> "$booksInOrder of ${state.books.size} books"
        }
    return facts(
        state.order.featured
            ?.makerName
            ?.let(::madeBy),
        coverage,
    )
}

/** How much of an order made for a series above is on this page. */
internal fun shareOfFullOrder(
    list: SeriesOrderList.Numbered,
    pageName: String,
): String {
    val here = list.booksHere
    return when {
        list.totalBooks == 0 -> {
            EMPTY_ORDER
        }

        here == list.totalBooks -> {
            "All of its books are in $pageName."
        }

        here == 1 -> {
            "1 of its ${list.totalBooks} books is in $pageName. The number is its place in the full order."
        }

        else -> {
            "$here of its ${list.totalBooks} books are in $pageName. Numbers are their places in the full order."
        }
    }
}

/** "Mistborn Era 1 · Book 2", "Also in Cosmere", or the series' name alone. */
internal fun placeLine(place: BookPlaceUi): String {
    val sequence = place.sequence
    return when {
        sequence != null -> bookOfSeries(place.seriesName, sequence)
        place.isAlsoIn -> "Also in ${place.seriesName}"
        else -> place.seriesName
    }
}

/** Several facts on one line: "By Simon · 12 books". A null one is left out. */
internal fun facts(vararg facts: String?): String = facts.filterNotNull().joinToString(" · ")

/** What an order is called: a built-in one by its own name, any other by [userMadeName]. */
internal fun orderName(
    choice: SeriesOrderChoiceUi,
    userMadeName: String?,
): String =
    when (choice) {
        is SeriesOrderChoiceUi.Series -> SERIES_ORDER
        is SeriesOrderChoiceUi.Publication -> PUBLICATION_ORDER
        is SeriesOrderChoiceUi.UserMade -> userMadeName.orEmpty()
    }

private fun seriesOrderDetail(state: SeriesDetailUiState.Ready): String {
    val hasOwnBooks =
        state.bookSections.any { it.kind == SeriesSectionKind.OWN_BOOKS && it.seriesId == state.seriesId }
    return when {
        !state.isGrouped -> "By book number"
        hasOwnBooks -> "Each sub-series in turn, then ${state.seriesName}'s own books"
        else -> "Each sub-series in turn"
    }
}

private fun SeriesOrderGroupUi.toOrderGroup(
    order: SeriesOrderUi,
    following: String,
): OrderGroup =
    OrderGroup(
        label = if (isOwn) "Made for $seriesName" else fromSeries(seriesName),
        rows =
            options.map { option ->
                val choice = SeriesOrderChoiceUi.UserMade(option.orderId)
                OrderRow(
                    choice = choice,
                    name = option.name,
                    detail = option.detail(following.takeIf { choice == order.followedHere }),
                )
            },
    )

/** "By Simon · 6 of 12 books are here · Following on Cosmere". */
private fun SeriesOrderOptionUi.detail(following: String?): String =
    facts(
        makerName?.let(::madeBy),
        when (booksHere) {
            total -> seriesBookCount(total)
            1 -> "1 of $total books is here"
            else -> "$booksHere of $total books are here"
        },
        following,
    )

/** The order the page would show if nobody were just looking: the one a row may call followed. */
private val SeriesOrderUi.followedHere: SeriesOrderChoiceUi?
    get() = if (justLooking == null) selected else justLooking?.followed

private fun madeBy(name: String): String = "By $name"

private const val SERIES_ORDER = "Series order"

private const val PUBLICATION_ORDER = "Publication order"

internal const val EMPTY_ORDER = "No books in this order yet"
