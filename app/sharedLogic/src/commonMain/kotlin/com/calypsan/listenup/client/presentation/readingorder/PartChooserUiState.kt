package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.client.domain.readingorder.ShownChapters

/**
 * What the chapter chooser shows: the page, sheet or panel where the reader says which chapters of a book are a part of
 * it, by the first and the last one. It opens over the editor, and [PartChooserEvent] drives it.
 */
sealed interface PartChooserUiState {
    /** It isn't open. */
    data object Closed : PartChooserUiState

    /** It is open, and the book's chapters are being read. */
    data object Loading : PartChooserUiState

    /**
     * The stories of a collection, to take whole ones as parts. This comes first for a book that looks like one;
     * [PartChooserEvent.ChooseChapters] goes on to [Chapters].
     *
     * @property stories the stories, in the book's order.
     * @property chosenCount how many are chosen: "Add 9 parts", "Use 2 parts". "Select none" when it is all of them, else
     *   "Select all".
     * @property bookLeaves whether the whole book leaves the order as its parts come in, for the switch "Take the whole
     *   book out". Null when there is none: the parts are not made from a book in the order.
     * @property canFinish whether [PartChooserEvent.Done] does anything.
     * @property isSaving true from [PartChooserEvent.Done] until the parts are saved. Then the chooser closes.
     */
    data class Stories(
        val bookId: String,
        val bookTitle: String,
        val purpose: PartChooserPurpose,
        val stories: List<ChooserStoryUi>,
        val chosenCount: Int,
        val bookLeaves: Boolean?,
        val canFinish: Boolean,
        val isSaving: Boolean,
    ) : PartChooserUiState

    /**
     * The chapters of the book.
     *
     * @property purpose what [PartChooserEvent.Done] does, for the button's word.
     * @property hasStories whether [PartChooserEvent.ChooseStories] goes back to a list of [Stories].
     * @property query the search text, on a chapter's name or number.
     * @property chapters the chapters to list: all of them, or those [query] finds. Key them by
     *   [ChooserChapterUi.index]. Empty when nothing matches.
     * @property first the chapter the part starts with, or null while none is chosen.
     * @property last the chapter it ends with, or null while none is chosen: then the part is [first] alone, and
     *   [PartChooserEvent.Done] takes it as that.
     * @property marker the end the next tap on a chapter sets.
     * @property name what the name field holds: what was typed, or [suggestedName] until something is.
     * @property suggestedName the name the part gets when its field is left blank, the first chapter's. Empty when there
     *   is none.
     * @property isNameTooLong the name can't be saved as it is.
     * @property chapterCount how many chapters are chosen, [durationMs] long together: "17 chapters · 6h 17m". 0 while
     *   none are.
     * @property overlaps the parts of this book the order already has that share chapters with this one, which is fine:
     *   "Chapter 62 is also in Lucky Tom. That's fine."
     * @property hasLostChapters the part being changed lost its chapters to a rescan, so they have to be chosen again.
     * @property canFinish whether [PartChooserEvent.Done] does anything.
     * @property isSaving true from [PartChooserEvent.Done] until the part is saved. Then the chooser closes.
     */
    data class Chapters(
        val bookId: String,
        val bookTitle: String,
        val purpose: PartChooserPurpose,
        val hasStories: Boolean,
        val query: String,
        val chapters: List<ChooserChapterUi>,
        val first: ChooserChapterUi?,
        val last: ChooserChapterUi?,
        val marker: PartEnd,
        val name: String,
        val suggestedName: String,
        val isNameTooLong: Boolean,
        val chapterCount: Int,
        val durationMs: Long,
        val overlaps: List<PartOverlapUi>,
        val hasLostChapters: Boolean,
        val canFinish: Boolean,
        val isSaving: Boolean,
    ) : PartChooserUiState
}

/** What the chooser does with the chapters once they are chosen. */
enum class PartChooserPurpose {
    /** Add the part to the order: "Add part". */
    Add,

    /** Hand it back to the list of books to add, which adds it with the rest: "Use part". */
    Use,

    /** Change a part that is in the order: "Save". */
    Change,
}

/** One end of a part. */
enum class PartEnd {
    /** The chapter it starts with. */
    First,

    /** The chapter it ends with. */
    Last,
}

/**
 * One chapter to choose from.
 *
 * @property index its place in the book, from 0, by which [PartChooserEvent.PickChapter] names it.
 * @property number the number it is shown with, "Ch 73"; null for a chapter that has none.
 * @property isInPart whether it is one of the chosen chapters, the two ends included.
 */
data class ChooserChapterUi(
    val index: Int,
    val number: Int?,
    val title: String,
    val durationMs: Long,
    val isInPart: Boolean,
)

/**
 * One story to take as a part.
 *
 * @property index its place in the list, by which [PartChooserEvent.ToggleStory] names it.
 * @property chapters the chapters it runs over, or null when they have no numbers.
 */
data class ChooserStoryUi(
    val index: Int,
    val name: String,
    val chapters: ShownChapters?,
    val durationMs: Long,
    val isChosen: Boolean,
)

/**
 * A part of the order that shares chapters with the one being chosen.
 *
 * @property chapters the shared ones, or null when they have no numbers to name them by.
 */
data class PartOverlapUi(
    val partName: String,
    val chapters: ShownChapters?,
)

/** What the reader does in the chapter chooser, opening and closing it included. */
sealed interface PartChooserEvent {
    /**
     * Open it for a row of the order: to add a part of a whole book, right behind that book, or to change the name and
     * chapters of a part.
     */
    data class OpenForRow(
        val entryId: String,
    ) : PartChooserEvent

    /** Open it for a book of the list of books to add. Done hands the part back to that list. */
    data class OpenForBook(
        val bookId: String,
    ) : PartChooserEvent

    /** Choose the story at [index], or take it back. */
    data class ToggleStory(
        val index: Int,
    ) : PartChooserEvent

    /** Choose every story, or with [isChosen] false none. */
    data class SelectAllStories(
        val isChosen: Boolean,
    ) : PartChooserEvent

    /** Say whether the whole book leaves the order as its parts come in. Until then it does when all are chosen. */
    data class TakeBookOut(
        val leaves: Boolean,
    ) : PartChooserEvent

    /** "Choose chapters yourself": from the stories to the chapters. */
    data object ChooseChapters : PartChooserEvent

    /** From the chapters back to the stories. What was chosen in either is still there. */
    data object ChooseStories : PartChooserEvent

    /** Search the chapters. */
    data class ChangeQuery(
        val query: String,
    ) : PartChooserEvent

    /**
     * Tap the chapter at [index]: it becomes the end [PartChooserUiState.Chapters.marker] is at, and the marker moves on
     * to the last one. A chapter before the first becomes the first, whichever end was asked for. It closes the search;
     * scroll the whole list to it then.
     */
    data class PickChapter(
        val index: Int,
    ) : PartChooserEvent

    /** Move the marker to [end], to choose that one again. Scroll the list to the chapter it has now. */
    data class MoveMarker(
        val end: PartEnd,
    ) : PartChooserEvent

    /** Type a name. */
    data class Rename(
        val name: String,
    ) : PartChooserEvent

    /** Add or use the chosen parts, or save the changed one. */
    data object Done : PartChooserEvent

    /** Close it and forget the choice. */
    data object Close : PartChooserEvent
}

/**
 * Parts were added to the order, and [bookCount] whole books with them: say so, and offer
 * [ReadingOrderEditorViewModel.undoPartsAdded] with [undo], which takes all of them out again. Close the list of books to
 * add if it covers the editor.
 *
 * @property names the names of the parts, in order: "Added Lucky Tom", "Added 2 parts".
 */
data class PartsAdded(
    val names: List<String>,
    val bookCount: Int,
    val undo: PartsAddedToken,
)

/** Names one [PartsAdded], for [ReadingOrderEditorViewModel.undoPartsAdded]. Opaque: hand back the one it brought. */
class PartsAddedToken
