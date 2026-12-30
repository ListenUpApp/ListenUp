package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.chapter.ChapterNumbering
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.findStories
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
            .map { it?.run { target.bookId } }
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

    /** Open it for [bookId], a book of the list of books to add, with the parts [chosen] there before. */
    fun openForBook(
        bookId: BookId,
        chosen: List<ReadingOrderPart>,
    ) {
        val part = chosen.singleOrNull()
        inputs.value =
            ChooserInputs(
                target = PartTarget.ForList(bookId),
                chosenStories = chosen.toSet(),
                first = part?.first,
                last = part?.last,
                marker = if (part == null) PartEnd.First else PartEnd.Last,
                name = part?.name,
            )
    }

    /** Choose the story at [index] of [choice], or take it back. */
    fun toggleStory(
        index: Int,
        choice: PartChoice,
    ) {
        val story = choice.stories.getOrNull(index) ?: return
        change { input ->
            val chosen = input.chosenStories
            input.copy(chosenStories = if (story in chosen) chosen - story else chosen + story)
        }
    }

    /** Choose all the stories of [choice], or with [isChosen] false none. */
    fun selectAll(
        isChosen: Boolean,
        choice: PartChoice,
    ) = change { it.copy(chosenStories = if (isChosen) choice.stories.toSet() else emptySet()) }

    fun takeBookOut(leaves: Boolean) = change { it.copy(bookLeaves = leaves) }

    /** Show the chapters, or with [byStory] the stories. */
    fun show(byStory: Boolean) = change { it.copy(byStory = byStory) }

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
            // The part's own last chapter stays lost until another is chosen, and nothing is saved before. One that is
            // still there outlives a first chapter that is lost.
            val last = input.last?.takeIf { choice.isLastLost || choice.part == null || choice.part?.last == it }
            val isNewFirst = input.marker == PartEnd.First || first == null || picked.number < first.number
            if (isNewFirst) {
                input.copy(
                    query = "",
                    first = picked,
                    last = last?.takeIf { choice.isLastLost || it.number >= picked.number },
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
 * @property parts the chosen parts, in the book's order; none while nothing is chosen.
 * @property bookLeaves whether they take the place of their whole book.
 * @property stories every story there is to choose.
 * @property isLastLost whether the last chapter that was chosen isn't in the book any more, so another has to be.
 */
internal data class PartChoice(
    val state: PartChooserUiState,
    val target: PartTarget? = null,
    val parts: List<ReadingOrderPart> = [],
    val bookLeaves: Boolean = false,
    val stories: List<ReadingOrderPart> = [],
    val isLastLost: Boolean = false,
    private val chapters: List<Chapter> = [],
) {
    /** Whether there is something to save. */
    val canFinish: Boolean
        get() =
            when (state) {
                is PartChooserUiState.Chapters -> state.canFinish
                is PartChooserUiState.Stories -> state.canFinish
                is PartChooserUiState.Closed, is PartChooserUiState.Loading -> false
            }

    /** The part chosen by its chapters. */
    val part: ReadingOrderPart? get() = parts.singleOrNull()

    /** The chapter at [index] as a part names it, or null when there is none. */
    fun chapterAt(index: Int): ReadingOrderPartChapter? = chapters.getOrNull(index)?.asEnd(index)
}

/**
 * What the reader has chosen so far. The two ends are kept with their names and starts, so that a rescan while the chooser
 * is open can't turn them into other chapters.
 *
 * @property byStory whether to choose among the stories, or null to do so when there are any and it fits what is chosen.
 * @property bookLeaves what the reader said about the whole book leaving the order, or null while they haven't.
 * @property name what was typed, or null while nothing was.
 */
private data class ChooserInputs(
    val target: PartTarget,
    val byStory: Boolean? = null,
    val chosenStories: Set<ReadingOrderPart> = emptySet(),
    val bookLeaves: Boolean? = null,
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
    private val stories: List<ReadingOrderPart> by lazy {
        findStories(chapters).map { story ->
            ReadingOrderPart(
                bookId = book.id,
                name = story.name.take(ReadingOrderPartName.MAX_LENGTH).trim(),
                first = chapters[story.firstChapter - 1].asEnd(story.firstChapter - 1),
                last = chapters[story.lastChapter - 1].asEnd(story.lastChapter - 1),
            )
        }
    }

    fun choiceOf(
        input: ChooserInputs,
        contents: ReadingOrderContents.Open,
    ): PartChoice {
        // A part being changed is one run of chapters, and so is one that was chosen by its chapters before.
        val canShowStories = input.target !is PartTarget.Change && stories.isNotEmpty()
        val byStory = input.byStory ?: input.chosenStories.all { it in stories }
        return if (canShowStories && byStory) storyChoice(input) else chapterChoice(input, contents, canShowStories)
    }

    private fun storyChoice(input: ChooserInputs): PartChoice {
        val chosen = stories.filter { it in input.chosenStories }
        val bookLeaves =
            (input.bookLeaves ?: (chosen.size == stories.size)).takeIf { input.target is PartTarget.Behind }
        return PartChoice(
            state =
                PartChooserUiState.Stories(
                    bookId = book.id.value,
                    bookTitle = book.title,
                    purpose = input.target.purpose,
                    stories =
                        stories.mapIndexed { index, story ->
                            val run = (story.first.number - 1)..<story.last.number
                            ChooserStoryUi(
                                index = index,
                                name = story.name,
                                chapters = numbers.shownChapterNumbers(run.first, run.last),
                                durationMs = endOf(run.last) - chapters[run.first].startTime,
                                isChosen = story in input.chosenStories,
                            )
                        },
                    chosenCount = chosen.size,
                    bookLeaves = bookLeaves,
                    canFinish = chosen.isNotEmpty() && !input.isSaving,
                    isSaving = input.isSaving,
                ),
            target = input.target,
            parts = chosen,
            bookLeaves = bookLeaves == true,
            stories = stories,
            chapters = chapters,
        )
    }

    private fun chapterChoice(
        input: ChooserInputs,
        contents: ReadingOrderContents.Open,
        hasStories: Boolean,
    ): PartChoice {
        val first = input.first?.let(::indexOf)
        val foundLast = input.last?.let(::indexOf)
        val isLastLost = input.last != null && foundLast == null
        val last = foundLast?.takeIf { first != null && it >= first }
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
                    hasStories = hasStories,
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
                    hasLostChapters = isLastLost || (input.target.hasLostChapters && first == null),
                    canFinish = named != null && first != null && !isLastLost && !input.isSaving,
                    isSaving = input.isSaving,
                ),
            target = input.target,
            parts =
                listOfNotNull(
                    first?.let {
                        ReadingOrderPart(
                            bookId = book.id,
                            name = named.orEmpty(),
                            first = chapters[run.first].asEnd(run.first),
                            last = chapters[run.last].asEnd(run.last),
                        )
                    },
                ),
            isLastLost = isLastLost,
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
            numbers.numberAt(index)?.run { toString().startsWith(words) } == true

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
    ): List<PartOverlapUi> {
        val changed = (target as? PartTarget.Change)?.run { part.id }
        return contents.order.entries
            .filterIsInstance<ReadingOrderEntry.Part>()
            .filter { it.bookId == book.id && it.id != changed }
            .mapNotNull { other ->
                val from = indexOf(other.first) ?: return@mapNotNull null
                val to = indexOf(other.last) ?: return@mapNotNull null
                val shared = maxOf(from, run.first)..minOf(to, run.last)
                if (shared.isEmpty()) {
                    null
                } else {
                    PartOverlapUi(other.name, numbers.shownChapterNumbers(shared.first, shared.last))
                }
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
