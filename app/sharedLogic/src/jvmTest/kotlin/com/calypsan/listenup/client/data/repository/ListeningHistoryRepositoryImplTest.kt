package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.client.data.local.db.BookContributorCrossRef
import com.calypsan.listenup.client.data.local.db.ChapterEntity
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ListeningEventEntity
import com.calypsan.listenup.client.data.local.db.awaitItemMatching
import com.calypsan.listenup.client.data.local.db.withHeldBookDb
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.client.domain.stats.statsZone
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ChapterId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.domain.stats.StatsTimeZone
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.TimeZone

private const val HOUR_MS = 3_600_000L
private val EVENING = Instant.parse("2026-12-18T20:00:00Z").toEpochMilliseconds()

/** The history as Room holds it: whose listens, which books, and what may be named. */
class ListeningHistoryRepositoryImplTest :
    FunSpec({
        test("a sitting carries its book, its author, its cover and the chapter it was in") {
            withHeldBookDb { db ->
                HeldBookFixture.seedBook(db, "b1", title = "Low Orbit", coverHash = "hash")
                db.bookDao().markCoverDownloaded(BookId("b1"), Timestamp(1L))
                db.contributorDao().upsert(
                    ContributorEntity(
                        id = ContributorId("c1"),
                        name = "Jess Moore",
                        description = null,
                        imagePath = null,
                        createdAt = Timestamp(0L),
                        updatedAt = Timestamp(0L),
                    ),
                )
                db.bookContributorDao().insert(
                    BookContributorCrossRef(bookId = BookId("b1"), contributorId = ContributorId("c1"), role = "author"),
                )
                db.seedChapters("b1")
                db.listen("e1", "b1")

                val repository = db.repository()
                val sitting =
                    repository
                        .observe(null)
                        .first()
                        .days
                        .single()
                        .sittings
                        .single()

                sitting.book shouldBe
                    HistoryBook.InLibrary(
                        bookId = "b1",
                        title = "Low Orbit",
                        authorName = "Jess Moore",
                        coverPath = "/covers/b1.jpg",
                        coverHash = "hash",
                        isHeld = false,
                    )
                sitting.from.chapterTitle shouldBe "One"
                sitting.to.chapterTitle shouldBe "Two"
                repository.placeIn("b1", sitting.to.bookMs) shouldBe sitting.to
            }
        }

        test("a chapter shown as its part's header has its name and no number, however the place is asked for") {
            withHeldBookDb { db ->
                HeldBookFixture.seedBook(db, "b1")
                db.seedChapters("b1", secondPart = "Two")
                db.listen("e1", "b1")

                val repository = db.repository()
                val place =
                    repository
                        .observe(null)
                        .first()
                        .days
                        .single()
                        .sittings
                        .single()
                        .to

                place.chapterTitle shouldBe "Two"
                place.chapterNumber.shouldBeNull()
                repository.placeIn("b1", place.bookMs) shouldBe place
            }
        }

        test("deleting a book takes its title off its listening, and the time stays") {
            withHeldBookDb { db ->
                HeldBookFixture.seedBook(db, "b1")
                db.seedChapters("b1")
                db.listen("e1", "b1")

                db.repository().observe(null).test {
                    awaitItemMatching { it.days.isNotEmpty() }
                    db.bookDao().softDelete(BookId("b1"), deletedAt = 5L, revision = 2L)

                    val day = awaitItemMatching { it.days.single().book() is HistoryBook.Removed }.days.single()
                    day.book() shouldBe HistoryBook.Removed("b1")
                    day.listenedMs shouldBe HOUR_MS
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a book waiting for review is held, and stops being when it is released") {
            withHeldBookDb { db ->
                HeldBookFixture.seedBook(db, "b1")
                HeldBookFixture.hold(db, "b1")
                db.listen("e1", "b1")

                fun HistoryDay.isHeld() = (book() as? HistoryBook.InLibrary)?.isHeld

                db.repository().observe(null).test {
                    awaitItemMatching { it.days.singleOrNull()?.isHeld() == true }
                    HeldBookFixture.applyReleaseEcho(db, "b1")
                    awaitItemMatching { it.days.single().isHeld() == false }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("only the signed-in listener's live listens count, and only the book's when one is asked for") {
            withHeldBookDb { db ->
                db.listen("mine", "b1")
                db.listen("deleted", "b1", deletedAt = 5L)
                db.listen("someone else's", "b1", userId = "u2")
                db.listen("another book's", "b2", startedAt = EVENING + 2 * HOUR_MS)

                val repository = db.repository()
                repository.observe(null).first().totals shouldBe ListeningTotals(sittings = 2, listenedMs = 2 * HOUR_MS)
                repository.observe("b1").first().totals shouldBe ListeningTotals(sittings = 1, listenedMs = HOUR_MS)
                repository.observeTotals("b1").first() shouldBe ListeningTotals(sittings = 1, listenedMs = HOUR_MS)
            }
        }

        test("a book heard for less than a minute has no totals to show") {
            withHeldBookDb { db ->
                db.listen("brief", "b1", lengthMs = 59_000L)

                db
                    .repository()
                    .observeTotals("b1")
                    .first()
                    .shouldBeNull()
                db
                    .repository()
                    .observeTotals("never")
                    .first()
                    .shouldBeNull()
            }
        }

        test("today moves on at midnight") {
            withHeldBookDb { db ->
                var now = Instant.parse("2026-12-19T23:59:30Z")
                val ticker = MutableSharedFlow<Unit>(replay = 1).apply { tryEmit(Unit) }
                val clock =
                    object : Clock {
                        override fun now() = now
                    }

                db.repository(clock, ticker).observe(null).test {
                    awaitItem().today shouldBe "2026-12-19"
                    now = Instant.parse("2026-12-20T00:00:30Z")
                    ticker.tryEmit(Unit)
                    awaitItem().today shouldBe "2026-12-20"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a manual zone files the days and names itself, and changing it moves both while the total stays") {
            withHeldBookDb { db ->
                db.listen("e1", "b1") // Friday evening in UTC, Saturday morning in Tokyo
                val prefs = MutableStateFlow(UserPreferences(1f, 0f, 30, 10, null))
                val repository = db.repository(zone = statsZone(prefs, system = { TimeZone.UTC }))
                val total = ListeningTotals(sittings = 1, listenedMs = HOUR_MS)

                repository.observe(null).test {
                    awaitItem().run { timeZone to days.single().date } shouldBe (TimeZone.UTC.id to "2026-12-18")
                    repository.observeTotals("b1").first() shouldBe total

                    prefs.value = prefs.value.copy(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo"))
                    val inTokyo = awaitItem()
                    inTokyo.timeZone shouldBe "Asia/Tokyo"
                    inTokyo.days.single().date shouldBe "2026-12-19"
                    inTokyo.totals shouldBe total
                    repository.observeTotals("b1").first() shouldBe total
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    })

private fun HistoryDay.book() = sittings.single().book

private fun ListenUpDatabase.repository(
    clock: Clock = Clock.System,
    ticker: Flow<Unit> = flowOf(Unit),
    zone: Flow<() -> TimeZone> = flowOf { TimeZone.UTC },
) = ListeningHistoryRepositoryImpl(
    dao = listeningHistoryDao(),
    chapterDao = chapterDao(),
    authSession = FakeAuthSession(userId = "u1"),
    imageStorage = mock<ImageStorage> { every { getCoverPath(any()) } returns "/covers/b1.jpg" },
    deviceInfo = { DeviceInfo(platform = "Android", deviceName = "Pixel 9") },
    statsZone = zone,
    clock = clock,
    ticker = ticker,
)

private suspend fun ListenUpDatabase.seedChapters(
    bookId: String,
    secondPart: String? = null,
) = chapterDao().upsertAll(
    [
        ChapterEntity(ChapterId("$bookId-1"), BookId(bookId), "One", duration = HOUR_MS, startTime = 0L),
        ChapterEntity(
            ChapterId("$bookId-2"),
            BookId(bookId),
            "Two",
            duration = HOUR_MS,
            startTime = HOUR_MS,
            partTitle = secondPart,
        ),
    ],
)

private suspend fun ListenUpDatabase.listen(
    id: String,
    bookId: String,
    startedAt: Long = EVENING,
    lengthMs: Long = HOUR_MS,
    userId: String = "u1",
    deletedAt: Long? = null,
) = listeningEventDao().upsert(
    ListeningEventEntity(
        id = id,
        userId = userId,
        bookId = bookId,
        startPositionMs = 0L,
        endPositionMs = lengthMs,
        startedAt = startedAt,
        endedAt = startedAt + lengthMs,
        playbackSpeed = 1f,
        tz = "UTC",
        deviceLabel = null,
        deletedAt = deletedAt,
    ),
)
