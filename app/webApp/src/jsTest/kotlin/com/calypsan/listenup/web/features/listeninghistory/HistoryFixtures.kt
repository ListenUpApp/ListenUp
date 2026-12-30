package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.HistoryDetail
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySitting
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.history.TimelinePoint
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.web.features.nowplaying.UndoableJump
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.DateTimeUnit
import kotlin.js.Date
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The Friday every fixture is seen on. */
internal const val TODAY = "2026-12-18"

internal val LONG_ORBIT = book("b-orbit", "The Long Orbit", "Jess Moore")
internal val SALT_ROAD = book("b-salt", "The Salt Road", "Ada Finch")
internal val GLASS_ORCHARD = book("b-glass", "The Glass Orchard", "Theo Marsh")

internal fun book(
    id: String,
    title: String,
    author: String? = "Jess Moore",
    isHeld: Boolean = false,
): HistoryBook.InLibrary = HistoryBook.InLibrary(id, title, author, coverPath = null, coverHash = null, isHeld = isHeld)

/** The zone every fixture's days are counted in, whatever the browser's own. */
internal const val ZONE = "UTC"

/** The moment [time] ("21:41") on [date] in [ZONE]. */
internal fun at(
    date: String,
    time: String,
): Long = Date("${date}T$time:00Z").getTime().toLong()

/** "12 · 4:02" as a place: chapter and position; or a position alone, in a book without chapters. */
internal fun place(
    chapter: Int?,
    clock: String,
    bookId: String = LONG_ORBIT.bookId,
): HistoryPlace {
    val ms = clock.split(":").fold(0L) { sum, part -> sum * 60 + part.toLong() } * 1_000
    val chapterStart = ((chapter ?: 1) - 1).hours.inWholeMilliseconds
    return HistoryPlace(bookId, chapter, chapter?.let { "Chapter $it" }, inChapterMs = ms, bookMs = chapterStart + ms)
}

@Suppress("LongParameterList")
internal fun sitting(
    key: String,
    book: HistoryBook = LONG_ORBIT,
    start: Long = at("2026-12-15", "21:41"),
    end: Long? = at("2026-12-15", "22:38"),
    listenedMs: Long = 47.minutes.inWholeMilliseconds,
    from: HistoryPlace = place(12, "4:02", book.bookId),
    to: HistoryPlace = place(14, "0:31", book.bookId),
    speed: Float? = null,
    devices: List<String> = [],
    isImported: Boolean = false,
): HistorySitting = HistorySitting(key, book, start, end, listenedMs, from, to, speed, devices, isImported)

internal fun brief(
    key: String,
    book: HistoryBook = LONG_ORBIT,
    start: Long = at("2026-12-15", "20:58"),
    seconds: Int = 14,
): HistorySitting =
    sitting(key, book, start, end = start + seconds * 1_000, listenedMs = seconds.seconds.inWholeMilliseconds)

internal fun day(
    date: String,
    sittings: List<HistorySitting>,
    brief: List<HistorySitting> = [],
): HistoryDay = HistoryDay(date, (sittings + brief).sumOf { it.listenedMs }, sittings, brief)

/** Tuesday evening with The Long Orbit, on the iPad at 1.5×: the sitting the specs open. */
internal val EVENING = sitting("evening", speed = 1.5f, devices = ["iPad"])

/** Today, Tuesday with brief plays, and a day in November. */
internal val FEW_DAYS: List<HistoryDay> =
    [
        day(
            TODAY,
            [
                sitting(
                    "today",
                    start = at(TODAY, "13:12"),
                    end = at(TODAY, "13:35"),
                    listenedMs = 23.minutes.inWholeMilliseconds,
                    from = place(14, "31:31"),
                    to = place(15, "12:40"),
                ),
                sitting(
                    "morning",
                    book = SALT_ROAD,
                    start = at(TODAY, "08:05"),
                    end = at(TODAY, "08:44"),
                    listenedMs = 39.minutes.inWholeMilliseconds,
                    from = place(13, "23:09", SALT_ROAD.bookId),
                    to = place(15, "14:20", SALT_ROAD.bookId),
                ),
            ],
        ),
        day(
            "2026-12-15",
            [EVENING],
            brief = [brief("brief-1"), brief("brief-2", GLASS_ORCHARD, at("2026-12-15", "17:50"), seconds = 21)],
        ),
        day(
            "2026-11-28",
            [
                sitting(
                    "november",
                    book = GLASS_ORCHARD,
                    start = at("2026-11-28", "12:05"),
                    end = null,
                    listenedMs = 76.minutes.inWholeMilliseconds,
                    isImported = true,
                ),
            ],
        ),
    ]

/** [sitting] opened up: started, a pause, a skip, stopped. */
internal fun detailOf(sitting: HistorySitting): HistoryDetail {
    val id = sitting.book.bookId
    val end = sitting.endedAtMs
    return HistoryDetail(
        sitting = sitting,
        timeline =
            [
                TimelinePoint.Started(sitting.from, sitting.startedAtMs),
                TimelinePoint.Paused(
                    place(12, "31:02", id),
                    sitting.startedAtMs + 18.minutes.inWholeMilliseconds,
                    lengthMs = 6.minutes.inWholeMilliseconds,
                ),
                TimelinePoint.Skipped(
                    place(13, "0:00", id),
                    sitting.startedAtMs + 27.minutes.inWholeMilliseconds,
                    from = place(12, "35:32", id),
                ),
                TimelinePoint.Stopped(sitting.to, end),
            ],
    )
}

internal fun readyHistory(
    days: List<HistoryDay> = FEW_DAYS,
    openDay: String? = null,
    opened: HistoryDetail? = null,
    timeZone: String = ZONE,
): ListeningHistoryUiState.Ready =
    ListeningHistoryUiState.Ready(
        today = TODAY,
        timeZone = timeZone,
        days = days,
        totals = ListeningTotals(days.sumOf { it.sittings.size }, days.sumOf { it.listenedMs }),
        openDay = openDay,
        opened = opened,
    )

/** A session over a state that opens and closes sittings as the ViewModel does. */
internal class FakeHistory(
    initial: ListeningHistoryUiState = readyHistory(),
    private val jumps: Flow<UndoableJump> = emptyFlow(),
) {
    val state = MutableStateFlow(initial)
    val played = mutableListOf<HistoryPlace>()

    /** What each page asked for: the book, or null for all; and the day, or null for the top. */
    val asked = mutableListOf<Pair<String?, String?>>()
    var retries = 0
    var closed = 0

    val open: OpenListeningHistory = { bookId, day ->
        asked += bookId to day
        ListeningHistorySession(
            state = state,
            jumps = jumps,
            onRetry = { retries++ },
            onOpenSitting = ::openSitting,
            onCloseSitting = ::closeSitting,
            onPlayFrom = { played += it },
            close = { closed++ },
        )
    }

    fun openSitting(key: String) {
        val ready = state.value as ListeningHistoryUiState.Ready
        val sitting = ready.days.flatMap { it.sittings + it.brief }.first { it.key == key }
        state.value = ready.copy(opened = detailOf(sitting))
    }

    fun closeSitting() {
        state.value = (state.value as ListeningHistoryUiState.Ready).copy(opened = null)
    }
}

fun fixedListeningHistory(state: ListeningHistoryUiState = ListeningHistoryUiState.Loading): OpenListeningHistory =
    FakeHistory(state).open

fun fixedBookListening(totals: ListeningTotals? = null): OpenBookListening =
    { BookListeningSession(MutableStateFlow(totals), close = {}) }

/** [HistoryPage] over [history], with nowhere for its links to go unless a spec asks. */
@Composable
internal fun TestHistoryPage(
    history: FakeHistory = FakeHistory(),
    bookId: String? = null,
    landsOnDay: Boolean = true,
    onOpenHome: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenBook: (String) -> Unit = {},
    onOpenBookHistory: (String) -> Unit = {},
) {
    val state by (history.state as StateFlow<ListeningHistoryUiState>).collectAsState()
    HistoryPage(
        state = state,
        bookId = bookId,
        actions =
            HistoryActions(
                onOpenHome = onOpenHome,
                onOpenLibrary = onOpenLibrary,
                onOpenBook = onOpenBook,
                onOpenBookHistory = onOpenBookHistory,
                onRetry = { history.retries++ },
                onOpenSitting = history::openSitting,
                onCloseSitting = history::closeSitting,
                onPlayFrom = { history.played += it },
            ),
        memory = remember { HistoryListMemory() },
        landsOnDay = landsOnDay,
    )
}

/** [count] days back from today, each with up to [perDay] sittings and now and then brief plays: a long-time listener. */
internal fun longHistory(
    count: Int,
    perDay: Int = 3,
): List<HistoryDay> {
    val books = [LONG_ORBIT, SALT_ROAD, GLASS_ORCHARD]
    val today = LocalDate.parse(TODAY)
    return List(count) { back ->
        val date = today.minus(back, DateTimeUnit.DAY).toString()
        val noon = at(date, "12:00")
        day(
            date,
            sittings =
                List(1 + back * 7 % perDay) { index ->
                    val start = noon - index.hours.inWholeMilliseconds
                    sitting(
                        key = "$date-$index",
                        book = books[(back + index) % books.size],
                        start = start,
                        end = start + 40.minutes.inWholeMilliseconds,
                        listenedMs = 38.minutes.inWholeMilliseconds,
                    )
                },
            brief = if (back % 4 == 3) [brief("$date-brief", start = noon)] else [],
        )
    }
}

/** Waits, frame by frame, until [condition] holds, or fails naming [what]. */
internal suspend fun awaitUntil(
    what: String,
    condition: () -> Boolean,
) {
    try {
        withTimeout(SETTLE_TIMEOUT_MS) { while (!condition()) delay(FRAME_MS) }
    } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("timed out waiting for: $what", timeout)
    }
}

private const val SETTLE_TIMEOUT_MS = 4_000L
private const val FRAME_MS = 16L
