package com.calypsan.listenup.web.features.bookdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.web.design.AdaptivePanel
import com.calypsan.listenup.web.design.AppLink
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.NodeHolder
import com.calypsan.listenup.web.design.PanelPlacement
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.panelPlacementFor
import com.calypsan.listenup.web.features.seriesdetail.followingOn
import com.calypsan.listenup.web.nav.Routes
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * Whether the list behind "Also in" is open, and how. The page keeps it, so the list can come after the book's title:
 * opened as a popover it is not modal, and a screen reader going by headings meets the page's H1 first.
 */
internal class OtherOrdersList {
    var placement by mutableStateOf<PanelPlacement?>(null)
}

/** The list of [bookId]'s other [orders], closed again whenever they all go: one that comes back does not reopen. */
@Composable
internal fun rememberOtherOrdersList(
    bookId: String,
    orders: List<BookOrderRow>,
): OtherOrdersList = remember(bookId, orders.isNotEmpty()) { OtherOrdersList() }

/**
 * "Also in 2 reading orders": opens [list], a popover hung from the line, or a bottom sheet on a phone. However the list
 * closes, focus comes back here.
 */
@Composable
internal fun OtherOrdersButton(
    text: String,
    list: OtherOrdersList,
) {
    val button = remember { NodeHolder() }
    Button(attrs = {
        classes("bd-order-more")
        attr("type", "button")
        attr("aria-haspopup", "dialog")
        attr("aria-expanded", (list.placement != null).toString())
        onClick { list.placement = if (list.placement == null) panelPlacementFor(button.element) else null }
        ref { element ->
            button.element = element
            onDispose { button.element = null }
        }
    }) {
        Icon(WebIcon.ListOrdered, size = LINE_ICON_SIZE)
        Span { Text(text) }
        Icon(WebIcon.ChevronDown, size = CHEVRON_SIZE)
    }
}

/** The other [orders] in [list], each row going to its order's series page to show it without following it. */
@Composable
internal fun OtherOrdersPanel(
    orders: List<BookOrderRow>,
    list: OtherOrdersList,
    onLookAtOrder: (BookOrderRow) -> Unit,
) {
    AdaptivePanel(
        open = list.placement != null && orders.isNotEmpty(),
        // en.json's series.order_sheet_title
        title = "Reading orders",
        panelClass = "bd-ord-panel",
        placement = list.placement ?: PanelPlacement.Sheet,
        onDismiss = { list.placement = null },
    ) {
        OtherOrders(orders) { row ->
            list.placement = null
            onLookAtOrder(row)
        }
    }
}

/** The [orders] under the series each was made for, in the order they come. */
@Composable
private fun OtherOrders(
    orders: List<BookOrderRow>,
    onOpen: (BookOrderRow) -> Unit,
) {
    Div(attrs = { classes("sd-ord-list") }) {
        orders.groupBy { it.seriesId }.forEach { [seriesId, rows] ->
            key(seriesId) {
                // en.json's series.order_made_for
                val madeFor = "Made for ${rows.first().seriesName}"
                Div(attrs = {
                    classes("sd-ord-group")
                    attr("role", "group")
                    attr("aria-label", madeFor)
                }) {
                    // The group's name already says it; this is for the eye.
                    Span(attrs = {
                        classes("menu-h")
                        attr("aria-hidden", "true")
                    }) { Text(madeFor) }
                    rows.forEach { row -> key(row.orderId) { OtherOrder(row) { onOpen(row) } } }
                }
            }
        }
    }
}

@Composable
private fun OtherOrder(
    row: BookOrderRow,
    onOpen: () -> Unit,
) {
    val place = partNames(row.parts) ?: "Book ${row.number} of ${row.total}"
    val maker = row.makerName?.let { "by $it" }
    val following = row.followingOn?.let(::followingOn)
    AppLink(
        href = Routes.series(row.seriesId, lookingAt = row.orderId).toUrl(),
        onOpen = onOpen,
        attrs = {
            classes("bd-ord-row")
            attr("aria-label", listOfNotNull(row.orderName, place, maker, following).joinToString(", "))
        },
    ) {
        Span(attrs = { classes("sd-ord-text") }) {
            Span(attrs = { classes("sd-ord-name") }) { Text(row.orderName) }
            // en.json's book.order_row_place, book.order_row_place_by and book.order_row_parts_by
            Span(attrs = { classes("sd-ord-detail") }) { Text(listOfNotNull(place, maker).joinToString(" · ")) }
            following?.let {
                Span(attrs = { classes("bd-ord-fol") }) {
                    Icon(WebIcon.Check, size = FOLLOWING_ICON_SIZE)
                    Span { Text(it) }
                }
            }
        }
        Icon(WebIcon.ChevronRight, size = CHEVRON_SIZE)
    }
}

private const val LINE_ICON_SIZE = 18

private const val CHEVRON_SIZE = 16

private const val FOLLOWING_ICON_SIZE = 14
