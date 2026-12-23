package com.calypsan.listenup.client.features.listeninghistory

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.HistoryDetail
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySitting
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.history.TimelinePoint
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import java.time.LocalDateTime
import java.time.ZoneId

/** The zone these days are counted in: not the one the tests' device is in, which no time here may be read in. */
internal const val DAYS_ZONE = "Pacific/Auckland"

/** A Thursday. */
internal const val TODAY = "2026-12-17"

internal val longOrbit = book("long-orbit", "The Long Orbit", "Jess Moore")
internal val saltRoad = book("salt-road", "The Salt Road", "Tomas Vale")
internal val firstLight = book("first-light", "The First Light", "Ada Quill")
internal val glassOrchard = book("glass-orchard", "The Glass Orchard", "Mira Lund").copy(isHeld = true)

internal fun book(
    id: String,
    title: String,
    author: String,
) = HistoryBook.InLibrary(
    bookId = id,
    title = title,
    authorName = author,
    // A path of its own, so that no cover is looked up: there is nothing at it, and the drawn cover shows.
    coverPath = "/nowhere/$id.webp",
    coverHash = null,
    isHeld = false,
)

internal fun at(
    date: String,
    time: String,
): Long =
    LocalDateTime
        .parse("${date}T$time")
        .atZone(ZoneId.of(DAYS_ZONE))
        .toInstant()
        .toEpochMilli()

/** [clock] is `m:ss` or `h:mm:ss`. */
internal fun place(
    chapter: Int?,
    clock: String,
    bookId: String = longOrbit.bookId,
): HistoryPlace {
    val ms = clock.split(':').fold(0L) { total, part -> total * 60 + part.toLong() } * 1_000
    return HistoryPlace(bookId, chapter, chapter?.let { "Chapter $it" }, inChapterMs = ms, bookMs = ms)
}

internal fun sitting(
    key: String,
    book: HistoryBook,
    date: String,
    start: String,
    end: String?,
    minutes: Int,
    from: HistoryPlace,
    to: HistoryPlace,
    speed: Float? = null,
    devices: List<String> = [],
    seconds: Int = 0,
) = HistorySitting(
    key = key,
    book = book,
    startedAtMs = at(date, start),
    endedAtMs = end?.let { at(date, it) },
    listenedMs = (minutes * 60 + seconds) * 1_000L,
    from = from,
    to = to,
    speed = speed,
    devices = devices,
    isImported = end == null,
)

internal fun day(
    date: String,
    sittings: List<HistorySitting>,
    brief: List<HistorySitting> = [],
) = HistoryDay(date, listenedMs = (sittings + brief).sumOf { it.listenedMs }, sittings = sittings, brief = brief)

/** The sitting the opened boards show. */
internal val tuesdayEvening =
    sitting(
        "tue-evening",
        longOrbit,
        "2026-12-15",
        "21:41",
        "22:38",
        47,
        place(12, "4:02"),
        place(14, "0:31"),
        speed = 1.5f,
        devices = ["iPad"],
    )

internal val week: List<HistoryDay> =
    [
        day(
            TODAY,
            [
                sitting("thu-1", longOrbit, TODAY, "13:12", "13:35", 23, place(14, "31:31"), place(15, "12:40")),
                sitting("thu-2", saltRoad, TODAY, "08:05", "08:44", 39, place(13, "23:09"), place(15, "14:20")),
            ],
        ),
        day(
            "2026-12-16",
            [sitting("wed-1", longOrbit, "2026-12-16", "22:12", "22:43", 31, place(14, "0:31"), place(14, "31:31"))],
        ),
        day(
            "2026-12-15",
            [
                tuesdayEvening,
                sitting("tue-2", longOrbit, "2026-12-15", "12:31", "12:58", 27, place(11, "8:45"), place(12, "4:02")),
                sitting("tue-3", saltRoad, "2026-12-15", "07:52", "08:24", 32, place(12, "14:52"), place(13, "23:09")),
            ],
        ),
        day(
            "2026-12-14",
            [sitting("mon-1", saltRoad, "2026-12-14", "18:05", "18:40", 35, place(11, "2:03"), place(12, "14:52"))],
        ),
    ]

internal val tuesdayDetail =
    HistoryDetail(
        sitting = tuesdayEvening,
        timeline =
            [
                TimelinePoint.Started(place(12, "4:02"), at("2026-12-15", "21:41")),
                TimelinePoint.Paused(place(12, "31:02"), at("2026-12-15", "21:59"), lengthMs = 6 * 60_000L),
                TimelinePoint.Skipped(place(13, "0:00"), at("2026-12-15", "22:08"), from = place(12, "35:32")),
                TimelinePoint.Paused(place(13, "21:00"), at("2026-12-15", "22:22"), lengthMs = 4 * 60_000L),
                TimelinePoint.Stopped(place(14, "0:31"), at("2026-12-15", "22:38")),
            ],
    )

/** A day with a gone book, a held one and an import, and one with brief plays. */
internal val oddDays: List<HistoryDay> =
    [
        day(
            "2026-12-12",
            [
                sitting("sat-1", longOrbit, "2026-12-12", "22:31", "23:19", 48, place(7, "33:35"), place(9, "12:01")),
                sitting(
                    "sat-2",
                    saltRoad,
                    "2026-12-12",
                    "19:05",
                    "19:47",
                    42,
                    place(null, "1:30:30"),
                    place(null, "2:08:30"),
                    devices = ["iPhone", "iPad"],
                ),
            ],
            brief =
                [
                    brief("brief-1", longOrbit, "20:58", 14),
                    brief("brief-2", firstLight, "17:50", 21),
                    brief("brief-3", saltRoad, "12:10", 8),
                ],
        ),
        day(
            "2026-12-10",
            [
                sitting("thu-long", longOrbit, "2026-12-10", "22:20", "22:44", 24, place(7, "9:35"), place(7, "33:35")),
                sitting(
                    "gone",
                    HistoryBook.Removed("gone"),
                    "2026-12-10",
                    "17:40",
                    "18:14",
                    34,
                    place(null, "0:00"),
                    place(null, "34:00"),
                    speed = 1.5f,
                    devices = ["iPad"],
                ),
                sitting("held", glassOrchard, "2026-12-10", "12:05", "12:23", 18, place(1, "0:00"), place(1, "18:00")),
            ],
        ),
        day(
            "2026-12-09",
            [sitting("import", saltRoad, "2026-12-09", "19:30", null, 64, place(3, "0:00"), place(5, "1:10"))],
        ),
    ]

private fun brief(
    key: String,
    book: HistoryBook,
    start: String,
    seconds: Int,
) = sitting(key, book, "2026-12-12", start, start, 0, place(1, "0:00"), place(1, "0:14"), seconds = seconds)

internal val heldDetail =
    oddDays[1].sittings[2].let {
        HistoryDetail(it, [TimelinePoint.Started(it.from, it.startedAtMs), TimelinePoint.Stopped(it.to, it.endedAtMs)])
    }

/** [count] days in a row up to today, two sittings each: a long history. */
internal fun manyDays(count: Int): List<HistoryDay> =
    List(count) { back ->
        val date = LocalDate.parse(TODAY).minus(back, DateTimeUnit.DAY).toString()
        day(
            date,
            [
                sitting("$date-late", longOrbit, date, "21:30", "22:05", 35, place(1, "0:00"), place(2, "1:45")),
                sitting("$date-early", firstLight, date, "15:05", "15:46", 41, place(21, "18:31"), place(22, "3:10")),
            ],
        )
    }

internal fun ready(
    days: List<HistoryDay> = week,
    openDay: String? = null,
    opened: HistoryDetail? = null,
) = ListeningHistoryUiState.Ready(
    today = TODAY,
    timeZone = DAYS_ZONE,
    days = days,
    totals = ListeningTotals(sittings = days.sumOf { it.sittings.size }, listenedMs = days.sumOf { it.listenedMs }),
    openDay = openDay,
    opened = opened,
)

/** What the screen asked for, in order. */
internal class HistoryCalls {
    val made = mutableListOf<String>()

    val actions =
        ListeningHistoryActions(
            onBack = { made += "back" },
            onOpen = { made += "open $it" },
            onClose = { made += "close" },
            onPlay = { made += "play ${it.chapterNumber ?: "-"} ${it.inChapterMs}" },
            onOpenBookHistory = { made += "book $it" },
            onRetry = { made += "retry" },
            onGoToLibrary = { made += "library" },
        )
}

/** Sets the device's clock to twelve hours, as the boards write their times. */
internal fun useTwelveHourClock() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val _ = Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "12")
}
