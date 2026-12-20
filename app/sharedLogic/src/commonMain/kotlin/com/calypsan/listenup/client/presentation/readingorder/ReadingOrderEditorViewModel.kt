package com.calypsan.listenup.client.presentation.readingorder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.isAboutTheName
import com.calypsan.listenup.client.domain.readingorder.observeReadingOrderAccess
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.shelf.reorderedBy
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    seriesRepository: SeriesRepository,
    userRepository: UserRepository,
    permissionsRepository: PermissionsRepository,
    networkMonitor: NetworkMonitor,
    private val errorBus: ErrorBus,
) : ViewModel() {
    private val id = ReadingOrderId(orderId)

    private val inputs = MutableStateFlow(EditorInputs())

    /** The order as stored. Read by value too, so that an action sees the change the one before it made. */
    private val contents: StateFlow<ReadingOrderContents> =
        observeReadingOrderContents(
            orderId = id,
            readingOrders = readingOrderRepository,
            seriesRepository = seriesRepository,
            access = observeReadingOrderAccess(userRepository, permissionsRepository),
        ).onEach { if (it is ReadingOrderContents.Open) settle(it.entryIds) }
            .stateIn(viewModelScope, WhileSubscribedForUi, ReadingOrderContents.Loading)

    private val bookPicker = ReadingOrderBookPicker(contents)

    /** The order being edited. */
    val state: StateFlow<ReadingOrderEditorUiState> =
        combine(contents, inputs, networkMonitor.onlineFlow) { current, input, online ->
            when (current) {
                is ReadingOrderContents.Loading -> ReadingOrderEditorUiState.Loading
                is ReadingOrderContents.Gone -> ReadingOrderEditorUiState.Gone
                is ReadingOrderContents.Open -> readyState(current, input, online)
            }
        }.stateIn(viewModelScope, WhileSubscribedForUi, ReadingOrderEditorUiState.Loading)

    /** The books that could go in the order. Worked out only while something collects it. */
    val addBooks: StateFlow<AddBooksUiState> =
        bookPicker.state.stateIn(viewModelScope, WhileSubscribedForUi, AddBooksUiState.Loading)

    private val eventChannel = Channel<ReadingOrderEditorEvent>(Channel.BUFFERED)

    /** One-shot events: what to announce, and what to offer Undo for. */
    val events: Flow<ReadingOrderEditorEvent> = eventChannel.receiveAsFlow()

    /** One write at a time, in the order the reader made them. */
    private val writes = Mutex()

    /** The removals that can still be undone. */
    private val undoable = mutableMapOf<RemovedBookToken, RemovedBook>()

    // ── Name ────────────────────────────────────────────────────────────────────

    /**
     * Save [name]: when its field loses focus, on Done or Enter, and before the screen closes. A name that is
     * refused shows as [ReadingOrderEditorUiState.Ready.nameError], and the saved one stays.
     */
    fun commitName(name: String) {
        if (open() == null) return
        write {
            when (val result = readingOrderRepository.rename(id, name)) {
                is AppResult.Success -> clearNameError()
                is AppResult.Failure -> refuseName(result.error)
            }
        }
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
        val rows = open()?.let { inputs.value.shownRows(it) } ?: return
        val moved = rows.moved(entryId, target) ?: return
        announce(moved, entryId, ReadingOrderEditorEvent::Moved)
        save(moved)
    }

    /**
     * Pick a row up, to drag it or to move it by keyboard. Until [dropLifted] or [cancelLift], [moveLifted] moves it
     * without saving and no other device's change moves the rows.
     */
    fun liftEntry(entryId: String) {
        val rows = open()?.let { inputs.value.shownRows(it) } ?: return
        if (rows.none { it.entryId == entryId }) return
        inputs.update { it.copy(lift = Lift(entryId, rows.map { row -> row.entryId })) }
        announce(rows, entryId, ReadingOrderEditorEvent::Lifted)
    }

    /** Move the lifted row to [toIndex], counted as in [moveEntry]. */
    fun moveLifted(toIndex: Int) {
        val lift = inputs.value.lift ?: return
        val rows = open()?.let { inputs.value.shownRows(it) } ?: return
        val moved = rows.moved(lift.entryId) { toIndex } ?: return
        inputs.update { it.copy(lift = lift.copy(order = moved.map { row -> row.entryId })) }
        announce(moved, lift.entryId, ReadingOrderEditorEvent::Moved)
    }

    /** Put the lifted row down where it is, and save once. */
    fun dropLifted() {
        val contents = open() ?: return
        val input = inputs.value
        val lift = input.lift ?: return
        val dropped = input.shownRows(contents)
        val unlifted = input.copy(lift = null).shownRows(contents)
        inputs.update { it.copy(lift = null) }
        announce(dropped, lift.entryId, ReadingOrderEditorEvent::Dropped)
        if (dropped != unlifted) save(dropped)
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
                    val before = (contents.value as? ReadingOrderContents.Open)?.entryIds
                    inputs.update { input ->
                        if (input.arrangement === arrangement) {
                            input.copy(arrangement = arrangement.copy(savedOver = before))
                        } else {
                            input
                        }
                    }
                }

                is AppResult.Failure -> {
                    inputs.update { if (it.arrangement === arrangement) it.copy(arrangement = null) else it }
                    errorBus.emit(result.error)
                }
            }
        }
    }

    /**
     * The stored order is now [storedIds]: stop showing the reader's own arrangement once it is stored, or once it
     * was and something newer has replaced it.
     */
    private fun settle(storedIds: List<String>) =
        inputs.update { input ->
            val arrangement = input.arrangement ?: return@update input
            val isReplaced = arrangement.savedOver != null && arrangement.savedOver != storedIds
            if (isReplaced || arrangement.order == storedIds) input.copy(arrangement = null) else input
        }

    private fun announce(
        rows: List<OrderedBookRow>,
        entryId: String,
        event: (title: String, position: Int, total: Int) -> ReadingOrderEditorEvent,
    ) {
        val row = rows.firstOrNull { it.entryId == entryId } ?: return
        val _ = eventChannel.trySend(event(row.book.title, row.number, rows.size))
    }

    // ── Books ───────────────────────────────────────────────────────────────────

    /** Take a row out of the order. [ReadingOrderEditorEvent.Removed] follows, with its Undo. */
    fun removeEntry(entryId: String) {
        val contents = open() ?: return
        val rows = inputs.value.shownRows(contents)
        val row = rows.firstOrNull { it.entryId == entryId } ?: return
        val token = RemovedBookToken()
        // On record at once, so that the next removal knows this book's place even before this one is saved.
        undoable[token] =
            RemovedBook(
                entry = row.asEntry(),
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
                    val _ = eventChannel.trySend(ReadingOrderEditorEvent.Removed(row.book.title, token))
                }

                is AppResult.Failure -> {
                    val _ = undoable.remove(token)
                    errorBus.emit(result.error)
                }
            }
        }
    }

    /** Put the book [token] stands for back where it was. Works once; if it can't be saved, it works again. */
    fun undoRemove(token: RemovedBookToken) {
        if (open() == null) return
        val removed = undoable.remove(token) ?: return
        write {
            when (val result = restore(removed)) {
                is AppResult.Success -> {}

                is AppResult.Failure -> {
                    undoable[token] = removed
                    errorBus.emit(result.error)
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
        // Read now, not from [contents], which may not have caught up with the change saved just before this one.
        val stored =
            readingOrderRepository
                .observeReadingOrders()
                .first()
                .orders
                .firstOrNull { it.id == id }
        val after = stored?.let { removed.neighbourIn(it.entries) }?.id
        return readingOrderRepository.restoreBook(id, removed.entry.bookId, after)
    }

    /** Search the books to add by title. */
    fun changeBookQuery(query: String) {
        bookPicker.changeQuery(query)
    }

    /** Choose a book to add, or take the choice back. */
    fun toggleBook(bookId: String) {
        bookPicker.toggle(bookId)
    }

    /** Forget the search and the chosen books: the list was closed without adding. */
    fun clearBookPicker() {
        bookPicker.clear()
    }

    /**
     * Add the chosen books at the end, in the order the list shows them. [ReadingOrderEditorEvent.BooksAdded]
     * follows, and the list starts afresh; if they can't be added, they stay chosen.
     */
    fun addSelectedBooks() {
        if (open() == null) return
        write {
            val chosen = open()?.let(bookPicker::chosenFrom).orEmpty()
            if (chosen.isEmpty()) return@write
            when (val result = readingOrderRepository.addBooks(id, chosen)) {
                is AppResult.Success -> {
                    bookPicker.clear()
                    val _ = eventChannel.trySend(ReadingOrderEditorEvent.BooksAdded(result.data))
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                }
            }
        }
    }

    // ── Deleting ────────────────────────────────────────────────────────────────

    /** Open the "Delete this order?" dialog. How many people follow it is asked for now, and shows when it comes. */
    fun openDelete() {
        if (open() == null || inputs.value.deletion != null) return
        inputs.update { it.copy(deletion = Deletion()) }
        val _ =
            viewModelScope.launch {
                val count = readingOrderRepository.followerCount(id)
                inputs.update { it.copy(deletion = it.deletion?.copy(followerCount = count)) }
            }
    }

    /** Close the dialog without deleting. Does nothing once deleting has begun. */
    fun dismissDelete() {
        inputs.update { if (it.deletion?.isDeleting == true) it else it.copy(deletion = null) }
    }

    /** Delete the order. The state is then [ReadingOrderEditorUiState.Gone]. */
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
                    inputs.update { it.copy(deletion = it.deletion?.copy(isDeleting = false)) }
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

private fun readyState(
    contents: ReadingOrderContents.Open,
    input: EditorInputs,
    isOnline: Boolean,
): ReadingOrderEditorUiState.Ready {
    val rows = input.shownRows(contents)
    return ReadingOrderEditorUiState.Ready(
        name = contents.order.name,
        nameError = input.nameError,
        seriesName = contents.series.name,
        rows = rows,
        liftedEntryId = rows.firstOrNull { it.entryId == input.lift?.entryId }?.entryId,
        isOnline = isOnline,
        deletion =
            input.deletion?.let {
                OrderDeletionUi(followers(it.followerCount, contents.isFollowed), isDeleting = it.isDeleting)
            },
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
    fun shownRows(contents: ReadingOrderContents.Open): List<OrderedBookRow> =
        when (val wanted = lift?.order ?: arrangement?.order) {
            null -> contents.rows
            else -> contents.rows.arrangedBy(wanted)
        }
}

/**
 * The entry ids in the sequence the reader gave them, shown until it is the stored one.
 *
 * @property savedOver once saved, the sequence this device still showed as stored at that moment. Anything else that
 *   arrives is the save, or newer.
 */
private data class Arrangement(
    val order: List<String>,
    val savedOver: List<String>? = null,
)

/**
 * A book taken out.
 *
 * @property entry as it was. Put back, the book gets a new one.
 * @property above the entries that were above it, the nearest first, those the editor doesn't list included: a book
 *   held for review stays where it was. So are those taken out before it and not yet put back, so that neighbours
 *   return to their places whichever is put back first.
 */
private data class RemovedBook(
    val entry: ReadingOrderEntry,
    val above: List<ReadingOrderEntry>,
) {
    /**
     * The one of [entries] it goes back behind: the nearest that was above it, or null when none is left. One that
     * has itself been put back since is known by its book, its entry being new.
     */
    fun neighbourIn(entries: List<ReadingOrderEntry>): ReadingOrderEntry? =
        above.firstNotNullOfOrNull { wanted ->
            entries.firstOrNull { it.id == wanted.id } ?: entries.firstOrNull { it.bookId == wanted.bookId }
        }
}

/** Every entry of the order in the sequence [rows] shows, those not among them beside what they follow. */
private fun ReadingOrderContents.Open.entriesAs(rows: List<OrderedBookRow>): List<ReadingOrderEntry> {
    val byId = order.entries.associateBy { it.id.value }
    return ReadingOrderArrangement.arrange(byId.keys.toList(), rows.map { it.entryId }).map(byId::getValue)
}

private fun OrderedBookRow.asEntry() = ReadingOrderEntry(ReadingOrderEntryId(entryId), book.id)

/** A row picked up, and the sequence it has made so far. */
private data class Lift(
    val entryId: String,
    val order: List<String>,
)

private data class Deletion(
    val followerCount: Int? = null,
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
