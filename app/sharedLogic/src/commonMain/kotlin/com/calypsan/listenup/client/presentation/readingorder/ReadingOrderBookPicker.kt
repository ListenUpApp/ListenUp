package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesBookSection
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesSectionKind
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update

/** The editor's list of books to add: the search, and what the reader has chosen. It writes nothing. */
internal class ReadingOrderBookPicker(
    contents: Flow<ReadingOrderContents>,
) {
    private val inputs = MutableStateFlow(PickerInputs())

    /** What the list shows. */
    val state: Flow<AddBooksUiState> =
        combine(contents, inputs) { current, input ->
            if (current is ReadingOrderContents.Open) render(current, input) else AddBooksUiState.Loading
        }

    fun changeQuery(query: String) = inputs.update { it.copy(query = query) }

    /** Choose [bookId], or take it back. */
    fun toggle(bookId: String) =
        inputs.update { it.copy(chosen = if (bookId in it.chosen) it.chosen - bookId else it.chosen + bookId) }

    /** Forget the search and the choice. */
    fun clear() {
        inputs.value = PickerInputs()
    }

    /**
     * Takes the chosen books that can go in the order in [contents], in the order the list shows them, and starts the
     * list afresh. Null, changing nothing, when there are none.
     */
    fun take(contents: ReadingOrderContents.Open): TakenBooks? {
        val input = inputs.value
        val books = contents.choosable(input.chosen)
        if (books.isEmpty()) return null
        clear()
        return TakenBooks(books, input.query)
    }

    /** Chooses [taken] again: they couldn't be added. */
    fun putBack(taken: TakenBooks) =
        inputs.update { input ->
            PickerInputs(
                query = input.query.ifEmpty { taken.query },
                chosen = input.chosen + taken.books.map { it.value },
            )
        }

    private fun render(
        contents: ReadingOrderContents.Open,
        input: PickerInputs,
    ): AddBooksUiState.Ready {
        val words = input.query.trim()
        val numbers = contents.wholeBooks.reversed().associate { it.book.id to it.number }
        return AddBooksUiState.Ready(
            seriesName = contents.series.name,
            query = input.query,
            groups =
                contents.series.sections.mapNotNull { section ->
                    val books =
                        section.books
                            .filter { it.title.contains(words, ignoreCase = true) }
                            .map { book ->
                                val number = numbers[book.id]
                                AddableBookUi(
                                    book = book,
                                    sequence = contents.series.places[book.id]?.sequence,
                                    numberInOrder = number,
                                    isSelected = number == null && book.id.value in input.chosen,
                                )
                            }
                    if (books.isEmpty()) null else section.toGroup(books, contents.series.hasSubSeries)
                },
            selectedCount = contents.choosable(input.chosen).size,
        )
    }

    /** The rows that are whole books. A book that is there only in part can still be added whole. */
    private val ReadingOrderContents.Open.wholeBooks: List<OrderedBookRow> get() = rows.filter { it.part == null }

    private fun ReadingOrderContents.Open.choosable(chosen: Set<String>): List<BookId> {
        val inOrder = wholeBooks.mapTo(HashSet()) { it.book.id }
        return series.sections
            .flatMap { it.books }
            .map { it.id }
            .filter { it.value in chosen && it !in inOrder }
    }

    private fun SeriesBookSection.toGroup(
        books: List<AddableBookUi>,
        hasSubSeries: Boolean,
    ) = AddBooksGroupUi(
        key = key,
        path = if (hasSubSeries) path.ifEmpty { [title] } else [],
        isAlsoIn = hasSubSeries && kind == SeriesSectionKind.OWN_BOOKS,
        books = books,
    )
}

/** The books chosen when the reader asked to add them, and the search they had typed. */
internal data class TakenBooks(
    val books: List<BookId>,
    val query: String,
)

private data class PickerInputs(
    val query: String = "",
    val chosen: Set<String> = emptySet(),
)
