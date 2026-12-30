package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.presentation.connection.ConnectionHealthUi
import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.groupedChapters
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.client.presentation.discover.CurrentlyListeningUiSession
import com.calypsan.listenup.client.presentation.discover.CurrentlyListeningUiState
import com.calypsan.listenup.client.presentation.discover.DiscoverBooksUiState
import com.calypsan.listenup.client.presentation.discover.DiscoverUiBook
import com.calypsan.listenup.client.presentation.discover.RecentlyAddedUiBook
import com.calypsan.listenup.client.presentation.discover.RecentlyAddedUiState
import com.calypsan.listenup.client.presentation.home.HomeUiState

internal fun freshBook(id: String) =
    DiscoverUiBook(
        id = id,
        title = "Fresh $id",
        authorName = "F. Author",
        coverPath = "/tmp/cover-$id.webp",
        coverHash = null,
        seriesName = null,
        sequenceLabel = null,
        durationMs = 26_580_000L,
    )

internal fun recentBook(id: String) =
    RecentlyAddedUiBook(
        id = id,
        title = "Recent $id",
        authorName = "R. Author",
        coverPath = "/tmp/cover-$id.webp",
        coverHash = null,
        createdAt = 0L,
    )

internal fun listener(
    name: String,
    bookId: String,
) = CurrentlyListeningUiSession(
    sessionId = "session-$name",
    userId = "user-$name",
    bookId = bookId,
    bookTitle = "Book $bookId",
    authorName = null,
    coverPath = "/tmp/cover-$bookId.webp",
    coverHash = null,
    displayName = name,
    lastActiveAt = 0L,
    isLive = true,
)

internal fun others(vararg sessions: CurrentlyListeningUiSession) =
    CurrentlyListeningUiState.Ready(sessions = sessions.toList(), observedAtMs = 0L, isStale = false)

internal fun sources(
    home: HomeUiState,
    fresh: DiscoverBooksUiState = DiscoverBooksUiState.Ready([]),
    recent: RecentlyAddedUiState = RecentlyAddedUiState.Ready([]),
    others: CurrentlyListeningUiState = others(),
    loaded: TvLoadedBook? = null,
) = TvHomeSources(home = home, fresh = fresh, recent = recent, others = others, loaded = loaded)

private const val TRACK_MS = 1_200_000L

internal fun track(
    id: String,
    title: String,
    partTitle: String? = null,
    durationMs: Long = TRACK_MS,
) = Chapter(id = id, title = title, duration = durationMs, startTime = 0L, partTitle = partTitle)

/** [tracks] one after another as the book's page on a television lists them, by way of the shared outline. */
internal fun televisionChapters(
    tracks: List<Chapter>,
    currentIndex: Int?,
): List<TvBookChapter> {
    var startMs = 0L
    val chapters = tracks.map { each -> each.copy(startTime = startMs).also { startMs += it.duration } }
    return BookDetailUiState
        .Ready(
            book =
                BookDetail(
                    id = BookId("orbit"),
                    libraryId = LibraryId("lib"),
                    folderId = FolderId("folder"),
                    title = "The Long Orbit",
                    authors = [],
                    narrators = [],
                    duration = startMs,
                    coverPath = null,
                    addedAt = Timestamp(0L),
                    updatedAt = Timestamp(0L),
                ),
            chapters =
                chapters.mapIndexed { index, chapter ->
                    ChapterUiModel(
                        id = chapter.id,
                        title = chapter.title,
                        duration = "",
                        imageUrl = null,
                        isCurrent = index == currentIndex,
                        startMs = chapter.startTime,
                        durationMs = chapter.duration,
                    )
                },
            groupedChapters = chapters.groupedChapters(currentIndex),
        ).onTelevision(SeriesDetailUiState.Loading)
        .chapters
}

/** A part whose opening track is its heading, and one whose first chapter has a name of its own. */
internal val foldedTracks =
    [
        track("credits", "Opening Credits", durationMs = 60_000L),
        track("one", "Part One: The Harbour", partTitle = "Part One: The Harbour", durationMs = 60_000L),
        track("boat", "A Borrowed Boat"),
        track("lamp", "Lamplight", partTitle = "Part Two: The Crossing"),
        track("salt", "Salt and Iron"),
    ]

internal fun foldedChapters(currentIndex: Int?): List<TvBookChapter> = televisionChapters(foldedTracks, currentIndex)

/** [page] as it stands for somebody whose session has ended, or as it is when [isSignedOut] is false. */
@Composable
internal fun WithSession(
    isSignedOut: Boolean,
    onSignIn: () -> Unit,
    page: @Composable () -> Unit,
) = UnderTvBanner(
    state = if (isSignedOut) ConnectionHealthUi.SessionExpired else ConnectionHealthUi.Hidden,
    isCovered = false,
    onSignIn = onSignIn,
    onDismiss = {},
    page = page,
)
