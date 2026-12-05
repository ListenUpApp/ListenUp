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
 * @property number One-based, as a person counts ("Ch. 6").
 * @property title The chapter's own title.
 * @property startMs Where the chapter starts in the book, in milliseconds.
 * @property elapsedInChapterMs How far into the chapter the position is ("Now playing · 12 min in").
 * @property isInPlayer Whether this book is the player's loaded book: its row says "Now playing" only then, and
 *   "You're here" while another book is in the player.
 * @property partTitle The part this chapter sits in, for "Part I · Ch. 7 · 5". Null outside any part, and for a
 *   chapter named for its part: there the title already is the part's name, and it would read twice.
 */
data class CurrentChapter(
    val index: Int,
    val number: Int,
    val title: String,
    val startMs: Long,
    val elapsedInChapterMs: Long,
    val isInPlayer: Boolean = false,
    val partTitle: String? = null,
) {
    /** What this chapter's row says about the listener: decided here once, worded by each platform. */
    val whereYouAre: WhereYouAre
        get() =
            WhereYouAre(
                kind = if (isInPlayer) WhereYouAreKind.NowPlaying else WhereYouAreKind.YoureHere,
                elapsedMs = elapsedInChapterMs.takeIf { it >= MILLIS_PER_MINUTE },
            )
}

/**
 * The label on the listener's own chapter row: "Now playing · 12m in", "You're here · 12m in", or the bare words
 * under a minute in. The decision lives here; each platform maps it to its own strings and duration format.
 *
 * @property kind Which words: never "Now playing" for a book that isn't in the player.
 * @property elapsedMs How far into the chapter, in milliseconds, for the "· 12m in" suffix; null under a minute in,
 *   where there is nothing to count yet.
 */
data class WhereYouAre(
    val kind: WhereYouAreKind,
    val elapsedMs: Long?,
)

/** Which words a [WhereYouAre] uses. */
sealed interface WhereYouAreKind {
    /** This book is the player's loaded book: "Now playing". */
    data object NowPlaying : WhereYouAreKind

    /** Another book is in the player: "You're here". */
    data object YoureHere : WhereYouAreKind
}

private const val MILLIS_PER_MINUTE = 60_000L
