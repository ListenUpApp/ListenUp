package com.calypsan.listenup.client.features.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.DayBucket
import com.calypsan.listenup.client.domain.GenreShare
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.NextInOrder
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.domain.model.ScanProgressState
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.ShelfCover
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.features.shell.components.AppHeaderSlot
import com.calypsan.listenup.client.presentation.home.AlsoFinished
import com.calypsan.listenup.client.presentation.home.FinishedBook
import com.calypsan.listenup.client.presentation.home.FinishedCard
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.home.HomeStatsUiState
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.client.presentation.home.TimeOfDay
import com.calypsan.listenup.core.ShelfId

// Covers carry a local path so the host tests never reach Koin for a server URL (BookCoverImage's slow path).

/** A Home in its Ready state, every constructor argument named. */
internal fun homeReady(
    slot: HomeSlot,
    continueListening: List<ContinueListeningItem>,
    shelves: List<Shelf> = [],
    connectivity: HomeConnectivity = HomeConnectivity.Online,
    isLibraryArriving: Boolean = false,
    continueListeningError: AppError? = null,
    scanProgress: ScanProgressState? = null,
    upNext: List<UpNextCard> = [],
) = HomeUiState.Ready(
    myShelves = shelves,
    isSyncing = false,
    isBuildingInitialLibrary = false,
    isLibraryArriving = isLibraryArriving,
    scanProgress = scanProgress,
    timeOfDay = TimeOfDay.Evening,
    firstName = "Simon",
    slot = slot,
    continueListening = continueListening,
    upNext = upNext,
    connectivity = connectivity,
    continueListeningError = continueListeningError,
)

private fun book(
    id: String,
    title: String,
    lastPlayedAtMs: Long = 0L,
) = ContinueListeningBook(
    bookId = id,
    title = title,
    authorNames = "A. Writer",
    narratorNames = "N. Reader",
    coverPath = "/tmp/cover-$id.webp",
    currentPositionMs = 8_310_000L, // 11.0% of the book, 18h 40m left
    totalDurationMs = 75_510_000L,
    lastPlayedAtMs = lastPlayedAtMs,
    isDownloaded = false,
)

/** A ready Continue listening card: author, narrators, 11% through. */
internal fun readyItem(
    id: String,
    title: String = "Book $id",
) = ContinueListeningItem.Ready(bookId = id, book = book(id, title))

/** "Up next · 8 of 12": the next book in a reading order the reader follows, named after [orderId] unless told. */
internal fun upNextCard(
    orderId: String = "ultimate",
    orderName: String = "Ultimate Read Order",
    title: String = "The Alloy of Law",
    number: Int = 8,
    isDownloaded: Boolean = true,
    story: String? = null,
    percent: Int? = null,
) = UpNextCard(
    orderId = orderId,
    orderName = orderName,
    number = number,
    total = 12,
    seriesId = "cosmere",
    bookId = "next-in-$orderId",
    title = title,
    authorNames = "Brandon Sanderson",
    narratorNames = "Michael Kramer",
    coverPath = "/tmp/cover-$orderId.webp",
    coverHash = null,
    isDownloaded = isDownloaded,
    part = story?.let { BookPart(entryId = "entry-of-$orderId", name = it) },
    inProgress =
        percent?.let { heard ->
            BookPartInProgress(
                BookPart(entryId = "entry-of-$orderId", name = story ?: title),
                heard,
                remainingMs = 5_940_000L,
            )
        },
)

/** A week with a live 5-day streak, a 12-day best and three genres. */
internal fun weekWithStreak() =
    HomeStatsUiState.Data(
        totalSecondsThisWeek = 29_520L,
        currentStreakDays = 5,
        longestStreakDays = 12,
        // Today is a Wednesday (ISO 3); each earlier bucket steps back a weekday.
        dailyBuckets =
            [4_800L, 5_520L, 0L, 1_500L, 6_000L, 7_500L, 4_200L].mapIndexed {
                i,
                s,
                ->
                DayBucket(i, s, date = "2026-12-${16 - i}")
            },
        topGenres =
            [
                GenreShare("Fantasy", 6_000L),
                GenreShare("History", 4_000L),
                GenreShare("Mystery", 2_000L),
            ],
    )

/** "Shelf 1" … "Shelf 4", one cover each. */
internal fun fourShelves() =
    (1..4).map { n ->
        Shelf(
            id = ShelfId("s$n"),
            name = "Shelf $n",
            description = null,
            isPrivate = false,
            ownerId = "me",
            ownerDisplayName = "Simon",
            bookCount = 3,
            totalDurationSeconds = 36_000L,
            createdAtMs = 0L,
            updatedAtMs = 0L,
            covers = [ShelfCover("c$n", coverPath = "/tmp/cover-c$n.webp", coverHash = "h$n")],
        )
    }

/** The shell header's geometry (AppHeader.kt): 8dp top, the greeting beside three 48dp actions. */
internal val testAppHeader: AppHeaderSlot = { leading ->
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.screenMargin, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(end = 8.dp)) { leading() }
        Spacer(Modifier.size(width = 144.dp, height = 48.dp))
    }
}

/** One hour and one day, in milliseconds. */
internal const val HOUR = 3_600_000L
internal const val DAY = 24 * HOUR

/** The board's "now": 2025-10-10 12:00 UTC. */
internal const val BOARD_NOW = 1_760_097_600_000L

/** The next book in a series: "Words of Radiance", Stormlight Archive Book 2, 48h 15m. */
internal fun nextBook(
    id: String = "wor",
    title: String = "Words of Radiance",
    sequenceLabel: String? = "2",
    order: NextInOrder? = null,
    story: String? = null,
) = NextInSeries(
    bookId = id,
    title = title,
    coverPath = "/tmp/cover-$id.webp",
    coverHash = null,
    narratorNames = "Michael Kramer & Kate Reading",
    seriesName = "Stormlight Archive",
    sequenceLabel = sequenceLabel,
    durationMs = 173_700_000L,
    order = order,
    part = story?.let { BookPart(entryId = "entry-in-$id", name = it) },
)

/** The next in "Ultimate Read Order" is one story of a collection: "The Ferryman's Bell", from Low Water. */
internal fun storyAsNext(
    id: String = "low-water",
    story: String = "The Ferryman's Bell",
) = nextBook(id = id, title = "Low Water", order = NextInOrder("Ultimate Read Order", 6), story = story)

/** The just-finished kind: "The Way of Kings", 45h 30m, finished an hour before [BOARD_NOW]. */
internal fun finishedSlot(
    id: String = "wok",
    next: NextInSeries? = nextBook(),
    names: List<String> = ["Maya", "Tom"],
    more: Int = 0,
    halfStars: Int? = null,
    startedAtMs: Long? = BOARD_NOW - 34 * DAY,
    finishedAtMs: Long = BOARD_NOW - HOUR,
) = HomeSlot.JustFinished(
    FinishedCard(
        book =
            FinishedBook(
                bookId = id,
                title = "The Way of Kings",
                authorNames = "Brandon Sanderson",
                coverPath = "/tmp/cover-$id.webp",
                coverHash = null,
                durationMs = 163_800_000L,
            ),
        startedAtMs = startedAtMs,
        finishedAtMs = finishedAtMs,
        yourHalfStars = halfStars,
        next = next,
        alsoFinished = AlsoFinished(names = names, othersCount = more),
    ),
)

/** Nothing in progress, with or without a series candidate. */
internal fun nothingSlot(candidate: NextInSeries? = nextBook()) = HomeSlot.NothingInProgress(candidate)

/** A new listener, with [covers] of the newest books. */
internal fun welcomeSlot(covers: Int = 4) =
    HomeSlot.NewListener(
        covers = (1..covers).map { n -> ShelfCover("new$n", coverPath = "/tmp/cover-new$n.webp", coverHash = null) },
    )
