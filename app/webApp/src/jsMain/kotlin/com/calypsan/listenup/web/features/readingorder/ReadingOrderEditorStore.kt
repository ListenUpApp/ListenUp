package com.calypsan.listenup.web.features.readingorder

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartsAdded
import com.calypsan.listenup.client.presentation.readingorder.PartsAddedToken
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorViewModel
import com.calypsan.listenup.client.presentation.readingorder.RemovedBookToken
import com.calypsan.listenup.web.nav.RouteSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf

/** One open reading order: what its editor shows, what it can do, and the teardown for it. */
class ReadingOrderEditorSession(
    val state: StateFlow<ReadingOrderEditorUiState>,
    /** The books that can be added. Collect it only while they are on screen: it works only then. */
    val addBooks: StateFlow<AddBooksUiState>,
    /** The chapter chooser, which makes a part of a book. Collect it only while the editor is on screen. */
    val partChooser: StateFlow<PartChooserUiState>,
    /** What to say, and the Undo after a removal. One collector. */
    val events: Flow<ReadingOrderEditorEvent>,
    /** Parts that were added: what to say, and the Undo for it. One collector. */
    val partsAdded: Flow<PartsAdded>,
    val actions: ReadingOrderEditorActions,
    override val close: () -> Unit,
) : RouteSession

/** Everything the editor can ask for. Each change saves as it is made. */
class ReadingOrderEditorActions(
    /** Save the name on Enter. A refused name shows under the field. */
    val onCommitName: (name: String) -> Unit,
    /** Save the name on every other way out. A refused one goes to the app's usual error message. */
    val onCommitNameOnLeaving: (name: String) -> Unit,
    /** The editor's way back: save the name, then [ReadingOrderEditorEvent.Finished]. A refused name keeps the page. */
    val onFinish: (name: String) -> Unit,
    /** The name is being typed again: take its error away. */
    val onClearNameError: () -> Unit,
    /** Put a row at an index, counted from 0. */
    val onMoveTo: (entryId: String, toIndex: Int) -> Unit,
    val onMoveUp: (entryId: String) -> Unit,
    val onMoveDown: (entryId: String) -> Unit,
    val onMoveToTop: (entryId: String) -> Unit,
    val onMoveToBottom: (entryId: String) -> Unit,
    /** Pick a row up. Every lift ends with [onDrop] or [onCancelLift]. */
    val onLift: (entryId: String) -> Unit,
    /** Move the lifted row to an index, counted from 0. Nothing is saved until [onDrop]. */
    val onMoveLifted: (toIndex: Int) -> Unit,
    val onDrop: () -> Unit,
    val onCancelLift: () -> Unit,
    val onRemove: (entryId: String) -> Unit,
    val onUndoRemove: (RemovedBookToken) -> Unit,
    val onBookQuery: (query: String) -> Unit,
    val onToggleBook: (bookId: String) -> Unit,
    /** Add the whole of a book, instead of the parts chosen of it. */
    val onChooseWholeBook: (bookId: String) -> Unit,
    /** Open, use and close the chapter chooser. */
    val onPartChooser: (PartChooserEvent) -> Unit,
    val onUndoPartsAdded: (PartsAddedToken) -> Unit,
    /** The list of books went away without adding: forget its search and what was chosen. */
    val onClearBooks: () -> Unit,
    val onAddBooks: () -> Unit,
    val onOpenDelete: () -> Unit,
    val onDismissDelete: () -> Unit,
    val onConfirmDelete: () -> Unit,
)

/** How the editor gets its session. Production resolves the ViewModel ([graphReadingOrderEditor]); specs hand one over. */
typealias OpenReadingOrderEditor = (orderId: String) -> ReadingOrderEditorSession

/**
 * The production source: the shared [ReadingOrderEditorViewModel], built for one order. The id is a constructor
 * parameter, so the route keys its session on it.
 */
fun graphReadingOrderEditor(koin: Koin): OpenReadingOrderEditor =
    { orderId ->
        val viewModel = koin.get<ReadingOrderEditorViewModel> { parametersOf(orderId) }
        val store = ViewModelStore().apply { put(orderId, viewModel) }
        ReadingOrderEditorSession(
            state = viewModel.state,
            addBooks = viewModel.addBooks,
            partChooser = viewModel.partChooser,
            events = viewModel.events,
            partsAdded = viewModel.partsAdded,
            actions =
                ReadingOrderEditorActions(
                    onCommitName = viewModel::commitName,
                    onCommitNameOnLeaving = viewModel::commitNameOnLeaving,
                    onFinish = viewModel::finish,
                    onClearNameError = viewModel::clearNameError,
                    onMoveTo = viewModel::moveEntry,
                    onMoveUp = viewModel::moveUp,
                    onMoveDown = viewModel::moveDown,
                    onMoveToTop = viewModel::moveToTop,
                    onMoveToBottom = viewModel::moveToBottom,
                    onLift = viewModel::liftEntry,
                    onMoveLifted = viewModel::moveLifted,
                    onDrop = viewModel::dropLifted,
                    onCancelLift = viewModel::cancelLift,
                    onRemove = viewModel::removeEntry,
                    onUndoRemove = viewModel::undoRemove,
                    onBookQuery = viewModel::changeBookQuery,
                    onToggleBook = viewModel::toggleBook,
                    onChooseWholeBook = viewModel::chooseWholeBook,
                    onPartChooser = viewModel::onPartChooserEvent,
                    onUndoPartsAdded = viewModel::undoPartsAdded,
                    onClearBooks = viewModel::clearBookPicker,
                    onAddBooks = viewModel::addSelectedBooks,
                    onOpenDelete = viewModel::openDelete,
                    onDismissDelete = viewModel::dismissDelete,
                    onConfirmDelete = viewModel::confirmDelete,
                ),
            close = store::clear,
        )
    }
