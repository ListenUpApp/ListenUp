package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import kotlinx.coroutines.Job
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
) {
    val session = rememberSession(orderId) { openReadingOrderEditor(orderId) }
    var announcement by remember(session) { mutableStateOf("") }
    var undoRequest by remember(session) { mutableIntStateOf(0) }

    EditorEvents(
        session = session,
        // The live region speaks only what changed: the same words twice in a row (two steps that land on the same
        // position after a sync) get an invisible space, so the second is said too.
        onAnnounce = { words -> announcement = if (announcement == words) "$words$REPEAT_MARK" else words },
        onToast = onToast,
        onActionToast = onActionToast,
        onUndone = { undoRequest++ },
        onFinished = { router.navigate(Routes.series(seriesId)) },
    )
    PartsAddedToasts(session, onActionToast, onUndone = { undoRequest++ })
    val toast by rememberUpdatedState(onToast)
    val deleting = remember(session) { DeletingNow() }
    LaunchedEffect(session) {
        session.state.collect { state ->
            when (state) {
                ReadingOrderEditorUiState.Loading -> {}

                is ReadingOrderEditorUiState.Ready -> {
                    deleting.value = state.deletion?.isDeleting == true
                }

                ReadingOrderEditorUiState.Gone -> {
                    // Replaced, not pushed: Back must not lead to the editor of an order that no longer exists.
                    router.replace(Routes.series(seriesId))
                }
            }
        }
    }
    // A delete carries on when the page goes, whether the order's going took it or the reader left first, so its
    // "Deleted …" is listened for somewhere that outlives the page.
    DisposableEffect(session) {
        onDispose {
            if (deleting.value) {
                // Its own scope: the page's, and the series page's around it, may both be going. Bounded by the wait.
                val _ =
                    CoroutineScope(Job()).launch {
                        withTimeoutOrNull(FAREWELL_MS) {
                            session.events.filterIsInstance<ReadingOrderEditorEvent.Deleted>().first()
                        }?.let { toast(deleted(it)) }
                    }
            }
        }
    }

    ReadingOrderEditorPage(
        seriesId = seriesId,
        state = session.state.collectAsState().value,
        addBooks = session.addBooks.collectAsState().value,
        partChooser = session.partChooser.collectAsState().value,
        actions = session.actions,
        // Read at the moment of leaving, not as last drawn: an order that has gone takes the page with it before the
        // page has drawn it gone, and there is nothing left to name.
        onLeaveName = { name ->
            if (session.state.value is ReadingOrderEditorUiState.Ready) session.actions.onCommitNameOnLeaving(name)
        },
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
    onFinished: () -> Unit,
) {
    val finished by rememberUpdatedState(onFinished)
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
                        // older one's Undo is for another removal. An Undo that could not be saved comes back as the
                        // same removal, and gets its Undo again.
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

                    ReadingOrderEditorEvent.Finished -> {
                        finished()
                    }

                    is ReadingOrderEditorEvent.Moved,
                    is ReadingOrderEditorEvent.Lifted,
                    is ReadingOrderEditorEvent.Dropped,
                    is ReadingOrderEditorEvent.LiftCancelled,
                    -> {}
                }
            }
        } finally {
            dismissRemoved()
        }
    }
}

/** "Added Lucky Tom", with an Undo that takes the parts out again and puts a book they replaced back. */
@Composable
private fun PartsAddedToasts(
    session: ReadingOrderEditorSession,
    onActionToast: ShowActionToast,
    onUndone: () -> Unit,
) {
    val actionToast by rememberUpdatedState(onActionToast)
    val undone by rememberUpdatedState(onUndone)
    LaunchedEffect(session) {
        var dismiss: DismissToast = {}
        try {
            session.partsAdded.collect { added ->
                // Before the new one shows: two with the same words fold into one, with the older one's Undo.
                dismiss()
                dismiss =
                    actionToast(
                        text = partsAdded(added),
                        tone = ToastTone.Notice,
                        action =
                            ToastAction("Undo", spokenLabel = spokenUndo(added)) {
                                session.actions.onUndoPartsAdded(added.undo)
                                undone()
                            },
                    )
            }
        } finally {
            dismiss()
        }
    }
}

private fun deleted(event: ReadingOrderEditorEvent.Deleted): String = "Deleted ${event.orderName}"

/** Whether a delete has begun. Plain, not state: nothing is drawn from it. */
private class DeletingNow {
    var value = false
}

/** Makes the same words a change the live region speaks again; nothing a reader sees. */
private const val REPEAT_MARK = "\u00A0"

/** How long "Deleted …" is listened for after the editor has closed. It may have been said already. */
private const val FAREWELL_MS = 5_000L
