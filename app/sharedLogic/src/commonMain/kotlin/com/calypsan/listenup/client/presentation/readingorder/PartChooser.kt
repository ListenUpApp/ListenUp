package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.chapter.ChapterNumbering
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.shownChapterNumbers
import com.calypsan.listenup.client.domain.readingorder.suggestedPartName
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.domain.readingorder.ReadingOrderPartName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** The chapter chooser: which book it is open for, and what the reader has chosen. It writes nothing. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PartChooser(
    contents: Flow<ReadingOrderContents>,
    private val books: BookRepository,
) {
    private val inputs = MutableStateFlow<ChooserInputs?>(null)

    private val book: Flow<ChooserBook?> =
        inputs
            .map { it?.target?.bookId }
            .distinctUntilChanged()
            .flatMapLatest { bookId -> if (bookId == null) flowOf(null) else observeBook(bookId) }

    /** What the chooser shows, and the part it would make. */
    val choice: Flow<PartChoice> =
        combine(contents, inputs, book) { current, input, book ->
            when {
                input == null || current !is ReadingOrderContents.Open || !input.target.isIn(current) -> {
                    PartChoice(PartChooserUiState.Closed)
                }

                book == null || book.book.id != input.target.bookId -> {
                    PartChoice(PartChooserUiState.Loading)
                }

                else -> {
                    book.choiceOf(input, current)
                }
            }
        }.distinctUntilChanged()

    private fun observeBook(bookId: BookId): Flow<ChooserBook?> =
        combine(
            books.observeBookListItems([bookId.value]),
            books.observeChapters(bookId.value),
        ) { found, chapters -> found.firstOrNull()?.let { ChooserBook(it, chapters) } }

    /** Open it for the row [entryId] of [contents]. */
    fun openForRow(
        entryId: String,
        contents: ReadingOrderContents.Open,
    ) {
        inputs.value =
            when (val entry = contents.order.entries.firstOrNull { it.id.value == entryId }) {
                is ReadingOrderEntry.WholeBook -> {
                    ChooserInputs(PartTarget.Behind(entry.id, entry.bookId))
                }

                is ReadingOrderEntry.Part -> {
                    ChooserInputs(
                        target = PartTarget.Change(entry),
                        first = entry.first,
                        last = entry.last,
                        marker = PartEnd.Last,
                        name = entry.name,
                    )
                }

                null -> {
                    return
                }
            }
    }

    /** Open it for [bookId], a book of the list of books to add, with the part [chosen] there before, if any. */
    fun openForBook(
        bookId: BookId,
        chosen: ReadingOrderPart?,
    ) {
        inputs.value =
            ChooserInputs(
                target = PartTarget.ForList(bookId),
                first = chosen?.first,
                last = chosen?.last,
                marker = if (chosen == null) PartEnd.First else PartEnd.Last,
                name = chosen?.name,
            )
    }

    fun changeQuery(query: String) = change { it.copy(query = query) }

    fun moveMarker(end: PartEnd) = change { it.copy(marker = end) }

    fun rename(name: String) = change { it.copy(name = name) }

    /** Make the chapter at [index] of [choice] the end the marker is at. */
    fun pick(
        index: Int,
        choice: PartChoice,
    ) {
        val picked = choice.chapterAt(index) ?: return
        change { input ->
            val first = choice.part?.first
            // A last chapter the book doesn't have any more is no end to keep.
            val last = input.last?.takeIf { choice.part?.last == it }
            val isNewFirst = input.marker == PartEnd.First || first == null || picked.number < first.number
            if (isNewFirst) {
                input.copy(
                    query = "",
                    first = picked,
                    last = last?.takeIf { it.number >= picked.number },
                    marker = PartEnd.Last,
                )
            } else {
                input.copy(query = "", first = first, last = picked, marker = PartEnd.Last)
            }
        }
    }

    /** The part is on its way to be saved. False when there is nothing to save, or it is on its way already. */
    fun startSaving(): Boolean {
        val input = inputs.value ?: return false
        return !input.isSaving && inputs.compareAndSet(input, input.copy(isSaving = true))
    }

    /** It couldn't be saved: the choice stands. */
    fun saveFailed() = inputs.update { it?.copy(isSaving = false) }

    fun close() {
        inputs.value = null
    }

    private fun change(transform: (ChooserInputs) -> ChooserInputs) =
        inputs.update { input -> if (input == null || input.isSaving) input else transform(input) }
}

/** What becomes of the part that is chosen. */
internal sealed interface PartTarget {
    val bookId: BookId

    /** It goes into the order, right behind the whole book [entryId]. */
    data class Behind(
        val entryId: ReadingOrderEntryId,
        override val bookId: BookId,
    ) : PartTarget

    /** It goes back to the list of books to add. */
    data class ForList(
        override val bookId: BookId,
    ) : PartTarget

    /** It takes the place of [part]. */
    data class Change(
        val part: ReadingOrderEntry.Part,
    ) : PartTarget {
        override val bookId: BookId get() = part.bookId
    }

    /** Whether [contents] still has the row this was opened for. */
    fun isIn(contents: ReadingOrderContents.Open): Boolean =
        when (this) {
            is Behind -> contents.order.entries.any { it.id == entryId }
            is Change -> contents.order.entries.any { it.id == part.id }
            is ForList -> true
        }
}

/**
 * What the chooser shows, and what it would save.
 *
 * @property part the chosen part, or null while no chapter is chosen.
 */
internal data class PartChoice(
    val state: PartChooserUiState,
    val target: PartTarget? = null,
    val part: ReadingOrderPart? = null,
    private val chapters: List<Chapter> = [],
) {
    /** The chapter at [index] as a part names it, or null when there is none. */
    fun chapterAt(index: Int): ReadingOrderPartChapter? = chapters.getOrNull(index)?.asEnd(index)
}

/**
 * What the reader has chosen so far. The two ends are kept with their names and starts, so that a rescan while the chooser
 * is open can't turn them into other chapters.
 *
 * @property name what was typed, or null while nothing was.
 */
private data class ChooserInputs(
    val target: PartTarget,
    val query: String = "",
    val first: ReadingOrderPartChapter? = null,
    val last: ReadingOrderPartChapter? = null,
    val marker: PartEnd = PartEnd.First,
    val name: String? = null,
    val isSaving: Boolean = false,
)

private class ChooserBook(
    val book: BookListItem,
    private val chapters: List<Chapter>,
) {
    private val numbers: ChapterNumbering = ChapterNumbers.of(chapters)

    fun choiceOf(
        input: ChooserInputs,
        contents: ReadingOrderContents.Open,
    ): PartChoice {
        val first = input.first?.let(::indexOf)
        val last = input.last?.let(::indexOf)?.takeIf { first != null && it >= first }
        val run = if (first == null) IntRange.EMPTY else first..(last ?: first)
        val suggested =
            first?.let { suggestedPartName(chapters[it].title) }?.take(ReadingOrderPartName.MAX_LENGTH).orEmpty()
        val name = input.name ?: suggested
        val named = ReadingOrderPartName.validate(name.ifBlank { suggested })
        return PartChoice(
            state =
                PartChooserUiState.Chapters(
                    bookId = book.id.value,
                    bookTitle = book.title,
                    purpose = input.target.purpose,
                    query = input.query,
                    chapters = chapters.indices.filter { isFoundBy(input.query.trim(), it) }.map { chapterUi(it, run) },
                    first = first?.let { chapterUi(it, run) },
                    last = last?.let { chapterUi(it, run) },
                    marker = if (first == null) PartEnd.First else input.marker,
                    name = name,
                    suggestedName = suggested,
                    isNameTooLong = name.trim().length > ReadingOrderPartName.MAX_LENGTH,
                    chapterCount = run.count(),
                    durationMs = if (run.isEmpty()) 0L else endOf(run.last) - chapters[run.first].startTime,
                    overlaps = if (run.isEmpty()) [] else overlapsWith(run, input.target, contents),
                    hasLostChapters = input.target.hasLostChapters && first == null,
                    canFinish = named != null && first != null && !input.isSaving,
                    isSaving = input.isSaving,
                ),
            target = input.target,
            part =
                first?.let {
                    ReadingOrderPart(
                        bookId = book.id,
                        name = named.orEmpty(),
                        first = chapters[run.first].asEnd(run.first),
                        last = chapters[run.last].asEnd(run.last),
                    )
                },
            chapters = chapters,
        )
    }

    /** Where [end] is, or null when the book has no such chapter there any more. */
    private fun indexOf(end: ReadingOrderPartChapter): Int? {
        val index = end.number - 1
        return index.takeIf { chapters.getOrNull(it)?.asEnd(it) == end }
    }

    private fun endOf(index: Int): Long =
        chapters.getOrNull(index + 1)?.startTime
            ?: book.duration.takeIf { it > chapters[index].startTime }
            ?: (chapters[index].startTime + chapters[index].duration)

    private fun isFoundBy(
        words: String,
        index: Int,
    ): Boolean =
        words.isEmpty() || chapters[index].title.contains(words, ignoreCase = true) ||
            numbers.numberAt(index)?.toString()?.startsWith(words) == true

    private fun chapterUi(
        index: Int,
        run: IntRange,
    ) = ChooserChapterUi(
        index = index,
        number = numbers.numberAt(index),
        title = chapters[index].title,
        durationMs = endOf(index) - chapters[index].startTime,
        isInPart = index in run,
    )

    private fun overlapsWith(
        run: IntRange,
        target: PartTarget,
        contents: ReadingOrderContents.Open,
    ): List<PartOverlapUi> =
        contents.order.entries
            .filterIsInstance<ReadingOrderEntry.Part>()
            .filter { it.bookId == book.id && it.id != (target as? PartTarget.Change)?.part?.id }
            .mapNotNull { other ->
                val from = indexOf(other.first) ?: return@mapNotNull null
                val to = indexOf(other.last) ?: return@mapNotNull null
                val shared = maxOf(from, run.first)..minOf(to, run.last)
                if (shared.isEmpty()) {
                    null
                } else {
                    PartOverlapUi(other.name, chapters.shownChapterNumbers(shared.first, shared.last))
                }
            }
}

private val PartTarget.purpose: PartChooserPurpose
    get() =
        when (this) {
            is PartTarget.Behind -> PartChooserPurpose.Add
            is PartTarget.ForList -> PartChooserPurpose.Use
            is PartTarget.Change -> PartChooserPurpose.Change
        }

private val PartTarget.hasLostChapters: Boolean get() = this is PartTarget.Change && part.hasLostChapters

private fun Chapter.asEnd(index: Int) = ReadingOrderPartChapter(number = index + 1, title = title, startMs = startTime)
