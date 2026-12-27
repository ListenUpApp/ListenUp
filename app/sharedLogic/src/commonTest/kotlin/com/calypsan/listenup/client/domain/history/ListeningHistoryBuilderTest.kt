package com.calypsan.listenup.client.domain.history

import com.calypsan.listenup.api.dto.activity.ListenSpan
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext

private const val MIN = 60_000L
private const val ORBIT = "orbit"
private const val ROAD = "road"

private val NEW_YORK = TimeZoneContext.System.get("America/New_York")
private val PHONE = DeviceInfo(platform = "Android", deviceName = "Pixel 9")

class ListeningHistoryBuilderTest :
    FunSpec({
        context("days") {
            test("newest day first, and newest sitting first in it") {
                val history =
                    historyOf(
                        [
                            span("mon", "2026-12-14T20:00:00Z", minutes = 30),
                            span("tue early", "2026-12-15T09:00:00Z", minutes = 10),
                            span("tue late", "2026-12-15T21:00:00Z", minutes = 20),
                        ],
                    )

                history.days.map { it.date } shouldBe ["2026-12-15", "2026-12-14"]
                history.days
                    .first()
                    .sittings
                    .map { it.key } shouldBe ["tue late", "tue early"]
                history.days.map { it.listenedMs } shouldBe [30 * MIN, 30 * MIN]
            }

            test("a sitting that crosses midnight belongs, whole, to the day it began") {
                val history =
                    historyOf(
                        [
                            span("before", "2026-12-18T23:30:00Z", minutes = 25),
                            span("after", "2026-12-19T00:05:00Z", minutes = 40),
                        ],
                    )

                history.days.single().date shouldBe "2026-12-18"
                history.days.single().listenedMs shouldBe 65 * MIN
            }

            test("days are counted in the listener's zone") {
                val late = [span("late", "2026-12-19T04:30:00Z", minutes = 30)]

                historyOf(late).days.single().date shouldBe "2026-12-19"
                historyOf(late, zone = NEW_YORK).days.single().date shouldBe "2026-12-18"
            }

            test("both clock changes keep each evening on its own day") {
                val spans =
                    [
                        // 23:30 on the evening before the clocks go forward, and on the day they went back.
                        span("spring", "2026-03-08T04:30:00Z", minutes = 20),
                        span("autumn", "2026-11-02T04:30:00Z", minutes = 20),
                    ]

                historyOf(spans, zone = NEW_YORK).days.map { it.date } shouldBe ["2026-11-01", "2026-03-07"]
            }

            test("two books playing at the same moment count once in the day") {
                val history =
                    historyOf(
                        [
                            span("orbit", "2026-12-15T09:00:00Z", minutes = 30),
                            span("road", "2026-12-15T09:00:00Z", minutes = 30, book = ROAD),
                        ],
                    )

                history.days.single().listenedMs shouldBe 30 * MIN
                history.totals shouldBe ListeningTotals(sittings = 2, listenedMs = 30 * MIN)
            }

            test("the days add up to the total when two books overlap across midnight") {
                val history =
                    historyOf(
                        [
                            span("orbit", "2026-12-18T23:50:00Z", minutes = 40),
                            span("road", "2026-12-19T00:05:00Z", minutes = 20, book = ROAD),
                        ],
                    )

                history.totals.listenedMs shouldBe 40 * MIN
                history.days.map { it.date to it.listenedMs } shouldBe
                    ["2026-12-19" to 20 * MIN, "2026-12-18" to 20 * MIN]
            }
        }

        context("sittings") {
            test("two devices at once are one sitting, counted once") {
                val history =
                    historyOf(
                        [
                            span("phone", "2026-12-15T09:00:00Z", minutes = 30, device = "Pixel 9"),
                            span("tablet", "2026-12-15T09:10:00Z", minutes = 30, device = "iPad"),
                        ],
                    )

                val sitting =
                    history.days
                        .single()
                        .sittings
                        .single()
                sitting.listenedMs shouldBe 40 * MIN
                sitting.devices shouldBe ["Pixel 9", "iPad"]
                history
                    .detailOf("phone")
                    .shouldNotBeNull()
                    .timeline
                    .map { it::class } shouldBe
                    [TimelinePoint.Started::class, TimelinePoint.Stopped::class]
            }

            test("a play of under a minute is brief, but its time counts") {
                val day =
                    historyOf(
                        [
                            span("real", "2026-12-15T09:00:00Z", minutes = 1),
                            span("brief", "2026-12-15T14:00:00Z", seconds = 59),
                        ],
                    ).days.single()

                day.sittings.map { it.key } shouldBe ["real"]
                day.brief.map { it.key } shouldBe ["brief"]
                day.listenedMs shouldBe MIN + 59_000L
            }

            test("a span that ends before it began counts nothing") {
                val history = historyOf([span("bad clock", "2026-12-15T09:00:00Z", minutes = -20)])

                history.days
                    .single()
                    .brief
                    .single()
                    .listenedMs shouldBe 0L
                history.totals shouldBe ListeningTotals(sittings = 0, listenedMs = 0L)
            }

            test("the speed is the one most of the time was heard at, and is not shown at 1×") {
                val mostlyFast =
                    [
                        span("a", "2026-12-15T09:00:00Z", minutes = 10),
                        span("b", "2026-12-15T09:10:00Z", minutes = 15, speed = 1.5f),
                    ]
                val mostlyNormal = [mostlyFast[0], span("b", "2026-12-15T09:10:00Z", minutes = 5, speed = 1.5f)]

                historyOf(mostlyFast)
                    .days
                    .single()
                    .sittings
                    .single()
                    .speed shouldBe 1.5f
                historyOf(mostlyNormal)
                    .days
                    .single()
                    .sittings
                    .single()
                    .speed
                    .shouldBeNull()
            }

            test("the device is named only when some of it was heard on another one") {
                fun devices(vararg labels: String?) =
                    historyOf(labels.mapIndexed { i, label -> span("s$i", "2026-12-15T09:${i}0:00Z", minutes = 9, device = label) })
                        .days
                        .single()
                        .sittings
                        .single()
                        .devices

                devices("Pixel 9", null).shouldBeEmpty()
                devices(null).shouldBeEmpty()
                devices("iPad") shouldBe ["iPad"]
                devices("iPhone", "iPad", "iPhone") shouldBe ["iPhone", "iPad"]
            }
        }

        context("books") {
            test("a book that is gone keeps its sitting, without a title") {
                val history = historyOf([span("s", "2026-12-15T09:00:00Z", minutes = 9, book = "gone")])

                val sitting =
                    history.days
                        .single()
                        .sittings
                        .single()
                sitting.book shouldBe HistoryBook.Removed("gone")
                sitting.from.chapterNumber.shouldBeNull()
                history.days.single().listenedMs shouldBe 9 * MIN
            }

            test("a held book keeps its title and says it is held") {
                val held = libraryBook(ORBIT).copy(isHeld = true)

                historyOf([span("s", "2026-12-15T09:00:00Z", minutes = 9)], books = [held])
                    .days
                    .single()
                    .sittings
                    .single()
                    .book shouldBe held
            }
        }

        context("places") {
            test("a place is its chapter and how far into it; a boundary belongs to the chapter that starts there") {
                val sitting =
                    historyOf([span("s", "2026-12-15T09:00:00Z", minutes = 9, from = 11 * MIN, to = 20 * MIN)])
                        .days
                        .single()
                        .sittings
                        .single()

                sitting.from shouldBe HistoryPlace(ORBIT, chapterNumber = 2, chapterTitle = "Two", inChapterMs = MIN, bookMs = 11 * MIN)
                sitting.to shouldBe HistoryPlace(ORBIT, chapterNumber = 3, chapterTitle = "Three", inChapterMs = 0L, bookMs = 20 * MIN)
            }

            test("a chapter shown as its part's header is told by its name alone, and is not counted") {
                val marked = CHAPTERS.mapIndexed { i, chapter -> if (i == 1) chapter.copy(partTitle = "TWO") else chapter }
                val places = BookPlaces(mapOf(ORBIT to marked))

                places.placeIn(ORBIT, 11 * MIN) shouldBe HistoryPlace(ORBIT, null, "Two", MIN, 11 * MIN)
                places.placeIn(ORBIT, 21 * MIN) shouldBe HistoryPlace(ORBIT, 2, "Three", MIN, 21 * MIN)
            }

            test("a book without chapters, and a place before the first one, are told by the book's own time") {
                val places = BookPlaces(mapOf(ROAD to [Chapter(id = "", title = "One", duration = 0L, startTime = 5 * MIN)]))

                places.placeIn("no chapters", 7 * MIN) shouldBe HistoryPlace("no chapters", null, null, 7 * MIN, 7 * MIN)
                places.placeIn(ROAD, 2 * MIN) shouldBe HistoryPlace(ROAD, null, null, 2 * MIN, 2 * MIN)
            }
        }

        context("the timeline") {
            test("pauses and skips of a minute or more, with the place and the time each began") {
                val timeline =
                    timeline(
                        span("a", "2026-12-15T21:41:00Z", minutes = 6, from = 0L),
                        // A 6 minute pause, going on from the same place.
                        span("b", "2026-12-15T21:53:00Z", minutes = 3, from = 6 * MIN),
                        // A skip with no pause.
                        span("c", "2026-12-15T21:56:00Z", minutes = 2, from = 20 * MIN),
                    )

                timeline shouldBe
                    [
                        TimelinePoint.Started(place(0L), at("2026-12-15T21:41:00Z")),
                        TimelinePoint.Paused(place(6 * MIN), at("2026-12-15T21:47:00Z"), lengthMs = 6 * MIN),
                        TimelinePoint.Skipped(place(20 * MIN), at("2026-12-15T21:56:00Z"), from = place(9 * MIN)),
                        TimelinePoint.Stopped(place(22 * MIN), at("2026-12-15T21:58:00Z")),
                    ]
            }

            test("a pause and a skip can happen at once") {
                timeline(
                    span("a", "2026-12-15T21:00:00Z", minutes = 5, from = 0L),
                    span("b", "2026-12-15T21:10:00Z", minutes = 5, from = 20 * MIN),
                ).map { it::class } shouldBe
                    [
                        TimelinePoint.Started::class,
                        TimelinePoint.Paused::class,
                        TimelinePoint.Skipped::class,
                        TimelinePoint.Stopped::class,
                    ]
            }

            test("shorter ones, like auto-rewind after a short pause, are not shown") {
                timeline(
                    span("a", "2026-12-15T21:00:00Z", minutes = 5, from = 10 * MIN),
                    span("b", "2026-12-15T21:05:59Z", minutes = 5, from = 14 * MIN + 30_000L),
                ).map { it::class } shouldBe [TimelinePoint.Started::class, TimelinePoint.Stopped::class]
            }

            test("no sitting holds an unknown span") {
                historyOf([span("a", "2026-12-15T21:00:00Z", minutes = 5)]).detailOf("other").shouldBeNull()
            }

            test("late sync that puts an earlier span in a sitting leaves it findable by the span it was opened with") {
                val opened = span("opened", "2026-12-15T21:30:00Z", minutes = 5)
                val late = span("late", "2026-12-15T21:00:00Z", minutes = 5)

                historyOf([opened, late])
                    .detailOf("opened")
                    .shouldNotBeNull()
                    .sitting.key shouldBe "late"
            }
        }

        context("listening imported from Audiobookshelf") {
            test("has only a start time, and says it is imported rather than naming a device") {
                val history = historyOf([span("abs:1", "2026-12-15T19:30:00Z", minutes = 45, device = "ExoPlayer")])

                val sitting =
                    history.days
                        .single()
                        .sittings
                        .single()
                sitting.isImported shouldBe true
                sitting.endedAtMs.shouldBeNull()
                sitting.devices.shouldBeEmpty()
                sitting.listenedMs shouldBe 45 * MIN
                history
                    .detailOf("abs:1")
                    .shouldNotBeNull()
                    .timeline
                    .last()
                    .atMs
                    .shouldBeNull()
            }

            test("never joins a sitting of this app's own") {
                historyOf(
                    [
                        span("abs:1", "2026-12-15T19:30:00Z", minutes = 45),
                        span("own", "2026-12-15T20:20:00Z", minutes = 10),
                    ],
                ).days.single().sittings.map { it.key } shouldBe ["own", "abs:1"]
            }
        }

        test("one book's totals are the same rule: real listens counted, brief ones only in the time") {
            listeningTotals(
                [
                    span("a", "2026-12-15T09:00:00Z", minutes = 30),
                    span("b", "2026-12-16T09:00:00Z", minutes = 20),
                    span("brief", "2026-12-17T09:00:00Z", seconds = 30),
                ],
            ) shouldBe ListeningTotals(sittings = 2, listenedMs = 50 * MIN + 30_000L)
        }
    })

private val CHAPTERS =
    ["One" to 0L, "Two" to 10 * MIN, "Three" to 20 * MIN].map { [title, start] ->
        Chapter(id = title, title = title, duration = 10 * MIN, startTime = start)
    }

private val PLACES = BookPlaces(mapOf(ORBIT to CHAPTERS))

private fun libraryBook(id: String) =
    HistoryBook.InLibrary(id, title = id, authorName = "Jess Moore", coverPath = null, coverHash = null, isHeld = false)

private fun historyOf(
    spans: List<HistorySpan>,
    zone: TimeZone = TimeZone.UTC,
    books: List<HistoryBook.InLibrary> = [libraryBook(ORBIT), libraryBook(ROAD)],
) = buildListeningHistory(
    spans = spans,
    books = books.associateBy { it.bookId },
    places = PLACES,
    thisDevice = PHONE,
    zone = zone,
    today = "2026-12-19",
)

private fun timeline(vararg spans: HistorySpan) = historyOf(spans.toList()).detailOf(spans.first().id).shouldNotBeNull().timeline

private fun place(bookMs: Long) = PLACES.placeIn(ORBIT, bookMs)

private fun at(instant: String) = Instant.parse(instant).toEpochMilliseconds()

private fun span(
    id: String,
    startedAt: String,
    minutes: Int = 0,
    seconds: Int = 0,
    book: String = ORBIT,
    from: Long = 0L,
    to: Long = from + minutes.minutes.inWholeMilliseconds,
    speed: Float = 1f,
    device: String? = "Pixel 9",
): HistorySpan {
    val start = at(startedAt)
    return HistorySpan(
        id = id,
        listen = ListenSpan(userId = "u1", bookId = book, startedAtMs = start, endedAtMs = start + minutes * MIN + seconds * 1_000L),
        startPositionMs = from,
        endPositionMs = to,
        speed = speed,
        deviceLabel = device,
    )
}
