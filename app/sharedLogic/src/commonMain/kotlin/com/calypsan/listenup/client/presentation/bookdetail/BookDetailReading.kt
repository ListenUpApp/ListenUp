package com.calypsan.listenup.client.presentation.bookdetail

/**
 * Where the reader is with a book: what Book Detail's primary action, progress unit and section order follow.
 * Live — it changes the moment the saved position does (playback finishing the book, Mark as finished, Restart).
 */
sealed interface ReadingStage {
    /** No progress and not finished: the reader is deciding. */
    data object NotStarted : ReadingStage

    /** Some progress, not finished. */
    data object InProgress : ReadingStage

    /** Finished: the flag, or a position inside the end credits (`FinishedPolicy`, through `BookProgress`). */
    data object Finished : ReadingStage
}

/**
 * What Book Detail's primary button does. "Preparing…" is not a value here: it is the platform player's own state.
 * A held book has one too, but the triage layout replaces the action unit, so it is never drawn.
 */
sealed interface PrimaryAction {
    /** Not started: start from the beginning. */
    data object Play : PrimaryAction

    /** In progress: carry on from the saved position. */
    data object Resume : PrimaryAction

    /** Finished: start a new listen-through. */
    data object ListenAgain : PrimaryAction

    /** The server is unreachable and nothing of this book is on the device. The only disabled state. */
    data object UnavailableOffline : PrimaryAction
}

/**
 * A section of Book Detail below the action unit. The hero, progress unit, action unit and social line never move;
 * only these reorder, by [ReadingStage], once per visit (see [BookDetailUiState.Ready.sectionOrder]). Story World
 * joins when the feature exists: its slot is after Chapters (in progress), Readers (finished) and Chapters (not
 * started).
 */
sealed interface BookDetailSection {
    /** The synopsis. */
    data object About : BookDetailSection

    /** Ratings; led by your own rating ("How was it?") once finished. */
    data object Ratings : BookDetailSection

    /** The Hardcover row. Platforms skip it when Hardcover is not connected. */
    data object Hardcover : BookDetailSection

    /** Who else is reading. Platforms skip it when nobody is. */
    data object Readers : BookDetailSection

    /** The chapter list, collapsed to [BookDetailUiState.Ready.chapterPreview]. */
    data object Chapters : BookDetailSection

    /** The details rows. */
    data object Details : BookDetailSection
}

/**
 * The chapter the saved position sits in, while the book is in progress.
 *
 * @property index Zero-based index into [BookDetailUiState.Ready.chapters].
 * @property number The number its row shows ("Ch. 6"), or null when it is shown as its part's header.
 * @property title The chapter's own title.
 * @property startMs Where the chapter starts in the book, in milliseconds.
 * @property elapsedInChapterMs How far into the chapter the position is.
 * @property partTitle The part this chapter sits in, for "Part I · Ch. 7 · 5". Null outside any part, and for a
 *   chapter named for its part: there the title already is the part's name, and it would read twice.
 * @property chapterId The chapter's [com.calypsan.listenup.client.domain.model.Chapter.id], the id its row carries.
 * @property you Your avatar, drawn on this chapter's row as everyone else's is on theirs, and live while this book is
 *   playing. Null when the signed-in user is not known yet.
 */
data class CurrentChapter(
    val index: Int,
    val number: Int?,
    val title: String,
    val startMs: Long,
    val elapsedInChapterMs: Long,
    val partTitle: String? = null,
    val chapterId: String,
    val you: ChapterReaderFace? = null,
)
