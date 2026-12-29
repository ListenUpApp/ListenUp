package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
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

    /** Choose [bookId], or take it back, its parts too. */
    fun toggle(bookId: String) =
        inputs.update {
            if (bookId in it.chosen || BookId(bookId) in it.parts) {
                it.copy(chosen = it.chosen - bookId, parts = it.parts - BookId(bookId))
            } else {
                it.copy(chosen = it.chosen + bookId)
            }
        }

    /** Choose the whole of [bookId], instead of parts of it. */
    fun useWhole(bookId: String) =
        inputs.update { it.copy(chosen = it.chosen + bookId, parts = it.parts - BookId(bookId)) }

    /** Choose [parts] of [bookId], instead of the whole book or the parts chosen before. */
    fun useParts(
        bookId: BookId,
        parts: List<ReadingOrderPart>,
    ) = inputs.update { it.copy(chosen = it.chosen - bookId.value, parts = it.parts + (bookId to parts)) }

    /** The parts chosen of [bookId]. */
    fun partsOf(bookId: BookId): List<ReadingOrderPart> = inputs.value.parts[bookId].orEmpty()

    /** Forget the search and the choice. */
    fun clear() {
        inputs.value = PickerInputs()
    }

    /**
     * Takes the chosen books, and parts of books, that can go in the order in [contents], in the order the list shows
     * them, and starts the list afresh. Null, changing nothing, when there are none.
     */
    fun take(contents: ReadingOrderContents.Open): TakenBooks? {
        val input = inputs.value
        val items = contents.choosable(input)
        if (items.isEmpty()) return null
        clear()
        return TakenBooks(items, input.query)
    }

    /** Chooses [taken] again: they couldn't be added. */
    fun putBack(taken: TakenBooks) =
        inputs.update { input ->
            PickerInputs(
                query = input.query.ifEmpty { taken.query },
                chosen = input.chosen + taken.items.filterIsInstance<TakenItem.WholeBook>().map { it.bookId.value },
                parts =
                    input.parts + taken.items.filterIsInstance<TakenItem.Parts>().associate { it.bookId to it.parts },
            )
        }

    private fun render(
        contents: ReadingOrderContents.Open,
        input: PickerInputs,
    ): AddBooksUiState.Ready {
        val words = input.query.trim()
        val taken = contents.choosable(input)
        val partCount = taken.filterIsInstance<TakenItem.Parts>().sumOf { it.parts.size }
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
                                val parts = input.parts[book.id].orEmpty()
                                AddableBookUi(
                                    book = book,
                                    sequence = contents.series.places[book.id]?.sequence,
                                    numberInOrder = number,
                                    isSelected = parts.isNotEmpty() || (number == null && book.id.value in input.chosen),
                                    partNames = parts.map { it.name },
                                    hasParts = book.id in contents.dividableBooks,
                                )
                            }
                    if (books.isEmpty()) null else section.toGroup(books, contents.series.hasSubSeries)
                },
            selectedCount = taken.count { it is TakenItem.WholeBook } + partCount,
            selectedParts = partCount,
        )
    }

    /** The rows that are whole books. A book that is there only in part can still be added whole. */
    private val ReadingOrderContents.Open.wholeBooks: List<OrderedBookRow> get() = rows.filter { it.part == null }

    private fun ReadingOrderContents.Open.choosable(input: PickerInputs): List<TakenItem> {
        val inOrder = wholeBooks.mapTo(HashSet()) { it.book.id }
        return series.sections
            .flatMap { it.books }
            .map { it.id }
            .distinct()
            .mapNotNull { bookId ->
                val parts = input.parts[bookId]
                when {
                    parts != null -> TakenItem.Parts(bookId, parts)
                    bookId.value in input.chosen && bookId !in inOrder -> TakenItem.WholeBook(bookId)
                    else -> null
                }
            }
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

/** What was chosen when the reader asked to add it, and the search they had typed. */
internal data class TakenBooks(
    val items: List<TakenItem>,
    val query: String,
) {
    val hasParts: Boolean get() = items.any { it is TakenItem.Parts }
}

private data class PickerInputs(
    val query: String = "",
    val chosen: Set<String> = emptySet(),
    val parts: Map<BookId, List<ReadingOrderPart>> = emptyMap(),
)
