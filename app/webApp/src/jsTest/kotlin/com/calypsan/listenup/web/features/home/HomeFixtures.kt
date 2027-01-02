package com.calypsan.listenup.web.features.home

import com.calypsan.listenup.api.error.AppError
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
import com.calypsan.listenup.client.presentation.home.AlsoFinished
import com.calypsan.listenup.client.presentation.home.FinishedBook
import com.calypsan.listenup.client.presentation.home.FinishedCard
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.home.HomeStatsUiState
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.client.presentation.home.TimeOfDay
import com.calypsan.listenup.core.ShelfId

private const val HOUR_MS = 3_600_000L

/** One hydrated Continue Listening slot, roughly half finished by default. */
internal fun continuing(
    id: String,
    title: String,
    progress: Float = 0.5f,
    totalHours: Long = 10,
    narrators: String? = null,
    part: BookPartInProgress? = null,
): ContinueListeningItem.Ready =
    ContinueListeningItem.Ready(
        bookId = id,
        book =
            ContinueListeningBook(
                bookId = id,
                title = title,
                authorNames = "A. Writer",
                coverPath = null,
                coverHash = null,
                currentPositionMs = (totalHours * HOUR_MS * progress).toLong(),
                totalDurationMs = totalHours * HOUR_MS,
                narratorNames = narrators,
                lastPlayedAtMs = 1_704_067_200_000L,
                isDownloaded = false,
                part = part,
            ),
    )

/** A Home state that is loaded and quiet — nothing syncing, nothing scanning. */
internal fun readyHome(
    myShelves: List<Shelf> = [],
    isSyncing: Boolean = false,
    isBuildingInitialLibrary: Boolean = false,
    isLibraryArriving: Boolean = isBuildingInitialLibrary,
    scanProgress: ScanProgressState? = null,
    slot: HomeSlot = HomeSlot.Absent,
    connectivity: HomeConnectivity = HomeConnectivity.Online,
    continueListeningError: AppError? = null,
    timeOfDay: TimeOfDay = TimeOfDay.Afternoon,
    firstName: String? = "Simon",
    continueListening: List<ContinueListeningItem> = [],
    upNext: List<UpNextCard> = [],
): HomeUiState.Ready =
    HomeUiState.Ready(
        myShelves = myShelves,
        isSyncing = isSyncing,
        isBuildingInitialLibrary = isBuildingInitialLibrary,
        isLibraryArriving = isLibraryArriving,
        scanProgress = scanProgress,
        timeOfDay = timeOfDay,
        firstName = firstName,
        slot = slot,
        continueListening = continueListening,
        upNext = upNext,
        connectivity = connectivity,
        continueListeningError = continueListeningError,
    )

/** The next book in a reading order: "The Alloy of Law", 8 of 12 in Ultimate Read Order. */
internal fun upNextCard(
    bookId: String = "alloy",
    title: String = "The Alloy of Law",
    orderName: String = "Ultimate Read Order",
    number: Int = 8,
    total: Int = 12,
    part: BookPart? = null,
    inProgress: BookPartInProgress? = null,
): UpNextCard =
    UpNextCard(
        orderId = "order-$bookId",
        orderName = orderName,
        number = number,
        total = total,
        seriesId = "cosmere",
        bookId = bookId,
        title = title,
        authorNames = "Brandon Sanderson",
        narratorNames = "Michael Kramer",
        coverPath = null,
        coverHash = null,
        isDownloaded = false,
        part = part,
        inProgress = inProgress,
    )

/** A shelf with enough shape for Home to render a card for it. */
internal fun shelf(
    name: String,
    books: Int = 12,
    seconds: Long = 0L,
    isPrivate: Boolean = false,
    covers: List<ShelfCover> = [],
): Shelf =
    Shelf(
        id = ShelfId("shelf-$name"),
        name = name,
        description = null,
        isPrivate = isPrivate,
        ownerId = "user-1",
        ownerDisplayName = "Simon",
        bookCount = books,
        totalDurationSeconds = seconds,
        createdAtMs = 0,
        updatedAtMs = 0,
        covers = covers,
    )

/**
 * Seven day buckets, today first — the order the repository emits, NOT the order they are drawn.
 * [todaySeconds] is deliberately the smallest value so a spec can tell which bar is today by its
 * height as well as by its class. Today is a Wednesday (ISO 3); each earlier bucket steps back a weekday.
 */
internal fun weekStats(
    todaySeconds: Long = 60,
    peakSeconds: Long = 3_600,
    currentStreakDays: Int = 5,
    longestStreakDays: Int = 14,
    topGenres: List<GenreShare> = [],
): HomeStatsUiState.Data =
    HomeStatsUiState.Data(
        totalSecondsThisWeek = todaySeconds + peakSeconds,
        currentStreakDays = currentStreakDays,
        longestStreakDays = longestStreakDays,
        dailyBuckets =
            [DayBucket(0, todaySeconds, date = "2026-12-16"), DayBucket(1, peakSeconds, date = "2026-12-15")] +
                (2..6).map { DayBucket(it, 0, date = "2026-12-${16 - it}") },
        topGenres = topGenres,
    )

/** A live scan, mid-analysis. */
internal fun scanning(
    books: Int = 40,
    booksTotal: Int = 100,
): ScanProgressState =
    ScanProgressState(
        phase = "analyzing",
        current = books,
        total = booksTotal,
        added = 3,
        updated = 1,
        removed = 0,
        books = books,
        booksTotal = booksTotal,
    )

/** The board's "now": 2025-10-10 12:00 UTC. */
internal const val BOARD_NOW = 1_760_097_600_000L

/** One day, in milliseconds. */
internal const val DAY_MS = 24 * HOUR_MS

/** The next book in a series: "Words of Radiance", Stormlight Archive Book 2, 48h 15m. */
internal fun nextBook(
    id: String = "wor",
    sequenceLabel: String? = "2",
    order: NextInOrder? = null,
): NextInSeries =
    NextInSeries(
        bookId = id,
        title = "Words of Radiance",
        coverPath = null,
        coverHash = null,
        narratorNames = "Michael Kramer & Kate Reading",
        seriesName = "Stormlight Archive",
        sequenceLabel = sequenceLabel,
        durationMs = 173_700_000L,
        order = order,
    )

/** The next in a reading order is a story of a collection: "The Ferry", from "Winter Tales", 6h 17m of it. */
internal fun nextStory(name: String = "The Ferry"): NextInSeries =
    NextInSeries(
        bookId = "winter",
        title = "Winter Tales",
        coverPath = null,
        coverHash = null,
        narratorNames = "Ada Finch",
        seriesName = "Tales of the Year",
        sequenceLabel = "1",
        durationMs = 22_620_000L,
        order = NextInOrder("Winter, in order", number = 5),
        part = BookPart("ferry", name),
    )

/** The just-finished kind: "The Way of Kings", 45h 30m, finished an hour before [BOARD_NOW]. */
internal fun finishedSlot(
    next: NextInSeries? = nextBook(),
    names: List<String> = ["Maya", "Tom"],
    more: Int = 0,
    startedAtMs: Long? = BOARD_NOW - 34 * DAY_MS,
): HomeSlot.JustFinished =
    HomeSlot.JustFinished(
        FinishedCard(
            book =
                FinishedBook(
                    bookId = "wok",
                    title = "The Way of Kings",
                    authorNames = "Brandon Sanderson",
                    coverPath = null,
                    coverHash = null,
                    durationMs = 163_800_000L,
                ),
            startedAtMs = startedAtMs,
            finishedAtMs = BOARD_NOW - HOUR_MS,
            yourHalfStars = null,
            next = next,
            alsoFinished = AlsoFinished(names = names, othersCount = more),
        ),
    )

/** Nothing in progress, with or without a series candidate. */
internal fun nothingSlot(candidate: NextInSeries? = nextBook()): HomeSlot.NothingInProgress =
    HomeSlot.NothingInProgress(candidate)

/** A new listener, with [covers] of the newest books. */
internal fun welcomeSlot(covers: Int = 4): HomeSlot.NewListener =
    HomeSlot.NewListener(covers = (1..covers).map { ShelfCover("new$it", coverPath = null, coverHash = null) })

/** Builds a [HomeActions] with no-op defaults so specs override only the callbacks they assert. */
@Suppress("LongParameterList")
internal fun homeActions(
    onOpenBook: (String) -> Unit = {},
    onPlayWholeBook: (String) -> Unit = {},
    onPlayPart: (String) -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenDiscover: () -> Unit = {},
    onOpenShelf: (String) -> Unit = {},
    onCreateShelf: () -> Unit = {},
    onRetry: () -> Unit = {},
    onRetryStats: () -> Unit = {},
    onOpenReaders: (String) -> Unit = {},
    onDismissFinished: (String) -> Unit = {},
    onRateFinished: (String, Int) -> Unit = { _, _ -> },
    onRetryConnection: () -> Unit = {},
    onOpenInProgress: () -> Unit = {},
    onOpenLeaderboard: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenDay: (String) -> Unit = {},
    onSeeAllShelves: () -> Unit = {},
): HomeActions =
    HomeActions(
        onOpenBook = onOpenBook,
        onPlayWholeBook = onPlayWholeBook,
        onPlayPart = onPlayPart,
        onOpenLibrary = onOpenLibrary,
        onOpenDiscover = onOpenDiscover,
        onOpenShelf = onOpenShelf,
        onCreateShelf = onCreateShelf,
        onRetry = onRetry,
        onRetryStats = onRetryStats,
        onOpenReaders = onOpenReaders,
        onDismissFinished = onDismissFinished,
        onRateFinished = onRateFinished,
        onRetryConnection = onRetryConnection,
        onOpenInProgress = onOpenInProgress,
        onOpenLeaderboard = onOpenLeaderboard,
        onOpenHistory = onOpenHistory,
        onOpenDay = onOpenDay,
        onSeeAllShelves = onSeeAllShelves,
    )
