package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.domain.model.ScanProgressState
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.discover.CurrentlyListeningUiSession
import com.calypsan.listenup.client.presentation.discover.CurrentlyListeningUiState
import com.calypsan.listenup.client.presentation.discover.DiscoverBooksUiState
import com.calypsan.listenup.client.presentation.discover.DiscoverUiBook
import com.calypsan.listenup.client.presentation.discover.RecentlyAddedUiBook
import com.calypsan.listenup.client.presentation.discover.RecentlyAddedUiState
import com.calypsan.listenup.client.presentation.home.FinishedCard
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.home.HomeUiState

/** The most books the large place holds. */
private const val MOST_IN_REEL = 10

/** What a television's Home shows. */
internal sealed interface TvHomeContent {
    data object Loading : TvHomeContent

    /** Home could not be read at all. */
    data class Failed(
        val error: AppError,
    ) : TvHomeContent

    /** The first books are on their way, and nothing is in progress yet. [scan] counts them, where it can. */
    data class Arriving(
        val scan: ScanProgressState?,
        val soFar: TvRow.Books?,
    ) : TvHomeContent

    data object Empty : TvHomeContent

    /** Books. [reel] is null when nothing is started and nothing is left to start. */
    data class Books(
        val reel: TvReel?,
        val rows: List<TvRow>,
        val notice: TvNotice?,
    ) : TvHomeContent
}

/** Something wrong that a retry may help. */
internal enum class TvNotice { ServerUnreachable, Offline, ListeningNotLoaded }

/** The large place at the top. */
internal data class TvReel(
    val kind: Kind,
    val books: List<TvReelBook>,
) {
    /** What the books have in common, which decides what OK does. */
    enum class Kind {
        /** Books already chosen: OK plays. */
        ContinueListening,

        /** Books nobody has chosen yet: OK opens. A story plays here too, for its book's page can't start it. */
        SomethingNew,
    }
}

/** A book in the large place, with what is worth saying about it there. */
internal data class TvReelBook(
    val book: TvBook,
    val note: TvNote?,
    /** Null for a book not started. */
    val place: Place?,
    val durationMs: Long?,
    /** It follows what they finished: a whole book is then meant whole, though they were in a part of it. */
    val comesNext: Boolean = false,
) {
    /** How far the listener is, and what is left. */
    data class Place(
        val progress: Float,
        val leftMs: Long,
    )
}

/**
 * A book's cover and the words under it.
 *
 * @property part The part of the book that is meant, by its name, or null for the book itself.
 * @property entryId The part to start, by its entry in a reading order, when that is what comes next.
 * @property inProgress How far that part was heard already, if it was begun.
 */
internal data class TvBook(
    val id: String,
    val title: String,
    val authors: String?,
    val coverPath: String?,
    val coverHash: String?,
    val part: String? = null,
    val entryId: String? = null,
    val inProgress: BookPartInProgress? = null,
) {
    /** Tells it from everything else on the page: a story to start may stand beside its book. */
    val key: String get() = entryId ?: id
}

/** The line over a title: the one thing worth knowing about the book right now. */
internal sealed interface TvNote {
    data object NowPlaying : TvNote

    data object Paused : TvNote

    data object NeedsConnection : TvNote

    /** Who reads it, for a book the listener may not know. */
    data class NarratedBy(
        val names: String,
    ) : TvNote

    /** An AI voice reads it, so there is nobody to name. */
    data object NarratedByAi : TvNote

    /** It follows [finishedTitle], which was finished lately. */
    data class NextIn(
        val name: String,
        val finishedTitle: String,
    ) : TvNote
}

/** One row under the large place. */
internal sealed interface TvRow {
    val kind: Kind

    /** Which row it is, in the order they stand. [SoFar] is what has arrived while a library is still arriving. */
    enum class Kind { UpNext, RecentlyAdded, SoFar, Shelves, Others }

    /** A row of covers. OK opens a book, and plays a story. */
    data class Books(
        override val kind: Kind,
        val books: List<TvBook>,
    ) : TvRow

    /** The listener's own shelves. */
    data class Shelves(
        val shelves: List<Shelf>,
    ) : TvRow {
        override val kind = Kind.Shelves
    }

    /** What other people on the server are listening to. */
    data class Others(
        val sessions: List<CurrentlyListeningUiSession>,
    ) : TvRow {
        override val kind = Kind.Others
    }
}

/**
 * The book in the player.
 *
 * @property isOver Whether nothing of it is left to go on with ([PlayerPhase.isOver]).
 */
internal data class TvLoadedBook(
    val book: TvBook,
    val isPlaying: Boolean,
    val isOver: Boolean,
)

/** Whether the loaded book has finished, or has left the library. Paused, stalled or failed, it can still go on. */
internal val PlayerPhase.isOver: Boolean
    get() =
        this == PlayerPhase.Finished ||
            (this is PlayerPhase.Unavailable && reason is PlaybackError.NoLongerAvailable)

/** Audio is playing, or is about to again by itself. */
internal val PlayerPhase.isListening: Boolean
    get() =
        this == PlayerPhase.Playing || this == PlayerPhase.Buffering || this == PlayerPhase.Reconnecting ||
            this == PlayerPhase.SleepFading

/** Whether the player has [bookId]. */
internal fun TvLoadedBook?.holds(bookId: String): Boolean = this != null && book.id == bookId

/** Everything [tvHomeContent] is made from. */
internal data class TvHomeSources(
    val home: HomeUiState,
    val fresh: DiscoverBooksUiState,
    val recent: RecentlyAddedUiState,
    val others: CurrentlyListeningUiState,
    val loaded: TvLoadedBook?,
    /** The covers on screen while the library arrives: they stay, and what comes is added to them. */
    val shownSoFar: List<TvBook> = [],
)

/** Home as a television shows it. A row with nothing in it is not there. */
internal fun tvHomeContent(sources: TvHomeSources): TvHomeContent =
    when (val home = sources.home) {
        HomeUiState.Loading -> TvHomeContent.Loading
        is HomeUiState.Error -> TvHomeContent.Failed(home.error)
        is HomeUiState.Ready -> readyContent(home, sources)
    }

private fun readyContent(
    home: HomeUiState.Ready,
    sources: TvHomeSources,
): TvHomeContent {
    val recent = (sources.recent as? RecentlyAddedUiState.Ready)?.books.orEmpty().map { it.toTvBook() }
    val started = startedBooks(home, sources.loaded)
    val failed = home.continueListeningError != null
    return when {
        started.isNotEmpty() || failed -> {
            booksContent(
                home = home,
                sources = sources,
                reel = TvReel(TvReel.Kind.ContinueListening, started).takeIf { started.isNotEmpty() },
                recent = recent,
            )
        }

        home.isLibraryArriving -> {
            TvHomeContent.Arriving(home.scanProgress, booksRow(TvRow.Kind.SoFar, sources.shownSoFar.keptWith(recent)))
        }

        sources.fresh == DiscoverBooksUiState.Loading || sources.recent == RecentlyAddedUiState.Loading -> {
            TvHomeContent.Loading
        }

        sources.fresh is DiscoverBooksUiState.Ready && sources.fresh.isEmpty && recent.isEmpty() -> {
            TvHomeContent.Empty
        }

        else -> {
            booksContent(home = home, sources = sources, reel = newBooks(home, sources), recent = recent)
        }
    }
}

private fun booksContent(
    home: HomeUiState.Ready,
    sources: TvHomeSources,
    reel: TvReel?,
    recent: List<TvBook>,
): TvHomeContent.Books {
    val inReel = reel?.books.orEmpty()
    val upNext =
        home.upNext
            .map { it.toTvBook() }
            .filterNot { next -> inReel.any { next.isShownAs(it.book) } }
            .distinctBy { it.key }
    val others = (sources.others as? CurrentlyListeningUiState.Ready)?.sessions.orEmpty()
    return TvHomeContent.Books(
        reel = reel,
        rows =
            listOfNotNull(
                booksRow(TvRow.Kind.UpNext, upNext),
                booksRow(TvRow.Kind.RecentlyAdded, recent),
                TvRow.Shelves(home.myShelves).takeIf { home.myShelves.isNotEmpty() },
                TvRow.Others(others).takeIf { others.isNotEmpty() },
            ),
        notice =
            when {
                home.connectivity == HomeConnectivity.Offline -> TvNotice.Offline
                home.isOffline -> TvNotice.ServerUnreachable
                home.continueListeningError != null -> TvNotice.ListeningNotLoaded
                else -> null
            },
    )
}

/** These books as they are now, and after them what [recent] adds. The newest alone would keep replacing each other. */
private fun List<TvBook>.keptWith(recent: List<TvBook>): List<TvBook> {
    val current = recent.associateBy { it.id }
    val shown = map { it.id }
    return (map { current[it.id] ?: it } + recent.filterNot { it.id in shown }).take(MOST_IN_REEL)
}

private fun booksRow(
    kind: TvRow.Kind,
    books: List<TvBook>,
): TvRow.Books? = TvRow.Books(kind, books).takeIf { books.isNotEmpty() }

/** Every book in progress, and before them the one that follows a book just finished. */
private fun startedBooks(
    home: HomeUiState.Ready,
    loaded: TvLoadedBook?,
): List<TvReelBook> {
    val inProgress =
        home.continueListening
            .filterIsInstance<ContinueListeningItem.Ready>()
            .map { it.book.toReelBook(loaded, home.isOffline) }
    val next =
        (home.slot as? HomeSlot.JustFinished)
            ?.card
            ?.nextBook(home.isOffline)
            ?.takeIf { next -> inProgress.none { next.book.isShownAs(it.book) } }
    val started = listOfNotNull(next) + inProgress
    // In its closing credits a book is no longer in progress, and nor is a story heard before. It stays within
    // reach while the player can go on with it, paused too. A pause in the credits finishes the book, and it is over.
    val inPlayer =
        loaded
            ?.takeIf { !it.isOver && started.none { next -> next.book.isShownAs(it.book) } }
            ?.run {
                TvReelBook(book = book, note = noteOn(book.id, home.isOffline), place = null, durationMs = null)
            }
    return (listOfNotNull(inPlayer) + started).take(MOST_IN_REEL)
}

/**
 * Whether [other] is the same thing to listen to. A book has one place, so each of its cards is that book; a story to
 * start is only itself.
 */
private fun TvBook.isShownAs(other: TvBook): Boolean = id == other.id && (entryId == null || part == other.part)

private fun FinishedCard.nextBook(isOffline: Boolean): TvReelBook? {
    val book = next ?: return null
    val follows = TvNote.NextIn(book.order?.name ?: book.seriesName, finishedTitle = this.book.title)
    return book.toReelBook(note = if (isOffline) TvNote.NeedsConnection else follows)
}

/** Something to begin: first what follows the series they finished, then books that open a series or stand alone. */
private fun newBooks(
    home: HomeUiState.Ready,
    sources: TvHomeSources,
): TvReel? {
    val candidate = (home.slot as? HomeSlot.NothingInProgress)?.candidate?.toReelBook(note = null)
    // A pick leaves once a place in it is saved, which the one in the player may still be waiting for.
    val picks =
        (sources.fresh as? DiscoverBooksUiState.Ready)
            ?.books
            .orEmpty()
            .filterNot { sources.loaded.holds(it.id) }
            .map { it.toReelBook() }
    val books = (listOfNotNull(candidate) + picks).distinctBy { it.book.id }.take(MOST_IN_REEL)
    return TvReel(TvReel.Kind.SomethingNew, books).takeIf { books.isNotEmpty() }
}

/** What the player and the connection make of [bookId], or null when neither has anything to say. */
private fun TvLoadedBook?.noteOn(
    bookId: String,
    isOffline: Boolean,
): TvNote? =
    when {
        this != null && holds(bookId) && isPlaying -> TvNote.NowPlaying
        isOffline -> TvNote.NeedsConnection
        holds(bookId) -> TvNote.Paused
        else -> null
    }

private fun ContinueListeningBook.toReelBook(
    loaded: TvLoadedBook?,
    isOffline: Boolean,
): TvReelBook =
    TvReelBook(
        book =
            TvBook(
                id = bookId,
                title = title,
                authors = authorNames,
                coverPath = coverPath,
                coverHash = coverHash,
                part = part?.run { part.name },
            ),
        note =
            loaded.noteOn(bookId, isOffline)
                ?: if (narratedByAi) TvNote.NarratedByAi else narratorNames?.ifBlank { null }?.let(TvNote::NarratedBy),
        place = TvReelBook.Place(shownProgress, shownRemainingMs),
        durationMs = totalDurationMs,
    )

internal fun NextInSeries.onTelevision() =
    TvBook(
        id = bookId,
        title = title,
        authors = null,
        coverPath = coverPath,
        coverHash = coverHash,
        part = part?.run { name },
        entryId = part?.entryId,
    )

private fun NextInSeries.toReelBook(note: TvNote?): TvReelBook =
    TvReelBook(
        book = onTelevision(),
        note = note,
        place = null,
        durationMs = durationMs,
        comesNext = true,
    )

private fun DiscoverUiBook.toReelBook(): TvReelBook =
    TvReelBook(
        book =
            TvBook(
                id = id,
                title = title,
                authors = authorName,
                coverPath = coverPath,
                coverHash = coverHash,
            ),
        note = null,
        place = null,
        durationMs = durationMs,
    )

private fun RecentlyAddedUiBook.toTvBook() =
    TvBook(
        id = id,
        title = title,
        authors = authorName,
        coverPath = coverPath,
        coverHash = coverHash,
    )

private fun UpNextCard.toTvBook() =
    TvBook(
        inProgress = inProgress,
        id = bookId,
        title = title,
        authors = authorNames,
        coverPath = coverPath,
        coverHash = coverHash,
        part = part?.run { name },
        entryId = part?.entryId,
    )
