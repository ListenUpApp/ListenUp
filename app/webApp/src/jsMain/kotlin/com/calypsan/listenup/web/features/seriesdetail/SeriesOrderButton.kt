package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.web.design.AdaptivePanel
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.NodeHolder
import com.calypsan.listenup.web.design.PanelPlacement
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.panelPlacementFor
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * Says which order the page lists its books in, and opens the picker that changes it: a popover hung from the button,
 * or a bottom sheet on a phone. However the picker closes, focus comes back here. An order made for a series above
 * says so on the button: "Order: Ultimate Read Order, From Cosmere".
 *
 * Each new [focusRequest] above zero takes focus: where Undo leaves the reader.
 */
@Composable
internal fun SeriesOrderButton(
    state: SeriesDetailUiState.Ready,
    actions: SeriesPageActions,
    focusRequest: Int,
) {
    val button = remember { NodeHolder() }
    var picker by remember { mutableStateOf<PanelPlacement?>(null) }
    LaunchedEffect(focusRequest) { if (focusRequest > 0) button.element?.focus() }
    val isMakingOrder = state.newOrder != null
    var wasMakingOrder by remember { mutableStateOf(false) }
    LaunchedEffect(isMakingOrder) {
        if (wasMakingOrder && !isMakingOrder) {
            // The dialog was opened from a picker that is gone, so it may have nowhere to give focus back to.
            withFrameNanos { }
            val element = button.element
            val document = element?.ownerDocument
            if (document != null && document.activeElement == document.body) element.focus()
        }
        wasMakingOrder = isMakingOrder
    }

    Button(
        kind = ButtonKind.Secondary,
        onClick = { picker = if (picker == null) panelPlacementFor(button.element) else null },
        attrs = {
            classes("sd-ord-btn")
            if (state.order.justLooking != null) classes("is-looking")
            attr("aria-haspopup", "dialog")
            attr("aria-expanded", (picker != null).toString())
            ref { element ->
                button.element = element
                onDispose { button.element = null }
            }
        },
    ) {
        Span(attrs = { classes("sd-ord-words") }) {
            Span(attrs = { classes("sd-ord-k") }) { Text("Order: ") }
            Span(attrs = { classes("sd-ord-n") }) { Text(shownOrderName(state)) }
        }
        (state.order.list as? SeriesOrderList.Numbered)?.fullOrderOn?.let { series ->
            Span(attrs = { classes("sd-ord-from") }) { Text(fromSeries(series.name)) }
        }
        Icon(WebIcon.ChevronDown, size = CHEVRON_SIZE)
    }

    AdaptivePanel(
        open = picker != null,
        title = "Reading orders",
        panelClass = "sd-orders",
        placement = picker ?: PanelPlacement.Sheet,
        onDismiss = { picker = null },
    ) {
        SeriesOrderPicker(
            state = state,
            onPick = { choice ->
                picker = null
                actions.onChooseOrder(choice)
            },
            onNew = {
                picker = null
                actions.onOpenNewOrder()
            },
            onEdit = { orderId, seriesId ->
                picker = null
                actions.onEditOrder(orderId, seriesId)
            },
        )
    }
}

private const val CHEVRON_SIZE = 16
