package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.OrderDeletionUi
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesCrumb
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ConfirmDialog
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LoadingState
import com.calypsan.listenup.web.design.NodeHolder
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.design.Panel
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.focusAsLanding
import com.calypsan.listenup.web.features.seriesdetail.SeriesPathCrumb
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

/**
 * One reading order, open to change: its name, its books in sequence, and the books that could join them.
 *
 * There is no Save and no Cancel. Every change is saved as it is made, offline included, and the path above is the way
 * out. Pure in [state], [addBooks] and [partChooser]: [ReadingOrderEditorRoute] holds the session.
 *
 * [announcement] is what the last move came to, for a screen reader. Each new [titleFocusRequest] above zero puts
 * focus on the title: where an Undo whose button is gone leaves the reader.
 */
@Composable
fun ReadingOrderEditorPage(
    /** The series the order was made for: where the path leads back to. */
    seriesId: String,
    state: ReadingOrderEditorUiState,
    addBooks: AddBooksUiState,
    partChooser: PartChooserUiState,
    actions: ReadingOrderEditorActions,
    /** Saves the name as the page or the tab goes. The route knows whether there is still an order to name. */
    onLeaveName: (String) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSeries: (String) -> Unit,
    announcement: String,
    titleFocusRequest: Int,
    /** Grows each time a removal is undone: focus goes to the book that comes back. */
    undoRequest: Int,
) {
    val page = remember { NodeHolder() }
    val typed = remember { TypedName() }
    LaunchedEffect(titleFocusRequest) {
        if (titleFocusRequest > 0) (page.element?.querySelector("h1") as? HTMLElement)?.let(::focusAsLanding)
    }
    val ready = state as? ReadingOrderEditorUiState.Ready

    Div(attrs = {
        classes("ro")
        ref { element ->
            page.element = element
            onDispose { page.element = null }
        }
    }) {
        SeriesPathCrumb(
            ancestors = ready?.let { [SeriesCrumb(seriesId, it.seriesName)] }.orEmpty(),
            current = TITLE,
            onOpenLibrary = onOpenLibrary,
            // The editor's own way back waits for the name: Finished opens the series, a refused name stays to be fixed.
            onOpenSeries = { id -> typed.read?.invoke()?.let(actions.onFinish) ?: onOpenSeries(id) },
        )
        // Until the count of followers is in (two seconds at most) the dialog would only guess, so the button waits.
        val counting = ready?.deletion?.followers == OrderFollowersUi.Counting
        val delete: @Composable () -> Unit = {
            Button(
                kind = ButtonKind.Ghost,
                onClick = actions.onOpenDelete,
                pressable = !counting,
                attrs = {
                    classes("ro-delete")
                    if (counting) attr("aria-busy", "true")
                },
            ) {
                if (counting) Span(attrs = { classes("ro-wait") })
                Text("Delete…")
            }
        }
        PageHeader(title = TITLE, actions = delete.takeIf { ready != null })
        if (ready == null) {
            LoadingState()
        } else {
            if (!ready.isOnline) OfflineNote()
            Div(attrs = { classes("ro-cols") }) {
                OrderPanel(ready, actions, undoRequest, typed, onLeaveName)
                AddBooksPanel(ready.seriesName, addBooks, actions)
            }
            ready.deletion?.takeIf { !counting }?.let { DeleteOrderDialog(ready, it, actions) }
            PartChooserDialog(partChooser, actions.onPartChooser)
        }
        // Here from the start, so a screen reader is already listening when there is something to say. Assertive,
        // because each step of a move answers a key just pressed.
        Div(attrs = {
            classes("sr-only")
            attr("aria-live", "assertive")
        }) { Text(announcement) }
    }
}

@Composable
private fun OrderPanel(
    state: ReadingOrderEditorUiState.Ready,
    actions: ReadingOrderEditorActions,
    undoRequest: Int,
    typed: TypedName,
    onLeave: (String) -> Unit,
) {
    Div(attrs = { classes("ro-order") }) {
        Panel(title = "Order") {
            Div(attrs = { classes("ro-form") }) {
                OrderName(
                    name = state.name,
                    error = state.nameError,
                    onCommit = actions.onCommitName,
                    onLeave = onLeave,
                    typed = typed,
                    onTyping = actions.onClearNameError,
                )
                OrderSeriesRow(state.seriesName)
                P(attrs = { classes("ro-note") }) { Text(whoCanChoose(state.seriesName, state.hasSubSeries)) }
                OrderRows(state, actions, undoRequest)
            }
        }
    }
}

/** The series an order belongs to: said, not chosen. */
@Composable
internal fun OrderSeriesRow(seriesName: String) {
    Div(attrs = { classes("ro-series") }) {
        Span(attrs = { classes("ro-series-k") }) { Text("Series") }
        Span(attrs = { classes("ro-series-v") }) { Text(seriesName) }
    }
}

@Composable
private fun OfflineNote() {
    Div(attrs = {
        classes("ro-offline")
        attr("role", "status")
    }) {
        Icon(WebIcon.WifiOff, size = NOTE_ICON_SIZE)
        Div {
            P(attrs = { classes("ro-offline-t") }) { Text("You're offline") }
            P { Text("This order is saved in this browser. Others see it once you're back online.") }
        }
    }
}

@Composable
private fun DeleteOrderDialog(
    state: ReadingOrderEditorUiState.Ready,
    deletion: OrderDeletionUi,
    actions: ReadingOrderEditorActions,
) {
    ConfirmDialog(
        open = true,
        title = "Delete ${state.name}?",
        body = deletionBody(deletion.followers),
        confirmLabel = if (deletion.isDeleting) "Deleting…" else "Delete order",
        onConfirm = actions.onConfirmDelete,
        onDismiss = actions.onDismissDelete,
        busy = deletion.isDeleting,
    )
}

private const val TITLE = "Edit reading order"

private const val NOTE_ICON_SIZE = 18
