package com.calypsan.listenup.client.features.readingorder

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.showInstead
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.readingorder.components.AddBooksSheet
import com.calypsan.listenup.client.features.readingorder.components.DeleteOrderDialog
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorViewModel
import com.calypsan.listenup.client.presentation.readingorder.RemovedBookToken
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_more_options
import listenup.composeapp.generated.resources.common_loading
import listenup.composeapp.generated.resources.match_undo
import listenup.composeapp.generated.resources.series_order_added
import listenup.composeapp.generated.resources.series_order_added_one
import listenup.composeapp.generated.resources.series_order_book_removed
import listenup.composeapp.generated.resources.series_order_delete
import listenup.composeapp.generated.resources.series_order_dropped_a11y
import listenup.composeapp.generated.resources.series_order_edit_title
import listenup.composeapp.generated.resources.series_order_lift_cancelled_a11y
import listenup.composeapp.generated.resources.series_order_lifted_a11y
import listenup.composeapp.generated.resources.series_order_moved_a11y
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** What the editor asks of its view model. */
internal data class ReadingOrderEditorActions(
    val onCommitName: (name: String) -> Unit,
    val onFinish: (name: String) -> Unit,
    val onCommitNameOnLeaving: (name: String) -> Unit,
    val onClearNameError: () -> Unit,
    val onMoveUp: (entryId: String) -> Unit,
    val onMoveDown: (entryId: String) -> Unit,
    val onMoveToTop: (entryId: String) -> Unit,
    val onMoveToBottom: (entryId: String) -> Unit,
    val onLift: (entryId: String) -> Unit,
    val onMoveLifted: (toIndex: Int) -> Unit,
    val onDrop: () -> Unit,
    val onCancelLift: () -> Unit,
    val onRemove: (entryId: String) -> Unit,
    val onUndoRemove: (RemovedBookToken) -> Unit,
    val onChangeBookQuery: (String) -> Unit,
    val onToggleBook: (bookId: String) -> Unit,
    val onAddSelectedBooks: () -> Unit,
    val onClearBookPicker: () -> Unit,
    val onOpenDelete: () -> Unit,
    val onDismissDelete: () -> Unit,
    val onConfirmDelete: () -> Unit,
)

private fun ReadingOrderEditorViewModel.editorActions() =
    ReadingOrderEditorActions(
        onCommitName = ::commitName,
        onFinish = ::finish,
        onCommitNameOnLeaving = ::commitNameOnLeaving,
        onClearNameError = ::clearNameError,
        onMoveUp = ::moveUp,
        onMoveDown = ::moveDown,
        onMoveToTop = ::moveToTop,
        onMoveToBottom = ::moveToBottom,
        onLift = ::liftEntry,
        onMoveLifted = ::moveLifted,
        onDrop = ::dropLifted,
        onCancelLift = ::cancelLift,
        onRemove = ::removeEntry,
        onUndoRemove = ::undoRemove,
        onChangeBookQuery = ::changeBookQuery,
        onToggleBook = ::toggleBook,
        onAddSelectedBooks = ::addSelectedBooks,
        onClearBookPicker = ::clearBookPicker,
        onOpenDelete = ::openDelete,
        onDismissDelete = ::dismissDelete,
        onConfirmDelete = ::confirmDelete,
    )

/**
 * Edits one reading order: its name, its books and their places, or the order itself, gone. Everything saves as it is
 * done, offline too, so there is only a way back, which waits for the name to be saved.
 *
 * @param onBack the reader is done, and the screen should close.
 * @param onGone the order can't be edited any more, and the screen should close. It gets the order's name when the
 *   reader deleted it here, to say so, and null when it went some other way.
 */
@Composable
fun ReadingOrderEditorScreen(
    orderId: String,
    onBack: () -> Unit,
    onGone: (deletedOrder: String?) -> Unit,
    viewModel: ReadingOrderEditorViewModel = koinViewModel { parametersOf(orderId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ReadingOrderEditor(
        state = state,
        addBooks = viewModel.addBooks,
        events = viewModel.events,
        actions = remember(viewModel) { viewModel.editorActions() },
        onBack = onBack,
        onGone = onGone,
    )
}

/** [ReadingOrderEditorScreen] without its view model. */
@Composable
internal fun ReadingOrderEditor(
    state: ReadingOrderEditorUiState,
    addBooks: StateFlow<AddBooksUiState>,
    events: Flow<ReadingOrderEditorEvent>,
    actions: ReadingOrderEditorActions,
    onBack: () -> Unit,
    onGone: (deletedOrder: String?) -> Unit,
) {
    var isAddingBooks by rememberSaveable { mutableStateOf(false) }
    var nameBeingDeleted by rememberSaveable { mutableStateOf<String?>(null) }
    val announcement =
        editorMessages(
            events = events,
            onUndoRemove = actions.onUndoRemove,
            onBooksAdded = { isAddingBooks = false },
            onFinished = onBack,
        )

    val isGone = state is ReadingOrderEditorUiState.Gone
    val closeGone by rememberUpdatedState(onGone)
    LaunchedEffect(isGone) { if (isGone) closeGone(nameBeingDeleted) }

    // Once the order has gone its last look stays up while the screen slides away.
    var lastReady by remember { mutableStateOf<ReadingOrderEditorUiState.Ready?>(null) }
    SideEffect { if (state is ReadingOrderEditorUiState.Ready) lastReady = state }
    val ready =
        when (state) {
            is ReadingOrderEditorUiState.Ready -> state
            is ReadingOrderEditorUiState.Gone -> lastReady?.copy(deletion = null)
            is ReadingOrderEditorUiState.Loading -> null
        }
    if (ready == null) {
        LoadingEditor(onBack)
        return
    }
    // A delete that failed closed its dialog: the order is still here, and an order gone later went some other way.
    val isAsking = ready.deletion != null
    LaunchedEffect(isAsking, isGone) { if (!isAsking && !isGone) nameBeingDeleted = null }
    // The dialog waits, two seconds at most, to say who follows the order, so that its words don't change under the
    // reader. The ⋮ says it is waiting meanwhile.
    val isCounting = ready.deletion?.followers is OrderFollowersUi.Counting

    ReadingOrderEditorContent(
        state = ready,
        announcement = announcement,
        actions = actions,
        onAddBooks = { isAddingBooks = true },
        isGone = isGone,
        isCountingFollowers = isCounting,
    )

    if (isAddingBooks && !isGone) {
        // Collected only while the sheet is up: the list is worked out only for whoever is looking.
        val books by addBooks.collectAsStateWithLifecycle()
        AddBooksSheet(
            seriesName = ready.seriesName,
            state = books,
            actions = actions,
            onDismiss = {
                isAddingBooks = false
                actions.onClearBookPicker()
            },
        )
    }
    ready.deletion?.takeUnless { isCounting }?.let { deletion ->
        DeleteOrderDialog(
            orderName = ready.name,
            deletion = deletion,
            onConfirm = {
                nameBeingDeleted = ready.name
                actions.onConfirmDelete()
            },
            onDismiss = {
                nameBeingDeleted = null
                actions.onDismissDelete()
            },
        )
    }
}

@Composable
private fun LoadingEditor(onBack: () -> Unit) {
    ListenUpScaffold(
        topBar = { ListenUpTopAppBar(title = stringResource(Res.string.series_order_edit_title), onBack = onBack) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { ListenUpLoadingIndicator() }
    }
}

/**
 * Says what [events] report: snackbars for what was removed, with Undo, and what was added. A removal whose Undo
 * couldn't be saved comes again, and is offered again. Returns what a screen reader should hear about the last move.
 */
@Composable
private fun editorMessages(
    events: Flow<ReadingOrderEditorEvent>,
    onUndoRemove: (RemovedBookToken) -> Unit,
    onBooksAdded: () -> Unit,
    onFinished: () -> Unit,
): String {
    val snackbars = LocalSnackbarHostState.current
    val undoRemove by rememberUpdatedState(onUndoRemove)
    val booksAdded by rememberUpdatedState(onBooksAdded)
    val finished by rememberUpdatedState(onFinished)
    var announcement by remember { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(events, snackbars, lifecycle) {
        // Only while the screen is in view: what arrives meanwhile waits in the channel, and is said once it is back.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // The newest takes the last one's place.
            var showing: Job? = null
            events.collect { event ->
                when (event) {
                    is ReadingOrderEditorEvent.Removed -> {
                        showing?.cancel()
                        showing = launch { if (snackbars.offerUndo(event.title)) undoRemove(event.undo) }
                    }

                    is ReadingOrderEditorEvent.BooksAdded -> {
                        booksAdded()
                        // None when every chosen book got into the order some other way first: nothing to say.
                        if (event.count > 0) {
                            showing?.cancel()
                            showing = launch { val _ = snackbars.showInstead(addedMessage(event.count)) }
                        }
                    }

                    // Said where the screen closes, which may be before this arrives.
                    is ReadingOrderEditorEvent.Deleted -> {}

                    is ReadingOrderEditorEvent.Finished -> {
                        finished()
                    }

                    is ReadingOrderEditorEvent.Moved,
                    is ReadingOrderEditorEvent.Lifted,
                    is ReadingOrderEditorEvent.Dropped,
                    is ReadingOrderEditorEvent.LiftCancelled,
                    -> {
                        event.spoken()?.let { announcement = it }
                    }
                }
            }
        }
    }
    return announcement
}

/** Says [title] was removed. True when the reader wants it back. */
private suspend fun SnackbarHostState.offerUndo(title: String): Boolean =
    showInstead(
        message = getString(Res.string.series_order_book_removed, title),
        actionLabel = getString(Res.string.match_undo),
        duration = SnackbarDuration.Long,
    ) == SnackbarResult.ActionPerformed

private suspend fun addedMessage(count: Int): String =
    if (count == 1) getString(Res.string.series_order_added_one) else getString(Res.string.series_order_added, count)

/** What a screen reader says of a move; null for events with a message of their own. */
private suspend fun ReadingOrderEditorEvent.spoken(): String? =
    when (this) {
        is ReadingOrderEditorEvent.Moved -> {
            getString(Res.string.series_order_moved_a11y, title, position, total)
        }

        is ReadingOrderEditorEvent.Lifted -> {
            getString(Res.string.series_order_lifted_a11y, title, position, total)
        }

        is ReadingOrderEditorEvent.Dropped -> {
            getString(Res.string.series_order_dropped_a11y, title, position, total)
        }

        is ReadingOrderEditorEvent.LiftCancelled -> {
            getString(Res.string.series_order_lift_cancelled_a11y, title, position, total)
        }

        is ReadingOrderEditorEvent.Removed,
        is ReadingOrderEditorEvent.BooksAdded,
        is ReadingOrderEditorEvent.Deleted,
        is ReadingOrderEditorEvent.Finished,
        -> {
            null
        }
    }

/**
 * The bar's ⋮, holding the one thing that isn't done by changing the order: deleting it. While [isWaiting] for the
 * delete dialog, it shows that in its place.
 */
@Composable
internal fun EditorOverflowMenu(
    onDelete: () -> Unit,
    isWaiting: Boolean,
) {
    val haptics = LocalHaptics.current
    var isOpen by remember { mutableStateOf(false) }
    if (isWaiting) {
        val waiting = stringResource(Res.string.common_loading)
        Box(
            modifier = Modifier.size(MinTouchTarget).semantics { contentDescription = waiting },
            contentAlignment = Alignment.Center,
        ) {
            ListenUpLoadingIndicator(modifier = Modifier.size(WAITING_SIZE))
        }
        return
    }
    Box {
        IconButton(
            onClick = {
                haptics.press()
                isOpen = true
            },
        ) {
            Icon(ListenUpIcons.MoreVert, contentDescription = stringResource(Res.string.book_detail_more_options))
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.series_order_delete)) },
                onClick = {
                    haptics.press()
                    isOpen = false
                    onDelete()
                },
            )
        }
    }
}

/** The waiting indicator in the ⋮'s place, the size of its glyph's surroundings. */
private val WAITING_SIZE = 32.dp
