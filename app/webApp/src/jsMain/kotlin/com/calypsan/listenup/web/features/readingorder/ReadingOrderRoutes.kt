package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.web.design.DismissToast
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.design.ToastAction
import com.calypsan.listenup.web.design.ToastTone
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.rememberSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * `/series/{id}/order/{orderId}`: opens the order's editor, says what its events say, and leaves for the series once
 * the order is gone, whether it was deleted here or somewhere else.
 *
 * Each new [titleFocusRequest] above zero puts focus on the page's title.
 */
@Composable
internal fun ReadingOrderEditorRoute(
    seriesId: String,
    orderId: String,
    router: Router,
    openReadingOrderEditor: OpenReadingOrderEditor,
    onToast: (String) -> Unit,
    onActionToast: ShowActionToast,
    titleFocusRequest: Int,
    /** Lives on after the editor closes: "Deleted …" can come once it has. */
    outliving: CoroutineScope,
) {
    val session = rememberSession(orderId) { openReadingOrderEditor(orderId) }
    var announcement by remember(session) { mutableStateOf("") }
    var undoRequest by remember(session) { mutableIntStateOf(0) }

    EditorEvents(
        session = session,
        onAnnounce = { announcement = it },
        onToast = onToast,
        onActionToast = onActionToast,
        onUndone = { undoRequest++ },
    )
    val toast by rememberUpdatedState(onToast)
    LaunchedEffect(session) {
        var isDeleting = false
        session.state.collect { state ->
            when (state) {
                ReadingOrderEditorUiState.Loading -> {}

                is ReadingOrderEditorUiState.Ready -> {
                    isDeleting = state.deletion?.isDeleting == true
                }

                ReadingOrderEditorUiState.Gone -> {
                    if (isDeleting) {
                        val _ =
                            outliving.launch {
                                withTimeoutOrNull(FAREWELL_MS) {
                                    session.events.filterIsInstance<ReadingOrderEditorEvent.Deleted>().first()
                                }?.let { toast(deleted(it)) }
                            }
                    }
                    // Replaced, not pushed: Back must not lead to the editor of an order that no longer exists.
                    router.replace(Routes.series(seriesId))
                }
            }
        }
    }

    ReadingOrderEditorPage(
        seriesId = seriesId,
        state = session.state.collectAsState().value,
        addBooks = session.addBooks.collectAsState().value,
        actions = session.actions,
        onOpenLibrary = { router.navigate(Routes.library) },
        onOpenSeries = { id -> router.navigate(Routes.series(id)) },
        announcement = announcement,
        titleFocusRequest = titleFocusRequest,
        undoRequest = undoRequest,
    )
}

/** The editor's one collector of events: a move is announced, the rest are toasts, and a removal's has Undo. */
@Composable
private fun EditorEvents(
    session: ReadingOrderEditorSession,
    onAnnounce: (String) -> Unit,
    onToast: (String) -> Unit,
    onActionToast: ShowActionToast,
    onUndone: () -> Unit,
) {
    val toast by rememberUpdatedState(onToast)
    val actionToast by rememberUpdatedState(onActionToast)
    val announce by rememberUpdatedState(onAnnounce)
    val undone by rememberUpdatedState(onUndone)
    LaunchedEffect(session) {
        var dismissRemoved: DismissToast = {}
        try {
            session.events.collect { event ->
                spoken(event)?.let(announce)
                when (event) {
                    is ReadingOrderEditorEvent.Removed -> {
                        // Before the new one shows: the queue folds a toast into one that says the same words, and the
                        // older one's Undo is for another removal.
                        dismissRemoved()
                        dismissRemoved =
                            actionToast(
                                text = "Removed ${event.title}",
                                tone = ToastTone.Notice,
                                action =
                                    ToastAction("Undo") {
                                        session.actions.onUndoRemove(event.undo)
                                        undone()
                                    },
                            )
                    }

                    is ReadingOrderEditorEvent.BooksAdded -> {
                        if (event.count > 0) toast(booksAdded(event.count))
                    }

                    is ReadingOrderEditorEvent.Deleted -> {
                        toast(deleted(event))
                    }

                    is ReadingOrderEditorEvent.Moved,
                    is ReadingOrderEditorEvent.Lifted,
                    is ReadingOrderEditorEvent.Dropped,
                    is ReadingOrderEditorEvent.LiftCancelled,
                    ReadingOrderEditorEvent.Finished,
                    -> {}
                }
            }
        } finally {
            dismissRemoved()
        }
    }
}

private fun deleted(event: ReadingOrderEditorEvent.Deleted): String = "Deleted ${event.orderName}"

/** How long "Deleted …" is listened for after the editor has closed. It may have been said already. */
private const val FAREWELL_MS = 5_000L
