package com.calypsan.listenup.client.features.readingorder

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.features.seriesdetail.Cosmere
import com.calypsan.listenup.client.features.seriesdetail.CosmereOrders
import com.calypsan.listenup.client.presentation.readingorder.AddBooksGroupUi
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow

/** The Ultimate Read Order of the design canvas, as its editor holds it. */
internal object EditorFixtures {
    private fun era1(sequence: Int) = BookPlaceUi("Mistborn Era 1", isAlsoIn = false, sequence = sequence.toString())

    private val books: List<Pair<BookListItem, BookPlaceUi>> =
        [
            Cosmere.elantris to BookPlaceUi("Elantris", isAlsoIn = false, sequence = null),
            Cosmere.finalEmpire to era1(1),
            Cosmere.book("woa", "The Well of Ascension", "era1", 2.0) to era1(2),
            Cosmere.heroOfAges to era1(3),
            Cosmere.warbreaker to BookPlaceUi("Cosmere", isAlsoIn = true, sequence = null),
            Cosmere.book("wok", "The Way of Kings", "stormlight", 1.0) to
                BookPlaceUi("The Stormlight Archive", isAlsoIn = false, sequence = "1"),
        ]

    val rows: List<OrderedBookRow> =
        books.mapIndexed { index, [book, place] ->
            CosmereOrders.row(number = index + 1, book = book, place = place, entryId = book.id.value)
        }

    /** [count] books, enough to scroll. */
    fun manyRows(count: Int): List<OrderedBookRow> =
        (1..count).map { number ->
            CosmereOrders.row(number, Cosmere.book("b$number", "Title $number", "era1", null), era1(number), "b$number")
        }

    fun ready(rows: List<OrderedBookRow> = EditorFixtures.rows) =
        ReadingOrderEditorUiState.Ready(
            name = CosmereOrders.ULTIMATE,
            nameError = null,
            seriesName = "Cosmere",
            hasSubSeries = true,
            rows = rows,
            liftedEntryId = null,
            isOnline = true,
            deletion = null,
        )

    private fun addable(
        id: String,
        title: String,
        sequence: String? = null,
        numberInOrder: Int? = null,
        isSelected: Boolean = false,
    ) = AddableBookUi(Cosmere.book(id, title, "cosmere", null), sequence, numberInOrder, isSelected)

    val addBooks =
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
                                addable("fe", "The Final Empire", sequence = "1", numberInOrder = 2),
                                addable("sh", "Secret History", sequence = "3.5", isSelected = true),
                            ],
                    ),
                    AddBooksGroupUi(
                        key = "era2",
                        path = ["Mistborn", "Mistborn Era 2"],
                        isAlsoIn = false,
                        books = [addable("tlm", "The Lost Metal", sequence = "4")],
                    ),
                    AddBooksGroupUi(
                        key = "own",
                        path = ["Cosmere"],
                        isAlsoIn = true,
                        books = [addable("es", "The Emperor's Soul")],
                    ),
                ],
            selectedCount = 1,
        )
}

/** Every action the editor asked for, in order, as "name" or "name:argument". */
internal class ActionLog {
    val calls = mutableListOf<String>()

    val actions =
        ReadingOrderEditorActions(
            onCommitName = { calls += "commit:$it" },
            onFinish = { calls += "finish:$it" },
            onCommitNameOnLeaving = { calls += "leave:$it" },
            onClearNameError = { calls += "clearNameError" },
            onMoveUp = { calls += "up:$it" },
            onMoveDown = { calls += "down:$it" },
            onMoveToTop = { calls += "top:$it" },
            onMoveToBottom = { calls += "bottom:$it" },
            onLift = { calls += "lift:$it" },
            onMoveLifted = { calls += "to:$it" },
            onDrop = { calls += "drop" },
            onCancelLift = { calls += "cancelLift" },
            onRemove = { calls += "remove:$it" },
            onUndoRemove = { calls += "undoRemove" },
            onChangeBookQuery = { calls += "query:$it" },
            onToggleBook = { calls += "toggle:$it" },
            onAddSelectedBooks = { calls += "add" },
            onClearBookPicker = { calls += "clearPicker" },
            onChooseWholeBook = { calls += "whole:$it" },
            onPartChooser = { calls += "chooser:$it" },
            onUndoPartsAdded = { calls += "undoParts" },
            onOpenDelete = { calls += "openDelete" },
            onDismissDelete = { calls += "dismissDelete" },
            onConfirmDelete = { calls += "confirmDelete" },
        )
}
