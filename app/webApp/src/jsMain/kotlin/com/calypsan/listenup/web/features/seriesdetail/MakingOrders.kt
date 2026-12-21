package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.seriesdetail.NewBooksNudgeUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.DialogActions
import com.calypsan.listenup.web.design.DialogForm
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.features.readingorder.OrderSeriesRow
import com.calypsan.listenup.web.features.readingorder.whoCanChoose
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Button as DomButton

/**
 * Under the picker's list: who sees the orders, "New reading order…", and "Edit …" for each order the reader may
 * change. Someone who may make none sees only who sees them. [shown] are the orders the search left.
 */
@Composable
internal fun OrderMakingRows(
    state: SeriesDetailUiState.Ready,
    shown: Set<SeriesOrderChoiceUi>,
    onNew: () -> Unit,
    onEdit: (orderId: String, seriesId: String) -> Unit,
) {
    val hasOwnOrders = state.order.groups.any { it.isOwn && it.options.isNotEmpty() }
    val note =
        when {
            hasOwnOrders -> "Everyone who can see ${state.seriesName} sees these orders."
            state.canMakeOrders -> "No one has made an order for ${state.seriesName} yet."
            else -> null
        }
    val editable =
        state.order.groups.flatMap { group ->
            group.options
                .filter { it.canEdit && SeriesOrderChoiceUi.UserMade(it.orderId) in shown }
                .map { it to group.seriesId }
        }
    if (note == null && editable.isEmpty()) return

    Div(attrs = { classes("sd-ord-make") }) {
        note?.let { P(attrs = { classes("sd-ord-note") }) { Text(it) } }
        if (state.canMakeOrders) ActionRow(WebIcon.Plus, newOrderLabel(state.newOrderSeriesName), onNew)
        editable.forEach { [option, seriesId] ->
            ActionRow(WebIcon.Pencil, "Edit ${option.name}…") { onEdit(option.orderId, seriesId) }
        }
    }
}

@Composable
private fun ActionRow(
    icon: WebIcon,
    label: String,
    onClick: () -> Unit,
) {
    DomButton(attrs = {
        classes("sd-ord-act")
        attr("type", "button")
        onClick { onClick() }
    }) {
        Icon(icon, size = ACTION_ICON_SIZE)
        Span { Text(label) }
    }
}

/** Asks for a new order's name. Its books are chosen in the editor, which opens once it is made. */
@Composable
internal fun NewOrderDialog(
    state: SeriesDetailUiState.Ready,
    actions: SeriesPageActions,
) {
    val newOrder = state.newOrder ?: return
    var name by remember { mutableStateOf("") }
    ModalDialog(
        open = true,
        title = "New reading order",
        onDismiss = { if (!newOrder.isCreating) actions.onDismissNewOrder() },
    ) {
        DialogForm(enabled = !newOrder.isCreating, onSubmit = { actions.onCreateOrder(name) }) {
            Field(
                label = "Name",
                value = name,
                onInput = { text ->
                    name = text
                    actions.onClearNewOrderError()
                },
                errorText = newOrder.nameError?.message,
                autocomplete = "off",
            )
            OrderSeriesRow(state.seriesName)
            P(attrs = { classes("ro-note") }) { Text(whoCanChoose(state.seriesName, state.childSeries.isNotEmpty())) }
            DialogActions(
                confirmLabel = "Create",
                onConfirm = {},
                onDismiss = actions.onDismissNewOrder,
                submit = true,
                busy = newOrder.isCreating,
            )
        }
    }
}

/** Tells an order's maker that its series has gained books the order hasn't got, and takes them to add those. */
@Composable
internal fun NewBooksNote(
    nudge: NewBooksNudgeUi,
    onAdd: () -> Unit,
) {
    Div(attrs = { classes("ro-nudge") }) {
        P {
            Text(
                if (nudge.count == 1) {
                    "1 new book in ${nudge.seriesName} isn't in this order"
                } else {
                    "${nudge.count} new books in ${nudge.seriesName} aren't in this order"
                },
            )
        }
        Button(kind = ButtonKind.Secondary, onClick = onAdd) { Text(if (nudge.count == 1) "Add it" else "Add them") }
    }
}

/** "New order for Mistborn…" on a sub-series page, so it isn't taken for an order of the series above. */
private fun newOrderLabel(seriesName: String?): String =
    seriesName?.let { "New order for $it…" } ?: "New reading order…"

private const val ACTION_ICON_SIZE = 18
