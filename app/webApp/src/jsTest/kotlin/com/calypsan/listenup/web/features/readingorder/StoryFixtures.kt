package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.readingorder.AddBooksGroupUi
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.ChooserChapterUi
import com.calypsan.listenup.client.presentation.readingorder.ChooserStoryUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import com.calypsan.listenup.client.presentation.readingorder.PartOverlapUi
import com.calypsan.listenup.client.presentation.readingorder.PartPlayOffer
import com.calypsan.listenup.client.presentation.readingorder.PartSheetUiState
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedPartUi
import com.calypsan.listenup.client.presentation.seriesdetail.ResumeOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesResumeUi
import com.calypsan.listenup.domain.readingorder.ReadingOrderPartName
import com.calypsan.listenup.web.features.nowplaying.UndoableJump
import com.calypsan.listenup.web.features.seriesdetail.readySeries
import com.calypsan.listenup.web.features.seriesdetail.seriesBook
import kotlin.js.Date
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/** A collection of stories in an invented series, and an order that takes one of its stories on its own. */
internal object LanternCoast {
    const val SERIES = "Lantern Coast"

    val harbour = book("lc1", "The Harbour Wall")
    val collection = book("lc2", "Lanterns at Low Tide")
    val breakwater = book("lc3", "Breakwater")

    private const val MINUTE = 60_000L

    private fun book(
        id: String,
        title: String,
    ) = seriesBook(id, title, null, seriesId = "s-lantern", authors = [BookContributor("c-quill", "Mara Quill")])

    /** Two stories of three chapters each, between a foreword and an afterword that have no numbers. */
    val chapters: List<ChooserChapterUi> =
        [
            chapter(0, null, "Foreword", 3),
            chapter(1, 1, "The Ferryman’s Bell", 32),
            chapter(2, 2, "The Crossing", 41),
            chapter(3, 3, "The Far Bank", 28),
            chapter(4, 4, "Salt and Thunder", 57),
            chapter(5, 5, "The Squall", 63),
            chapter(6, 6, "Low Water", 46),
            chapter(7, null, "Afterword", 4),
        ]

    /** A book long enough that its list has to scroll. */
    fun manyChapters(count: Int): List<ChooserChapterUi> = List(count) { chapter(it, it + 1, "Chapter ${it + 1}", 20) }

    private fun chapter(
        index: Int,
        number: Int?,
        title: String,
        minutes: Long,
    ) = ChooserChapterUi(index, number, title, minutes * MINUTE, isInPart = false)

    private val place = BookPlaceUi(SERIES, isAlsoIn = false, sequence = "1")

    val bell =
        OrderedBookRow(
            entryId = "e-bell",
            number = 2,
            book = collection,
            place = place,
            part = OrderedPartUi("The Ferryman’s Bell", ShownChapters(1, 3), 101 * MINUTE, hasLostChapters = false),
            note = EntryNote.FromBook("Lanterns at Low Tide"),
        )

    /** The Harbour Wall, a story of the collection, the collection itself, then Breakwater, which has one chapter. */
    fun rows(): List<OrderedBookRow> =
        [
            OrderedBookRow("e-wall", 1, harbour, place),
            bell,
            OrderedBookRow("e-low", 3, collection, place.copy(sequence = "2")),
            OrderedBookRow("e-break", 4, breakwater, place.copy(sequence = "3")),
        ]

    fun editor(rows: List<OrderedBookRow> = rows()) =
        ultimateEditor(name = "Slowly, by lamplight", rows = rows, hasSubSeries = false)
            .copy(seriesName = SERIES, dividableBooks = setOf(harbour.id, collection.id))

    fun books(
        isChosen: Boolean = true,
        partNames: List<String> = [],
        hasParts: Boolean = true,
    ) = AddBooksUiState.Ready(
        seriesName = SERIES,
        query = "",
        groups =
            [
                AddBooksGroupUi(
                    key = "lantern",
                    path = [],
                    isAlsoIn = false,
                    books =
                        [
                            AddableBookUi(collection, "2", null, isChosen, partNames, hasParts),
                            AddableBookUi(breakwater, "3", 4, isSelected = false),
                        ],
                ),
            ],
        selectedCount = if (isChosen) maxOf(1, partNames.size) else 0,
        selectedParts = partNames.size,
    )

    /** The series' page in the order of [rows]: the ferryman's story is partway through, and Continue resumes it. */
    fun seriesPage(
        progress: EntryProgressUi? = EntryProgressUi.InProgress(39, 0.39f, 62 * MINUTE),
        rows: List<OrderedBookRow> = rows(),
    ): SeriesDetailUiState.Ready =
        readySeries(
            seriesId = "s-lantern",
            seriesName = SERIES,
            books = [harbour, collection, breakwater],
            finishedBookIds = setOf(harbour.id),
        ).copy(
            entryProgress =
                mapOf("e-wall" to EntryProgressUi.Finished) + listOfNotNull(progress?.let { bell.entryId to it }),
            resumeTarget = collection.id,
            resumeBook =
                SeriesResumeUi(
                    bookId = collection.id.value,
                    title = bell.title,
                    seriesName = SERIES,
                    sequence = null,
                    hasStarted = true,
                    order = ResumeOrderUi("Slowly, by lamplight", bell.number, total = rows.size),
                    part = BookPart(bell.entryId, bell.title),
                ),
            order =
                SeriesOrderUi(
                    selected = SeriesOrderChoiceUi.UserMade("lamplight"),
                    list =
                        SeriesOrderList.Numbered(
                            name = "Slowly, by lamplight",
                            rows = rows,
                            total = rows.size,
                            fullOrderOn = null,
                            notInOrder = [],
                            isNotInOrderCollapsed = true,
                        ),
                ),
        )

    /** The ferryman's story opened from its order, left partway. */
    fun part(): PartSheetUiState.Ready =
        PartSheetUiState.Ready(
            bookId = collection.id.value,
            bookTitle = collection.title,
            name = bell.title,
            note = EntryNote.FromBook(collection.title),
            chapters = ShownChapters(1, 3),
            durationMs = 101 * MINUTE,
            progress = EntryProgressUi.InProgress(39, 0.39f, 62 * MINUTE),
            finishedAtMs = null,
            isFinishedWithBook = false,
            play = PartPlayOffer.Continue,
            marking = FeatureAvailability.Available,
        )

    fun stories(isChosen: Boolean): List<ChooserStoryUi> =
        [
            ChooserStoryUi(0, "The Ferryman’s Bell", ShownChapters(1, 3), 101 * MINUTE, isChosen),
            ChooserStoryUi(1, "Salt and Thunder", ShownChapters(4, 6), 166 * MINUTE, isChosen),
        ]

    fun choosing(
        purpose: PartChooserPurpose = PartChooserPurpose.Add,
        chapters: List<ChooserChapterUi> = LanternCoast.chapters,
        hasStories: Boolean = false,
    ) = PartChooserUiState.Chapters(
        bookId = collection.id.value,
        bookTitle = collection.title,
        purpose = purpose,
        hasStories = hasStories,
        query = "",
        chapters = chapters,
        first = null,
        last = null,
        marker = PartEnd.First,
        name = "",
        suggestedName = "",
        isNameTooLong = false,
        chapterCount = 0,
        durationMs = 0,
        overlaps = [],
        hasLostChapters = false,
        canFinish = false,
        isSaving = false,
    )

    fun choosingStories(
        purpose: PartChooserPurpose = PartChooserPurpose.Add,
        isChosen: Boolean = false,
        bookLeaves: Boolean? = false,
    ) = PartChooserUiState.Stories(
        bookId = collection.id.value,
        bookTitle = collection.title,
        purpose = purpose,
        stories = stories(isChosen),
        chosenCount = if (isChosen) 2 else 0,
        bookLeaves = bookLeaves,
        canFinish = isChosen,
        isSaving = false,
    )
}

/** Answers the chooser's events the way the shared ViewModel does, over [all] the chapters of its book. */
internal class FakePartChooser(
    private val editor: FakeOrderEditor,
    opensWith: PartChooserUiState = LanternCoast.choosing(),
    private val overlaps: (IntRange) -> List<PartOverlapUi> = { [] },
) {
    private val start = opensWith
    private val all = (opensWith as? PartChooserUiState.Chapters)?.chapters ?: LanternCoast.chapters

    fun answer(event: PartChooserEvent) {
        val state = editor.partChooser.value
        editor.partChooser.value =
            when (event) {
                is PartChooserEvent.OpenForRow, is PartChooserEvent.OpenForBook -> start
                is PartChooserEvent.Close -> PartChooserUiState.Closed
                is PartChooserEvent.ChooseChapters -> LanternCoast.choosing(hasStories = true)
                is PartChooserEvent.ChooseStories -> LanternCoast.choosingStories()
                is PartChooserEvent.Done -> state
                else -> choose(state, event)
            }
    }

    private fun choose(
        state: PartChooserUiState,
        event: PartChooserEvent,
    ): PartChooserUiState =
        when (state) {
            is PartChooserUiState.Chapters -> choose(state, event)
            is PartChooserUiState.Stories -> choose(state, event)
            else -> state
        }

    private fun choose(
        state: PartChooserUiState.Stories,
        event: PartChooserEvent,
    ): PartChooserUiState.Stories {
        val stories =
            when (event) {
                is PartChooserEvent.ToggleStory -> {
                    state.stories.map { if (it.index == event.index) it.copy(isChosen = !it.isChosen) else it }
                }

                is PartChooserEvent.SelectAllStories -> {
                    state.stories.map { it.copy(isChosen = event.isChosen) }
                }

                else -> {
                    state.stories
                }
            }
        val chosen = stories.count { it.isChosen }
        val bookLeaves = if (event is PartChooserEvent.TakeBookOut) event.leaves else state.bookLeaves
        return state.copy(stories = stories, chosenCount = chosen, canFinish = chosen > 0, bookLeaves = bookLeaves)
    }

    private fun choose(
        state: PartChooserUiState.Chapters,
        event: PartChooserEvent,
    ): PartChooserUiState.Chapters =
        when (event) {
            is PartChooserEvent.ChangeQuery -> {
                val found = all.map { chapter -> state.chapters.find { it.index == chapter.index } ?: chapter }
                state.copy(query = event.query, chapters = found.filter { it.title.contains(event.query, true) })
            }

            is PartChooserEvent.MoveMarker -> {
                state.copy(marker = event.end)
            }

            is PartChooserEvent.Rename -> {
                val isTooLong = event.name.length > ReadingOrderPartName.MAX_LENGTH
                state.copy(name = event.name, isNameTooLong = isTooLong, canFinish = !isTooLong)
            }

            is PartChooserEvent.PickChapter -> {
                val first = state.first?.index
                if (state.marker == PartEnd.First || first == null || event.index < first) {
                    state.chosen(event.index, state.last?.index?.takeIf { it >= event.index })
                } else {
                    state.chosen(first, event.index)
                }
            }

            else -> {
                state
            }
        }

    private fun PartChooserUiState.Chapters.chosen(
        first: Int,
        last: Int?,
    ): PartChooserUiState.Chapters {
        val run = first..(last ?: first)
        val shown = all.map { it.copy(isInPart = it.index in run) }
        return copy(
            query = "",
            chapters = shown,
            first = shown[first],
            last = last?.let(shown::get),
            marker = PartEnd.Last,
            name = shown[first].title,
            suggestedName = shown[first].title,
            chapterCount = run.count(),
            durationMs = run.sumOf { shown[it].durationMs },
            overlaps = overlaps(run),
            canFinish = true,
        )
    }
}

/** An editor of [LanternCoast]'s order whose chooser opens with [opensWith] and answers as the real one does. */
internal fun storyEditor(
    opensWith: PartChooserUiState = LanternCoast.choosing(),
    books: AddBooksUiState = LanternCoast.books(),
    overlaps: (IntRange) -> List<PartOverlapUi> = { [] },
    onEvent: (PartChooserEvent) -> Unit = {},
): FakeOrderEditor {
    val editor = FakeOrderEditor(LanternCoast.editor(), books)
    val chooser = FakePartChooser(editor, opensWith, overlaps)
    editor.onChooserEvent = { event ->
        onEvent(event)
        chooser.answer(event)
    }
    return editor
}

/** Starts parts as the shell's session does, remembering in [calls] what it was asked for. */
internal class FakePartStarter {
    val calls = mutableListOf<String>()
    val jumps = Channel<UndoableJump>(Channel.UNLIMITED)

    val open: OpenPartStarter = {
        PartStarterSession(
            jumps = jumps.receiveAsFlow(),
            onPlay = { calls += "play:$it" },
            onStartOver = { calls += "startOver:$it" },
            close = {},
        )
    }
}

/** One opened part, which marks as the real one does and remembers in [calls] what it was asked for. */
internal class FakePartDialog(
    opensWith: PartSheetUiState = LanternCoast.part(),
) {
    val state = MutableStateFlow(opensWith)
    val calls = mutableListOf<String>()
    private val undoMarks = Channel<() -> Unit>(Channel.UNLIMITED)

    val open: OpenPartDialog = { entryId ->
        calls += "open:$entryId"
        PartDialogSession(
            state = state,
            undoMarks = undoMarks.receiveAsFlow(),
            onMark = ::mark,
            close = { calls += "close" },
        )
    }

    private fun mark(isFinished: Boolean) {
        calls += "mark:$isFinished"
        val before = state.value as PartSheetUiState.Ready
        state.value =
            if (isFinished) {
                before.copy(
                    progress = EntryProgressUi.Finished,
                    finishedAtMs = Date.now().toLong(),
                    play = PartPlayOffer.ListenAgain,
                )
            } else {
                before.copy(progress = null, finishedAtMs = null, play = PartPlayOffer.Play)
            }
        val _ = undoMarks.trySend { state.value = before }
    }
}
