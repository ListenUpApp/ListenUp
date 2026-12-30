package com.calypsan.listenup.web.features.bookdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Em
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * The reading orders that hold this book, under its series path: one line for each order the reader follows, "Book 4
 * of 12 in Ultimate Read Order", which opens the series page in that order, then one quiet line that counts the
 * [others] and opens their list.
 *
 * Renders nothing at all, not an empty group, when no order holds the book.
 */
@Composable
internal fun BookOrderLines(
    lines: List<BookOrderLine>,
    others: List<BookOrderRow>,
    onOpenSeries: (String) -> Unit,
    otherOrdersList: OtherOrdersList,
) {
    if (lines.isEmpty() && others.isEmpty()) return
    Div(attrs = {
        classes("bd-orders")
        attr("role", "group")
        // en.json's series.order_sheet_title
        attr("aria-label", "Reading orders")
    }) {
        lines.forEach { line -> key(line.orderId) { FollowedOrder(line, onOpenSeries) } }
        if (others.isNotEmpty()) {
            OtherOrdersButton(otherOrdersText(others.size, isBelowFollowed = lines.isNotEmpty()), otherOrdersList)
        }
    }
}

/**
 * "Book 4 of 12 in Ultimate Read Order" (en.json's `book.order_place`), or "The Ferry, Lucky Tom and 7 more in Winter, in
 * order" (`book.order_parts_in`) where the order holds parts of the book, with the order's name standing out.
 */
@Composable
private fun FollowedOrder(
    line: BookOrderLine,
    onOpenSeries: (String) -> Unit,
) {
    Button(attrs = {
        classes("bd-order")
        attr("type", "button")
        onClick { onOpenSeries(line.seriesId) }
    }) {
        Icon(WebIcon.ListOrdered, size = ORDER_ICON_SIZE)
        Span {
            Text("${partNames(line.parts) ?: "Book ${line.number} of ${line.total}"} in ")
            Em { Text(line.orderName) }
        }
    }
}

/**
 * "The Ferry", "The Ferry and Lucky Tom" or "The Ferry, Lucky Tom and 7 more" (en.json's `book.order_parts_two` and
 * `book.order_parts_more`), or null for an order that holds the whole book.
 */
internal fun partNames(parts: List<String>): String? =
    when (parts.size) {
        0 -> null
        1 -> parts.first()
        2 -> "${parts.first()} and ${parts.last()}"
        else -> "${parts.take(NAMED).joinToString(", ")} and ${parts.size - NAMED} more"
    }

/** en.json's `book.order_also_in` under a followed line, and `book.order_in` on its own. */
internal fun otherOrdersText(
    count: Int,
    isBelowFollowed: Boolean,
): String {
    val orders = if (count == 1) "1 reading order" else "$count reading orders"
    return if (isBelowFollowed) "Also in $orders" else "In $orders"
}

/** How many parts are named before the rest are counted. */
private const val NAMED = 2

private const val ORDER_ICON_SIZE = 18
