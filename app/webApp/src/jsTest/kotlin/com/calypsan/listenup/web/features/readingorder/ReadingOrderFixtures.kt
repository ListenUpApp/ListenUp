package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.presentation.readingorder.AddBooksGroupUi
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.OrderDeletionUi
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartsAdded
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.readingorder.RemovedBookToken
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.web.features.seriesdetail.CosmereOrders
import com.calypsan.listenup.web.features.seriesdetail.elantrisBook
import com.calypsan.listenup.web.features.seriesdetail.era1Books
import com.calypsan.listenup.web.features.seriesdetail.seriesBook
import com.calypsan.listenup.web.features.seriesdetail.warbreakerBook
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

internal fun orderRow(
    entryId: String,
    number: Int,
    book: BookListItem,
    place: BookPlaceUi,
) = OrderedBookRow(entryId, number, book, place)

/** The Ultimate Read Order as its board draws it: Elantris, Mistborn Era 1's three, then Warbreaker. */
internal fun ultimateRows(): List<OrderedBookRow> =
    [
        orderRow("e-el", 1, elantrisBook, BookPlaceUi("Elantris", isAlsoIn = false, sequence = null)),
        orderRow("e-fe", 2, era1Books[0], CosmereOrders.eraOneBook("1")),
        orderRow("e-wa", 3, era1Books[1], CosmereOrders.eraOneBook("2")),
        orderRow("e-ha", 4, era1Books[2], CosmereOrders.eraOneBook("3")),
        orderRow("e-wb", 5, warbreakerBook, BookPlaceUi("Cosmere", isAlsoIn = true, sequence = null)),
    ]

internal fun ultimateEditor(
    name: String = CosmereOrders.ULTIMATE,
    rows: List<OrderedBookRow> = ultimateRows(),
    isOnline: Boolean = true,
    deletion: OrderDeletionUi? = null,
    hasSubSeries: Boolean = true,
) = ReadingOrderEditorUiState.Ready(
    name = name,
    nameError = null,
    seriesName = "Cosmere",
    hasSubSeries = hasSubSeries,
    rows = rows,
    liftedEntryId = null,
    isOnline = isOnline,
    deletion = deletion,
)

private fun addable(
    id: String,
    title: String,
    sequence: String?,
    numberInOrder: Int? = null,
    isSelected: Boolean = false,
) = AddableBookUi(seriesBook(id, title, null), sequence, numberInOrder, isSelected)

/** The books "Add books" offers for Cosmere on its board. */
internal fun cosmereBooks(isSecretHistoryChosen: Boolean = false): AddBooksUiState.Ready =
    AddBooksUiState.Ready(
        seriesName = "Cosmere",
        query = "",
        groups =
            [
                AddBooksGroupUi(
                    key = "era1",
                    path = ["Mistborn", "Mistborn Era 1"],
                    isAlsoIn = false,
                    books =
                        [
                            addable("fe", "The Final Empire", "1", numberInOrder = 2),
                            addable("sh", "Secret History", "3.5", isSelected = isSecretHistoryChosen),
                        ],
                ),
                AddBooksGroupUi(
                    key = "era2",
                    path = ["Mistborn", "Mistborn Era 2"],
                    isAlsoIn = false,
                    books = [addable("lm", "The Lost Metal", "4")],
                ),
                AddBooksGroupUi(
                    key = "stormlight",
                    path = ["The Stormlight Archive"],
                    isAlsoIn = false,
                    books = [addable("ed", "Edgedancer", "2.5"), addable("rw", "Rhythm of War", "4")],
                ),
                AddBooksGroupUi(
                    key = "cosmere",
                    path = ["Cosmere"],
                    isAlsoIn = true,
                    books = [addable("es", "The Emperor's Soul", null)],
                ),
            ],
        selectedCount = if (isSecretHistoryChosen) 1 else 0,
    )

/**
 * An editor whose rows really move, lift, go and come back, as the shared ViewModel's do, and which remembers what it
 * was asked in [calls].
 */
internal class FakeOrderEditor(
    initial: ReadingOrderEditorUiState = ultimateEditor(),
    books: AddBooksUiState = cosmereBooks(),
) {
    val state = MutableStateFlow(initial)
    val addBooks = MutableStateFlow(books)
    val partChooser = MutableStateFlow<PartChooserUiState>(PartChooserUiState.Closed)
    val events = Channel<ReadingOrderEditorEvent>(Channel.BUFFERED)
    val partsAdded = Channel<PartsAdded>(Channel.BUFFERED)
    val calls = mutableListOf<String>()
    val opened = mutableListOf<String>()
    var closed = 0
        private set
    private var beforeLift: List<OrderedBookRow> = []

    /** What the chooser does when it is used; [storyEditor] gives it one that works. */
    var onChooserEvent: (PartChooserEvent) -> Unit = {}

    /** Why every name is refused, if it is: under the field, or in [reported] when it is saved on the way out. */
    var refusal: AppError? = null

    /** What went to the app's own error message. */
    val reported = mutableListOf<AppError>()

    /** What the delete dialog first knows of the order's followers. */
    var followersOnOpen: OrderFollowersUi = OrderFollowersUi.Unknown
    private val removed = mutableMapOf<RemovedBookToken, Pair<Int, OrderedBookRow>>()

    val ready: ReadingOrderEditorUiState.Ready get() = state.value as ReadingOrderEditorUiState.Ready

    fun titles(): List<String> = ready.rows.map { it.title }

    fun update(change: ReadingOrderEditorUiState.Ready.() -> ReadingOrderEditorUiState.Ready) {
        state.value = ready.change()
    }

    val actions =
        ReadingOrderEditorActions(
            onCommitName = { name ->
                calls += "name:$name"
                refusal?.let { update { copy(nameError = it) } }
            },
            onCommitNameOnLeaving = { name ->
                calls += "leave:$name"
                refusal?.let { reported += it }
            },
            onFinish = { name ->
                calls += "finish:$name"
                refusal?.let { update { copy(nameError = it) } }
            },
            onClearNameError = {
                calls += "clearNameError"
                update { copy(nameError = null) }
            },
            onMoveTo = { id, index -> move("moveTo", id) { index } },
            onMoveUp = { id -> move("up", id) { it - 1 } },
            onMoveDown = { id -> move("down", id) { it + 1 } },
            onMoveToTop = { id -> move("top", id) { 0 } },
            onMoveToBottom = { id -> move("bottom", id) { ready.rows.lastIndex } },
            onLift = { id ->
                calls += "lift:$id"
                beforeLift = ready.rows
                update { copy(liftedEntryId = id) }
                say(id, ReadingOrderEditorEvent::Lifted)
            },
            onMoveLifted = { index ->
                ready.liftedEntryId?.let { id ->
                    if (arrange(id, index)) {
                        calls += "moveLifted:$index"
                        say(id, ReadingOrderEditorEvent::Moved)
                    }
                }
            },
            onDrop = {
                ready.liftedEntryId?.let { id ->
                    calls += "drop"
                    update { copy(liftedEntryId = null) }
                    say(id, ReadingOrderEditorEvent::Dropped)
                }
            },
            onCancelLift = {
                ready.liftedEntryId?.let { id ->
                    calls += "cancel"
                    update { copy(liftedEntryId = null, rows = beforeLift) }
                    say(id, ReadingOrderEditorEvent::LiftCancelled)
                }
            },
            onRemove = { id ->
                calls += "remove:$id"
                val index = ready.rows.indexOfFirst { it.entryId == id }
                val row = ready.rows[index]
                val token = RemovedBookToken()
                removed[token] = index to row
                lastRemoval = token
                show(ready.rows - row)
                val _ = events.trySend(ReadingOrderEditorEvent.Removed(row.title, token))
            },
            onUndoRemove = { token ->
                val [index, row] = removed.getValue(token)
                calls += "undo:${row.entryId}"
                show(ready.rows.toMutableList().apply { add(index.coerceAtMost(size), row) })
            },
            onBookQuery = { calls += "query:$it" },
            onToggleBook = { calls += "toggle:$it" },
            onChooseWholeBook = { calls += "wholeBook:$it" },
            onPartChooser = {
                calls += "chooser:$it"
                onChooserEvent(it)
            },
            onUndoPartsAdded = { calls += "undoParts" },
            onClearBooks = { calls += "clearBooks" },
            onAddBooks = { calls += "addBooks" },
            onOpenDelete = {
                calls += "openDelete"
                update { copy(deletion = OrderDeletionUi(followersOnOpen, isDeleting = false)) }
            },
            onDismissDelete = {
                calls += "dismissDelete"
                update { copy(deletion = null) }
            },
            onConfirmDelete = {
                calls += "confirmDelete"
                update { copy(deletion = deletion?.copy(isDeleting = true)) }
            },
        )

    /** The token of the last removal, for an Undo that could not be saved and comes back. */
    var lastRemoval: RemovedBookToken? = null
        private set

    val open: OpenReadingOrderEditor = { id ->
        opened += id
        ReadingOrderEditorSession(
            state = state,
            addBooks = addBooks,
            partChooser = partChooser,
            events = events.receiveAsFlow(),
            partsAdded = partsAdded.receiveAsFlow(),
            actions = actions,
            close = { closed++ },
        )
    }

    private fun move(
        call: String,
        id: String,
        target: (Int) -> Int,
    ) {
        calls += "$call:$id"
        if (arrange(id, target(ready.rows.indexOfFirst { it.entryId == id }))) say(id, ReadingOrderEditorEvent::Moved)
    }

    private fun arrange(
        id: String,
        index: Int,
    ): Boolean {
        val row = ready.rows.first { it.entryId == id }
        val to = index.coerceIn(ready.rows.indices)
        if (to == ready.rows.indexOf(row)) return false
        show((ready.rows - row).toMutableList().apply { add(to, row) })
        return true
    }

    private fun show(rows: List<OrderedBookRow>) =
        update { copy(rows = rows.mapIndexed { index, row -> row.copy(number = index + 1) }) }

    private fun say(
        id: String,
        event: (String, Int, Int) -> ReadingOrderEditorEvent,
    ) {
        val row = ready.rows.first { it.entryId == id }
        val _ = events.trySend(event(row.title, row.number, ready.rows.size))
    }
}
