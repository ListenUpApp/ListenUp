package com.calypsan.listenup.client.features.readingorder

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import com.calypsan.listenup.client.design.components.offerUndo
import com.calypsan.listenup.client.design.components.showInstead
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.readingorder.components.AddBooksSheet
import com.calypsan.listenup.client.features.readingorder.components.DeleteOrderDialog
import com.calypsan.listenup.client.features.readingorder.partchooser.PartChooserPage
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartsAdded
import com.calypsan.listenup.client.presentation.readingorder.PartsAddedToken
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
import listenup.composeapp.generated.resources.series_order_added
import listenup.composeapp.generated.resources.series_order_added_mixed
import listenup.composeapp.generated.resources.series_order_added_mixed_undo_a11y
import listenup.composeapp.generated.resources.series_order_added_one
import listenup.composeapp.generated.resources.series_order_added_part
import listenup.composeapp.generated.resources.series_order_added_parts
import listenup.composeapp.generated.resources.series_order_added_parts_undo_a11y
import listenup.composeapp.generated.resources.series_order_added_undo_a11y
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
    val onChooseWholeBook: (bookId: String) -> Unit,
    val onPartChooser: (PartChooserEvent) -> Unit,
    val onUndoPartsAdded: (PartsAddedToken) -> Unit,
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
        onChooseWholeBook = ::chooseWholeBook,
        onPartChooser = ::onPartChooserEvent,
        onUndoPartsAdded = ::undoPartsAdded,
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
    val chooser by viewModel.partChooser.collectAsStateWithLifecycle()
    ReadingOrderEditor(
        state = state,
        addBooks = viewModel.addBooks,
        chooser = chooser,
        events = viewModel.events,
        partsAdded = viewModel.partsAdded,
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
    chooser: PartChooserUiState,
    events: Flow<ReadingOrderEditorEvent>,
    partsAdded: Flow<PartsAdded>,
    actions: ReadingOrderEditorActions,
    onBack: () -> Unit,
    onGone: (deletedOrder: String?) -> Unit,
) {
    var isAddingBooks by rememberSaveable { mutableStateOf(false) }
    // Kept here, for the chooser takes the sheet away and brings it back. Each new Add books starts at the top.
    var timesAdding by rememberSaveable { mutableIntStateOf(0) }
    val booksToAdd = rememberSaveable(timesAdding, saver = LazyListState.Saver) { LazyListState() }
    var nameBeingDeleted by rememberSaveable { mutableStateOf<String?>(null) }
    val announcement =
        editorMessages(
            events = events,
            partsAdded = partsAdded,
            actions = actions,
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

    // The row the chooser is opened from, and once it is open, the one for a screen reader to come back to.
    var chosenFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var returnTo by rememberSaveable { mutableStateOf<String?>(null) }
    val isChoosing = chooser !is PartChooserUiState.Closed && !isGone
    LaunchedEffect(isChoosing) {
        if (isChoosing && chosenFrom != null) {
            returnTo = chosenFrom
            chosenFrom = null
        }
    }
    val saved = rememberSaveableStateHolder()
    // The chooser takes the editor's place, and gives it back as it was: its scroll, and a name half typed.
    AnimatedContent(
        targetState = chooser,
        contentKey = { it !is PartChooserUiState.Closed && !isGone },
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "PartChooser",
    ) { shown ->
        if (shown !is PartChooserUiState.Closed && !isGone) {
            PartChooserPage(state = shown, onEvent = actions.onPartChooser)
        } else {
            saved.SaveableStateProvider("editor") {
                ReadingOrderEditorContent(
                    state = ready,
                    announcement = announcement,
                    actions = actions,
                    onAddBooks = {
                        timesAdding++
                        isAddingBooks = true
                    },
                    onChooseChapters = { entryId ->
                        chosenFrom = entryId
                        actions.onPartChooser(PartChooserEvent.OpenForRow(entryId))
                    },
                    returnTo = returnTo?.takeUnless { isChoosing },
                    onReturned = { returnTo = null },
                    isGone = isGone,
                    isCountingFollowers = isCounting,
                )
            }
        }
    }

    // The sheet waits under the chooser when that was opened from it: what is ticked and searched is still there.
    if (isAddingBooks && !isGone && !isChoosing) {
        // Collected only while the sheet is up: the list is worked out only for whoever is looking.
        val books by addBooks.collectAsStateWithLifecycle()
        AddBooksSheet(
            state = books,
            actions = actions,
            onDismiss = {
                isAddingBooks = false
                actions.onClearBookPicker()
            },
            list = booksToAdd,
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
 * Says what [events] and [partsAdded] report: snackbars for what was removed and which parts were added, with Undo,
 * and for books that were added. What an Undo couldn't save comes again, and is offered again. Returns what a screen
 * reader should hear about the last move.
 */
@Composable
private fun editorMessages(
    events: Flow<ReadingOrderEditorEvent>,
    partsAdded: Flow<PartsAdded>,
    actions: ReadingOrderEditorActions,
    onBooksAdded: () -> Unit,
    onFinished: () -> Unit,
): String {
    val snackbars by rememberUpdatedState(LocalSnackbarHostState.current)
    val undo by rememberUpdatedState(actions)
    val booksAdded by rememberUpdatedState(onBooksAdded)
    val finished by rememberUpdatedState(onFinished)
    var announcement by remember { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(events, partsAdded, lifecycle) {
        // Only while the screen is in view: what arrives meanwhile waits in the channel, and is said once it is back.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // The newest takes the last one's place.
            var showing: Job? = null
            launch {
                partsAdded.collect { added ->
                    booksAdded()
                    showing?.cancel()
                    showing =
                        launch {
                            if (snackbars.offerUndo(added.message(), added.spokenUndo())) {
                                undo
                                    .onUndoPartsAdded(added.undo)
                            }
                        }
                }
            }
            events.collect { event ->
                when (event) {
                    is ReadingOrderEditorEvent.Removed -> {
                        showing?.cancel()
                        showing =
                            launch {
                                if (snackbars.offerUndo(getString(Res.string.series_order_book_removed, event.title))) {
                                    undo.onUndoRemove(event.undo)
                                }
                            }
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

private suspend fun addedMessage(count: Int): String =
    if (count == 1) getString(Res.string.series_order_added_one) else getString(Res.string.series_order_added, count)

/** "Added Lucky Tom", "Added 2 parts", or how many things when whole books came with them. */
private suspend fun PartsAdded.message(): String =
    when {
        bookCount > 0 -> getString(Res.string.series_order_added_mixed, names.size + bookCount)
        names.size == 1 -> getString(Res.string.series_order_added_part, names.single())
        else -> getString(Res.string.series_order_added_parts, names.size)
    }

/** "Undo: added Lucky Tom": [message], on the button that takes it back. */
private suspend fun PartsAdded.spokenUndo(): String =
    when {
        bookCount > 0 -> getString(Res.string.series_order_added_mixed_undo_a11y, names.size + bookCount)
        names.size == 1 -> getString(Res.string.series_order_added_undo_a11y, names.single())
        else -> getString(Res.string.series_order_added_parts_undo_a11y, names.size)
    }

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
