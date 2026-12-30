package com.calypsan.listenup.client.presentation.readingorder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.domain.readingorder.isAboutTheName
import com.calypsan.listenup.client.domain.readingorder.observeReadingOrderAccess
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.domain.repository.AddableBookSearch
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.shelf.reorderedBy
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import com.calypsan.listenup.domain.readingorder.ReadingOrderPartName
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * ViewModel for the editor of one reading order: its name, its books and their sequence, and deleting it.
 *
 * Every change saves as it is made, offline included, so there is nothing to save or discard on the way out. The
 * order is open only while it exists and the reader may change it; after that the state is
 * [ReadingOrderEditorUiState.Gone] and every action does nothing.
 *
 * A rearrangement shows at once, ahead of its save. Until the stored order catches up the rows follow the reader's,
 * so neither the save nor another device's change makes them jump.
 *
 * @param orderId the order to edit.
 */
class ReadingOrderEditorViewModel internal constructor(
    orderId: String,
    private val readingOrderRepository: ReadingOrderRepository,
    bookRepository: BookRepository,
    addableBooks: AddableBookSearch,
    seriesRepository: SeriesRepository,
    userRepository: UserRepository,
    permissionsRepository: PermissionsRepository,
    networkMonitor: NetworkMonitor,
    availabilities: FeatureAvailabilities,
    private val errorBus: ErrorBus,
) : ViewModel() {
    /**
     * The rule for a part's name, and how long one may be. Exposed because Swift Export reaches only what a public
     * signature names.
     */
    val partNameRule: ReadingOrderPartName = ReadingOrderPartName

    private val id = ReadingOrderId(orderId)

    private val inputs = MutableStateFlow(EditorInputs())

    /** The entries taken out that the stored order may still list, so that a second tap on one does nothing. */
    private val leaving = mutableSetOf<String>()

    /** The order as stored. Read by value too, so that an action sees the change the one before it made. */
    private val contents: StateFlow<ReadingOrderContents> =
        observeReadingOrderContents(
            orderId = id,
            readingOrders = readingOrderRepository,
            seriesRepository = seriesRepository,
            bookRepository = bookRepository,
            access = observeReadingOrderAccess(userRepository, permissionsRepository),
        ).onEach { if (it is ReadingOrderContents.Open) catchUp(it) }
            .stateIn(viewModelScope, WhileSubscribedForUi, ReadingOrderContents.Loading)

    private val eventChannel = Channel<ReadingOrderEditorEvent>(Channel.BUFFERED)

    private val additions =
        ReadingOrderAdditions(
            id = id,
            orders = readingOrderRepository,
            contents = contents,
            books = bookRepository,
            search = addableBooks,
            guestsSupport = availabilities.observe(ServerFeature.READING_ORDER_GUESTS),
            errorBus = errorBus,
            write = ::write,
            onBooksAdded = { count ->
                val _ = eventChannel.trySend(ReadingOrderEditorEvent.BooksAdded(count))
            },
        )

    private val partsSupport: Flow<FeatureAvailability> = availabilities.observe(ServerFeature.READING_ORDER_PARTS)

    /** The order being edited. */
    val state: StateFlow<ReadingOrderEditorUiState> =
        combine(
            flow = contents,
            flow2 = inputs,
            flow3 = networkMonitor.onlineFlow,
            flow4 = availabilities.observe(ServerFeature.EDIT_READING_ORDER),
            flow5 = partsSupport,
        ) { current, input, online, editing, parts ->
            when (current) {
                is ReadingOrderContents.Loading -> {
                    ReadingOrderEditorUiState.Loading
                }

                is ReadingOrderContents.Gone -> {
                    ReadingOrderEditorUiState.Gone
                }

                is ReadingOrderContents.Open -> {
                    readyState(
                        contents = current,
                        input = input,
                        isOnline = online,
                        editing = editing,
                    ).copy(partsSupport = parts, dividableBooks = current.dividableBooks)
                }
            }
        }.stateIn(viewModelScope, WhileSubscribedForUi, ReadingOrderEditorUiState.Loading)

    /** The books that could go in the order. Worked out only while something collects it. */
    val addBooks: StateFlow<AddBooksUiState> =
        combine(additions.picker.state, partsSupport) { books, parts ->
            if (books is AddBooksUiState.Ready) books.copy(partsSupport = parts) else books
        }.stateIn(viewModelScope, WhileSubscribedForUi, AddBooksUiState.Loading)

    /** What the chapter chooser shows, and the part it would save. */
    private val partChoice: StateFlow<PartChoice> =
        additions.chooser.choice
            .stateIn(viewModelScope, WhileSubscribedForUi, PartChoice(PartChooserUiState.Closed))

    /** The chapter chooser, which makes a part of a book: see [onPartChooserEvent]. */
    val partChooser: StateFlow<PartChooserUiState> =
        partChoice.map { it.state }.stateIn(viewModelScope, WhileSubscribedForUi, PartChooserUiState.Closed)

    /** Parts were added, from the chooser or the list of books: what to announce, and to offer Undo for. */
    val partsAdded: Flow<PartsAdded> = additions.partsAdded

    /** One-shot events: what to announce, and what to offer Undo for. */
    val events: Flow<ReadingOrderEditorEvent> = eventChannel.receiveAsFlow()

    /** One write at a time, in the order the reader made them. */
    private val writes = Mutex()

    /** The name [finish] is saving, or has saved or reported. Null again when that name was refused. */
    private var finishing: String? = null

    /** The question to the server how many people follow the order, for the delete dialog that is open. */
    private var counting: Job? = null

    /** The removals that can still be undone. */
    private val undoable = mutableMapOf<RemovedBookToken, RemovedBook>()

    // ── Name ────────────────────────────────────────────────────────────────────

    /**
     * Save [name]: when its field loses focus, and on Done or Enter. A name that is refused shows as
     * [ReadingOrderEditorUiState.Ready.nameError], and the saved one stays. To close the screen, use [finish] or
     * [commitNameOnLeaving].
     */
    fun commitName(name: String) {
        if (open() == null) return
        val shown = shownName()
        write { saveName(name, shown)?.let(::refuseName) }
    }

    /**
     * The reader is done: save [name], then [ReadingOrderEditorEvent.Finished] says to close. A name that is refused
     * shows as [ReadingOrderEditorUiState.Ready.nameError] instead, and the screen stays. Any other failure is
     * reported and closes it all the same, since staying wouldn't help. Asking again does nothing, unless the name
     * was refused.
     */
    fun finish(name: String) {
        if (open() == null || finishing != null) return
        finishing = name.trim()
        val shown = shownName()
        write {
            val error = saveName(name, shown)
            if (error?.isAboutTheName == true) {
                finishing = null
            } else {
                val _ = eventChannel.trySend(ReadingOrderEditorEvent.Finished)
            }
            error?.let(::refuseName)
        }
    }

    /**
     * Save [name] as the screen closes, when there is no field left to show an error under: a name that is refused is
     * reported like any other failure. Does nothing when [name] is the one the screen was showing as saved, or the
     * one [finish] closed it with. Unless a change made before it is still being saved, the save has started by the
     * time this returns.
     */
    fun commitNameOnLeaving(name: String) {
        if (open() == null) return
        val shown = shownName()
        // No read of the order first: a closing browser tab is gone before one returns. With no write ahead of it,
        // the rename has started by the time this returns. The repository leaves a name that is already stored alone.
        write {
            val trimmed = name.trim()
            if (trimmed == finishing || trimmed == shown) return@write
            when (val result = readingOrderRepository.rename(id, name)) {
                is AppResult.Success -> clearNameError()

                // Deleted meanwhile: there is no name left to save.
                is AppResult.Failure -> if (result.error !is ReadingOrderError.NotFound) errorBus.emit(result.error)
            }
        }
    }

    /** The saved name as the screen shows it. A newer one from another device may already be stored. */
    private fun shownName(): String? = (state.value as? ReadingOrderEditorUiState.Ready)?.name

    /**
     * Saves [name], and returns why it couldn't be, if it couldn't. There is nothing to save when it is the name that
     * was [shown]: the reader changed nothing, and saving it would undo another device's rename.
     */
    private suspend fun saveName(
        name: String,
        shown: String?,
    ): AppError? {
        // As stored now: losing focus on the way out may have saved this very name already.
        val stored = storedOrder()
        if (stored != null && name.trim() != shown && name.trim() != stored.name) {
            val result = readingOrderRepository.rename(id, name)
            if (result is AppResult.Failure) return result.error
        }
        clearNameError()
        return null
    }

    /** The reader is typing a name again: take the error away. */
    fun clearNameError() {
        inputs.update { it.copy(nameError = null) }
    }

    private fun refuseName(error: AppError) {
        if (error.isAboutTheName) inputs.update { it.copy(nameError = error) } else errorBus.emit(error)
    }

    // ── Sequence ────────────────────────────────────────────────────────────────

    /** Move a row so that it ends up at [toIndex], counted from 0 with the row itself taken out. */
    fun moveEntry(
        entryId: String,
        toIndex: Int,
    ) {
        move(entryId) { toIndex }
    }

    /** Move a row one place towards the start. */
    fun moveUp(entryId: String) {
        move(entryId) { it - 1 }
    }

    /** Move a row one place towards the end. */
    fun moveDown(entryId: String) {
        move(entryId) { it + 1 }
    }

    /** Move a row to the start. */
    fun moveToTop(entryId: String) {
        move(entryId) { 0 }
    }

    /** Move a row to the end. */
    fun moveToBottom(entryId: String) {
        move(entryId) { Int.MAX_VALUE }
    }

    private fun move(
        entryId: String,
        target: (index: Int) -> Int,
    ) {
        dropLifted()
        val rows = open()?.let { inputs.value.shownRows(it) } ?: return
        val moved = rows.moved(entryId, target) ?: return
        announce(moved, entryId, ReadingOrderEditorEvent::Moved)
        save(moved)
    }

    /**
     * Pick a row up, to drag it or to move it by keyboard. Until [dropLifted] or [cancelLift], [moveLifted] moves it
     * without saving and no other device's change moves the rows. One still lifted is put down first.
     */
    fun liftEntry(entryId: String) {
        dropLifted()
        val rows = open()?.let { inputs.value.shownRows(it) } ?: return
        if (rows.none { it.entryId == entryId }) return
        inputs.update { it.copy(lift = Lift(entryId, start = rows.map { row -> row.entryId })) }
        announce(rows, entryId, ReadingOrderEditorEvent::Lifted)
    }

    /** Move the lifted row to [toIndex], counted as in [moveEntry]. */
    fun moveLifted(toIndex: Int) {
        val contents = open() ?: return
        val input = inputs.value
        val lift = input.lift ?: return
        val moved = input.shownRows(contents).moved(lift.entryId) { toIndex } ?: return
        val lifted = lift.movedTo(moved, resting = input.restingRows(contents))
        inputs.update { it.copy(lift = lifted) }
        announce(moved, lift.entryId, ReadingOrderEditorEvent::Moved)
    }

    /**
     * Put the lifted row down, and save once if it moved. Only that row moves: what another device did to the others
     * meanwhile shows now, and stays.
     */
    fun dropLifted() {
        val contents = open() ?: return
        val input = inputs.value
        val lift = input.lift ?: return
        val resting = input.restingRows(contents)
        val dropped = lift.putDownOn(resting)
        inputs.update { it.copy(lift = null) }
        announce(dropped, lift.entryId, ReadingOrderEditorEvent::Dropped)
        if (dropped != resting) save(dropped)
    }

    /** Put the lifted row back where it was. */
    fun cancelLift() {
        val contents = open() ?: return
        val lift = inputs.value.lift ?: return
        inputs.update { it.copy(lift = null) }
        announce(inputs.value.shownRows(contents), lift.entryId, ReadingOrderEditorEvent::LiftCancelled)
    }

    private fun save(rows: List<OrderedBookRow>) {
        val arrangement = Arrangement(rows.map { it.entryId })
        inputs.update { it.copy(arrangement = arrangement, lift = null) }
        write {
            when (val result = readingOrderRepository.reorder(id, arrangement.order.map(::ReadingOrderEntryId))) {
                is AppResult.Success -> {
                    release(arrangement)
                }

                is AppResult.Failure -> {
                    inputs.update { if (it.arrangement === arrangement) it.copy(arrangement = null) else it }
                    errorBus.emit(result.error)
                }
            }
        }
    }

    /**
     * [saved] is stored: show the stored order from now on. [contents] may already be up to date, another device's
     * change on top included, and then nothing more will come to say so.
     */
    private suspend fun release(saved: Arrangement) {
        val stored = storedOrder()?.entries
        val known = (contents.value as? ReadingOrderContents.Open)?.run { order.entries }
        val awaited = if (stored == known) null else saved.copy(savedOver = known)
        inputs.update { if (it.arrangement === saved) it.copy(arrangement = awaited) else it }
    }

    /**
     * The order is now stored as in [current]: stop showing the reader's own arrangement once it is stored, or once
     * it was and something newer has replaced it.
     */
    private fun catchUp(current: ReadingOrderContents.Open) {
        val _ = leaving.retainAll(current.order.entries.map { it.id.value })
        inputs.update { input ->
            val arrangement = input.arrangement ?: return@update input
            val isReplaced = arrangement.savedOver != null && arrangement.savedOver != current.order.entries
            if (isReplaced || arrangement.order == current.entryIds) input.copy(arrangement = null) else input
        }
    }

    private fun announce(
        rows: List<OrderedBookRow>,
        entryId: String,
        event: (title: String, position: Int, total: Int) -> ReadingOrderEditorEvent,
    ) {
        val row = rows.firstOrNull { it.entryId == entryId } ?: return
        val _ = eventChannel.trySend(event(row.title, row.number, rows.size))
    }

    // ── Books ───────────────────────────────────────────────────────────────────

    /** Take a row, a book or a part of one, out of the order. [ReadingOrderEditorEvent.Removed] follows, once, with its Undo. */
    fun removeEntry(entryId: String) {
        val contents = open() ?: return
        val rows = inputs.value.restingRows(contents)
        val row = rows.firstOrNull { it.entryId == entryId } ?: return
        val entry = contents.order.entries.firstOrNull { it.id.value == entryId } ?: return
        if (!leaving.add(entryId)) return
        val token = RemovedBookToken()
        // On record at once, so that the next removal knows this book's place even before this one is saved.
        undoable[token] =
            RemovedBook(
                title = row.title,
                entry = entry,
                above =
                    contents
                        .entriesAs(rows)
                        .withRemoved()
                        .takeWhile { it.id.value != entryId }
                        .reversed(),
            )
        write {
            when (val result = readingOrderRepository.removeEntry(id, ReadingOrderEntryId(entryId))) {
                is AppResult.Success -> {
                    val _ = eventChannel.trySend(ReadingOrderEditorEvent.Removed(row.title, token))
                }

                is AppResult.Failure -> {
                    val _ = undoable.remove(token)
                    val _ = leaving.remove(entryId)
                    errorBus.emit(result.error)
                }
            }
        }
    }

    /**
     * Put what [token] stands for back where it was. Works once. If it can't be saved,
     * [ReadingOrderEditorEvent.Removed] comes again with the same token, so that Undo is on offer again.
     */
    fun undoRemove(token: RemovedBookToken) {
        if (open() == null) return
        val removed = undoable.remove(token) ?: return
        write {
            when (val result = restore(removed)) {
                is AppResult.Success -> {}

                is AppResult.Failure -> {
                    undoable[token] = removed
                    errorBus.emit(result.error)
                    val _ = eventChannel.trySend(ReadingOrderEditorEvent.Removed(removed.title, token))
                }
            }
        }
    }

    /** These entries with the ones that can still be put back among them, each where its Undo would put it. */
    private fun List<ReadingOrderEntry>.withRemoved(): List<ReadingOrderEntry> =
        undoable.values.fold(this) { entries, removed ->
            if (removed.entry in entries) return@fold entries
            val at = entries.indexOf(removed.neighbourIn(entries)) + 1
            entries.take(at) + removed.entry + entries.drop(at)
        }

    /** Puts [removed] back behind the nearest entry that was above it and is still here, or first when none is. */
    private suspend fun restore(removed: RemovedBook): AppResult<Unit> {
        val after = storedOrder()?.let { removed.neighbourIn(it.entries) }?.id
        return when (removed.entry) {
            is ReadingOrderEntry.WholeBook -> readingOrderRepository.restoreBook(id, removed.entry.bookId, after)
            is ReadingOrderEntry.Part -> readingOrderRepository.restorePart(id, removed.entry.id, after)
        }
    }

    /** The order as stored at this moment. [contents] may not have caught up with the change saved just before. */
    private suspend fun storedOrder(): ReadingOrder? =
        readingOrderRepository
            .observeReadingOrders()
            .first()
            .orders
            .firstOrNull { it.id == id }

    /** Search the books to add by title. */
    fun changeBookQuery(query: String) {
        additions.picker.changeQuery(query)
    }

    /** Choose a book to add, or take the choice back, whole or in parts. */
    fun toggleBook(bookId: String) {
        additions.picker.toggle(bookId)
    }

    /** Add the whole book, and not the parts chosen of it: "Whole book" beside "Choose parts…". */
    fun chooseWholeBook(bookId: String) {
        additions.picker.useWhole(bookId)
    }

    /** Forget the search and the chosen books: the list was closed without adding. */
    fun clearBookPicker() {
        additions.picker.clear()
    }

    /**
     * Add the chosen books, and parts of books, at the end, in the order the list shows them, and start the list
     * afresh. The list may close at once. [ReadingOrderEditorEvent.BooksAdded] follows, or [partsAdded] when there are
     * parts among them; if they can't be added, they are chosen again.
     */
    fun addSelectedBooks() {
        open()?.let(additions::addSelected)
    }

    // ── Parts of books ──────────────────────────────────────────────────────────

    /** The reader did something in the chapter chooser, or opened it. A server that takes no parts opens none. */
    fun onPartChooserEvent(event: PartChooserEvent) {
        val contents = open() ?: return
        val takesParts = (state.value as? ReadingOrderEditorUiState.Ready)?.run { partsSupport.isAvailable } == true
        val chooser = additions.chooser
        when (event) {
            is PartChooserEvent.OpenForRow -> {
                if (takesParts) chooser.openForRow(event.entryId, contents)
            }

            is PartChooserEvent.OpenForBook -> {
                val bookId = BookId(event.bookId)
                if (takesParts) chooser.openForBook(bookId, additions.picker.partsOf(bookId))
            }

            is PartChooserEvent.ToggleStory -> {
                chooser.toggleStory(event.index, partChoice.value)
            }

            is PartChooserEvent.SelectAllStories -> {
                chooser.selectAll(event.isChosen, partChoice.value)
            }

            is PartChooserEvent.TakeBookOut -> {
                chooser.takeBookOut(event.leaves)
            }

            is PartChooserEvent.ChooseChapters -> {
                chooser.show(byStory = false)
            }

            is PartChooserEvent.ChooseStories -> {
                chooser.show(byStory = true)
            }

            is PartChooserEvent.ChangeQuery -> {
                chooser.changeQuery(event.query)
            }

            is PartChooserEvent.PickChapter -> {
                chooser.pick(event.index, partChoice.value)
            }

            is PartChooserEvent.MoveMarker -> {
                chooser.moveMarker(event.end)
            }

            is PartChooserEvent.Rename -> {
                chooser.rename(event.name)
            }

            is PartChooserEvent.Done -> {
                additions.finishChoosing(partChoice.value)
            }

            is PartChooserEvent.Close -> {
                chooser.close()
            }
        }
    }

    /**
     * Take out again what [PartsAdded] brought [token] for. Works once. If it can't be saved, [partsAdded] comes again
     * with the same token.
     */
    fun undoPartsAdded(token: PartsAddedToken) {
        if (open() != null) additions.undo(token)
    }

    // ── Deleting ────────────────────────────────────────────────────────────────

    /** Open the "Delete this order?" dialog. How many people follow it is asked for now, and shows when it comes. */
    fun openDelete() {
        if (open() == null || inputs.value.deletion != null) return
        inputs.update { it.copy(deletion = Deletion()) }
        counting?.cancel()
        counting =
            viewModelScope.launch {
                val count = withTimeoutOrNull(FOLLOWER_COUNT_WAIT) { readingOrderRepository.followerCount(id) }
                inputs.update { it.copy(deletion = it.deletion?.copy(followerCount = count, isCounting = false)) }
            }
    }

    /** Close the dialog without deleting. Does nothing once deleting has begun. */
    fun dismissDelete() {
        if (inputs.value.deletion?.isDeleting == true) return
        counting?.cancel()
        inputs.update { it.copy(deletion = null) }
    }

    /**
     * Delete the order. The state is then [ReadingOrderEditorUiState.Gone]. If it can't be deleted the dialog closes,
     * so that nothing covers the reason.
     */
    fun confirmDelete() {
        val order = open()?.order ?: return
        if (inputs.value.deletion == null) return
        inputs.update { it.copy(deletion = it.deletion?.copy(isDeleting = true)) }
        write {
            when (val result = readingOrderRepository.delete(id)) {
                is AppResult.Success -> {
                    val _ = eventChannel.trySend(ReadingOrderEditorEvent.Deleted(order.name))
                }

                is AppResult.Failure -> {
                    inputs.update { it.copy(deletion = null) }
                    errorBus.emit(result.error)
                }
            }
        }
    }

    /** The order, while it can be changed: not once it is gone, or being deleted. */
    private fun open(): ReadingOrderContents.Open? =
        (contents.value as? ReadingOrderContents.Open)?.takeIf { inputs.value.deletion?.isDeleting != true }

    /**
     * Runs [change] after the changes before it. It has begun by the time this returns, and nothing cancels it: the
     * reader may leave the moment they let go of a row, and what they did is still saved.
     */
    private fun write(change: suspend () -> Unit) {
        val _ =
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) { writes.withLock { change() } }
            }
    }
}

/** How long the delete dialog waits to hear how many people follow the order. */
private val FOLLOWER_COUNT_WAIT = 2.seconds

private fun readyState(
    contents: ReadingOrderContents.Open,
    input: EditorInputs,
    isOnline: Boolean,
    editing: FeatureAvailability,
): ReadingOrderEditorUiState.Ready {
    val rows = input.shownRows(contents)
    return ReadingOrderEditorUiState.Ready(
        name = contents.order.name,
        nameError = input.nameError,
        seriesName = contents.series.name,
        hasSubSeries = contents.series.hasSubSeries,
        rows = rows,
        liftedEntryId = rows.firstOrNull { it.entryId == input.lift?.entryId }?.entryId,
        isOnline = isOnline,
        deletion =
            input.deletion?.let { deletion ->
                val followers =
                    if (deletion.isCounting) {
                        OrderFollowersUi.Counting
                    } else {
                        followers(deletion.followerCount, contents.isFollowed)
                    }
                OrderDeletionUi(followers, isDeleting = deletion.isDeleting)
            },
        editing = editing,
    )
}

/** [count] as the server gave it. It may not have heard yet that the reader follows the order too. */
private fun followers(
    count: Int?,
    includesYou: Boolean,
): OrderFollowersUi =
    when {
        count == null -> OrderFollowersUi.Unknown
        count <= 1 && includesYou -> OrderFollowersUi.OnlyYou
        count <= 0 -> OrderFollowersUi.Nobody
        count == 1 -> OrderFollowersUi.OnePerson
        else -> OrderFollowersUi.People(count, includesYou)
    }

/** What the reader has done that isn't stored, or not yet. */
private data class EditorInputs(
    val nameError: AppError? = null,
    val arrangement: Arrangement? = null,
    val lift: Lift? = null,
    val deletion: Deletion? = null,
) {
    /** The rows as the reader has them: mid-drag, else as last arranged, else as stored. */
    fun shownRows(contents: ReadingOrderContents.Open): List<OrderedBookRow> {
        val resting = restingRows(contents)
        return lift?.heldOver(resting) ?: resting
    }

    /** The rows without the drag in progress. */
    fun restingRows(contents: ReadingOrderContents.Open): List<OrderedBookRow> =
        if (arrangement == null) contents.rows else contents.rows.arrangedBy(arrangement.order)
}

/**
 * The entry ids in the sequence the reader gave them, shown until it is the stored one.
 *
 * @property savedOver once saved, the entries this device still had as stored at that moment. Anything else that
 *   arrives is the save, or newer.
 */
private data class Arrangement(
    val order: List<String>,
    val savedOver: List<ReadingOrderEntry>? = null,
)

/**
 * A book taken out, or a part of one.
 *
 * @property entry as it was. Put back, a whole book gets a new one, and a part has this one again.
 * @property above the entries that were above it, the nearest first, those the editor doesn't list included: a book
 *   held for review stays where it was. So are those taken out before it and not yet put back, so that neighbours
 *   return to their places whichever is put back first.
 */
private data class RemovedBook(
    val title: String,
    val entry: ReadingOrderEntry,
    val above: List<ReadingOrderEntry>,
) {
    /**
     * The one of [entries] it goes back behind: the nearest that was above it, or null when none is left. One that
     * has itself been put back since is known by its book, its entry being new.
     */
    fun neighbourIn(entries: List<ReadingOrderEntry>): ReadingOrderEntry? =
        above.firstNotNullOfOrNull { wanted ->
            entries.firstOrNull { it.id == wanted.id }
                ?: entries.firstOrNull { entry ->
                    wanted is ReadingOrderEntry.WholeBook && entry is ReadingOrderEntry.WholeBook &&
                        entry.bookId == wanted.bookId
                }
        }
}

/** Every entry of the order in the sequence [rows] shows, those not among them beside what they follow. */
private fun ReadingOrderContents.Open.entriesAs(rows: List<OrderedBookRow>): List<ReadingOrderEntry> {
    val byId = order.entries.associateBy { it.id.value }
    return ReadingOrderArrangement.arrange(byId.keys.toList(), rows.map { it.entryId }).map(byId::getValue)
}

/**
 * A row picked up.
 *
 * @property start the entry ids with it where it was picked up.
 * @property order the same ids, in the sequence it has made of them so far.
 */
private data class Lift(
    val entryId: String,
    val start: List<String>,
    val order: List<String> = start,
) {
    /** This drag with the rows now [moved]. [start] learns of the rows that came meanwhile: passing one is a move. */
    fun movedTo(
        moved: List<OrderedBookRow>,
        resting: List<OrderedBookRow>,
    ): Lift =
        copy(
            start = copy(order = start).heldOver(resting).map { it.entryId },
            order = moved.map { it.entryId },
        )

    /** Whether it is anywhere but where it was picked up among [rows]. */
    private fun hasMovedAmong(rows: List<OrderedBookRow>): Boolean {
        val here = rows.mapTo(HashSet()) { it.entryId }
        return start.filter { it in here } != order.filter { it in here }
    }

    /** [rows] during the drag: in its own sequence, whatever another device does to them. */
    fun heldOver(rows: List<OrderedBookRow>): List<OrderedBookRow> = rows.withHeld(rows.others().arrangedBy(order))

    /** [rows] once it is put down: as they are by now, but with the one row under the row it was held under. */
    fun putDownOn(rows: List<OrderedBookRow>): List<OrderedBookRow> =
        if (hasMovedAmong(rows)) rows.withHeld(rows.others()) else rows

    private fun List<OrderedBookRow>.others() = filterNot { it.entryId == entryId }

    /** [others] with the held row, if it is still among these, under the nearest row above it that is still here. */
    private fun List<OrderedBookRow>.withHeld(others: List<OrderedBookRow>): List<OrderedBookRow> {
        val held = firstOrNull { it.entryId == entryId } ?: return others
        val above = order.takeWhile { it != entryId }.reversed()
        val neighbour = above.firstNotNullOfOrNull { id -> others.firstOrNull { it.entryId == id } }
        val at = others.indexOf(neighbour) + 1
        return (others.take(at) + held + others.drop(at)).numbered()
    }
}

private data class Deletion(
    val followerCount: Int? = null,
    val isCounting: Boolean = true,
    val isDeleting: Boolean = false,
)

private val ReadingOrderContents.Open.entryIds: List<String> get() = rows.map { it.entryId }

/** These rows with [entryId] moved to the [target] of its index, or null when it isn't here or wouldn't move. */
private fun List<OrderedBookRow>.moved(
    entryId: String,
    target: (index: Int) -> Int,
): List<OrderedBookRow>? {
    val from = indexOfFirst { it.entryId == entryId }
    if (from < 0) return null
    val to = target(from).coerceIn(indices)
    if (to == from) return null
    return arrangedBy(reorderedBy(map { it.entryId }, from, to))
}
