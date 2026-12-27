package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.client.data.local.db.HeardSpanRow
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ListeningEventDao
import com.calypsan.listenup.client.data.local.db.ListeningEventEntity
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.local.db.TentativeSpanEntity
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.db.realPlaybackPositionRepository
import com.calypsan.listenup.client.test.db.realReadingOrderRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest

private const val ME = "me"
private const val SECOND = 1_000L
private const val MINUTE = 60 * SECOND
private const val HOUR = 60 * MINUTE

/** When somebody listened, long before the test runs. */
private const val LONG_AGO = 1_000L
private const val LAST_YEAR = LONG_AGO + 24 * HOUR
private val STORY = ReadingOrderEntryId("story")

/** Later than anything marked or discarded while the test runs. */
private fun afterNow() = currentEpochMilliseconds() + HOUR

/**
 * What Continue Listening makes of a place that was reached in one story of a collection. The collection is an hour long
 * and the story its second twenty minutes.
 */
class ContinueListeningPartsTest :
    FunSpec({
        test("a part heard for the first time is on the shelf, with its own progress") {
            withCollection {
                listened(from = 20, to = 30)

                shelf().single().part shouldBe
                    BookPartInProgress(BookPart("story", "A Story"), percent = 50, remainingMs = 10 * MINUTE)
            }
        }

        test("a part that plays on another device is on the shelf before its listening arrives") {
            withCollection {
                left(atMinute = 30)

                shelf().single().part shouldBe
                    BookPartInProgress(BookPart("story", "A Story"), percent = 50, remainingMs = 10 * MINUTE)
            }
        }

        test("a part that was heard before stays away when it is played again, and its book with it") {
            withCollection {
                listened(from = 20, to = 40)
                shelf().shouldBeEmpty()

                listened(from = 20, to = 30, at = LAST_YEAR)
                shelf().shouldBeEmpty()
            }
        }

        test("a part marked as finished stays away, also when it is played after that") {
            withCollection {
                listened(from = 20, to = 30)
                orders.markPartFinished(STORY).shouldBeInstanceOf<AppResult.Success<*>>()
                shelf().shouldBeEmpty()

                listened(from = 30, to = 35, at = afterNow())
                shelf().shouldBeEmpty()
            }
        }

        test("a part of a finished book stays away") {
            withCollection {
                listened(from = 20, to = 30, isBookFinished = true)

                shelf().shouldBeEmpty()
            }
        }

        test("a part marked as not finished is back once it is started again, also in a finished book") {
            for (isBookFinished in [false, true]) {
                withCollection {
                    listened(from = 20, to = 40, isBookFinished = isBookFinished)
                    left(atMinute = 30, isBookFinished = isBookFinished)
                    orders.markPartNotFinished(STORY).shouldBeInstanceOf<AppResult.Success<*>>()
                    shelf().shouldBeEmpty()

                    listened(from = 20, to = 25, at = afterNow(), isBookFinished = isBookFinished)
                    shelf().single().part?.percent shouldBe 25
                }
            }
        }

        test("a part is back once it is started again after the book's progress was discarded") {
            withCollection {
                listened(from = 20, to = 40)
                positions.discardProgress(BookId("tales")).shouldBeInstanceOf<AppResult.Success<*>>()
                shelf().shouldBeEmpty()

                listened(from = 20, to = 25, at = afterNow())
                shelf().single().part?.percent shouldBe 25
            }
        }

        test("a few seconds don't start a part, here or in its reading order") {
            withCollection {
                heard(fromMs = 20 * MINUTE, toMs = 20 * MINUTE + 20 * SECOND)
                left(atMs = 20 * MINUTE + 20 * SECOND)

                shelf().shouldBeEmpty()
            }
        }

        // ── Its last minutes ────────────────────────────────────────────────────

        test("a part played to its end leaves once, when half its last two minutes were heard") {
            withCollection {
                val seen = mutableListOf<Pair<Long, Boolean>>()

                suspend fun look(atMs: Long) {
                    seen += atMs to shelf().isNotEmpty()
                }
                val startMs = 20 * MINUTE
                for (nowMs in startMs + MINUTE until 40 * MINUTE step 10 * SECOND) {
                    // The place and the history are saved one after the other.
                    left(atMs = nowMs, at = LONG_AGO + nowMs - startMs)
                    look(nowMs)
                    playing(fromMs = startMs, toMs = nowMs)
                    look(nowMs)
                }
                closesSpan(fromMs = startMs, toMs = 40 * MINUTE)
                look(40 * MINUTE)
                // The end of a part leaves the place at its start.
                left(atMs = startMs, at = LONG_AGO + 20 * MINUTE)
                look(40 * MINUTE)

                val changes = seen.drop(1).filterIndexed { index, [_, isThere] -> isThere != seen[index].second }
                seen.first() shouldBe (MINUTE + startMs to true)
                changes shouldBe [39 * MINUTE to false]
            }
        }

        test("a look at a part's last minute and back again doesn't take it off the shelf") {
            withCollection {
                listened(from = 20, to = 30)
                heard(fromMs = 39 * MINUTE + 10 * SECOND, toMs = 39 * MINUTE + 20 * SECOND, at = LAST_YEAR)
                left(atMs = 39 * MINUTE + 20 * SECOND, at = LAST_YEAR + 10 * SECOND)

                shelf().single().bookId shouldBe "tales"
            }
        }

        // ── What it watches and reads ───────────────────────────────────────────

        test("listening that arrives from another device takes the part off an open Home") {
            withCollection {
                listened(from = 20, to = 30)

                shelves().map { books -> books.map { it.bookId } }.distinctUntilChanged().test {
                    awaitItem() shouldBe ["tales"]

                    heard(fromMs = 30 * MINUTE, toMs = 40 * MINUTE, at = LAST_YEAR)
                    awaitItem().shouldBeEmpty()

                    orders.markPartNotFinished(STORY).shouldBeInstanceOf<AppResult.Success<*>>()
                    heard(fromMs = 20 * MINUTE, toMs = 25 * MINUTE, at = afterNow())
                    awaitItem() shouldBe ["tales"]
                }
            }
        }

        test("the history is read only for books whose place is in a part") {
            withCollection {
                listened(from = 20, to = 30, entry = null)
                left(atMinute = 5, book = "novel", entry = "removed")
                shelf().map { it.bookId }.toSet() shouldBe setOf("tales", "novel")
                historyReadFor.shouldBeEmpty()

                left(atMinute = 30)
                shelf().size shouldBe 2
                historyReadFor shouldBe [[BookId("tales")]]
            }
        }

        // ── Places that aren't a part's ─────────────────────────────────────────

        test("a finished book is not there without a part") {
            withCollection {
                listened(from = 20, to = 30, isBookFinished = true, entry = null)

                shelf().shouldBeEmpty()
            }
        }

        test("a place in a part that is in no order any more is the book's again, also when the part was heard") {
            withCollection {
                listened(from = 20, to = 40)
                left(atMinute = 30)
                shelf().shouldBeEmpty()

                orders.removeEntry(ReadingOrderId("order"), STORY).shouldBeInstanceOf<AppResult.Success<*>>()

                shelf().single().part.shouldBeNull()
            }
        }
    })

private class CollectionRig(
    private val db: ListenUpDatabase,
    scope: CoroutineScope,
) {
    /** The books of each read of the history, in order. */
    val historyReadFor = mutableListOf<List<BookId>>()
    private val history =
        object : ListeningEventDao by db.listeningEventDao() {
            override fun observeHeardSpans(bookIds: List<BookId>): Flow<List<HeardSpanRow>> {
                historyReadFor += bookIds
                return db.listeningEventDao().observeHeardSpans(bookIds)
            }
        }
    private val authSession = FakeAuthSession(userId = ME)
    val orders =
        realReadingOrderRepository(db = db, authSession = authSession, appScope = scope, listeningEventDao = history)
    val positions = realPlaybackPositionRepository(db, authSession)
    private val books =
        FakeBookRepository().apply {
            setBooks(["tales", "novel"].map { TestData.bookListItem(id = it, duration = HOUR) })
        }
    private val home =
        homeRepositoryOf(
            bookRepository = books,
            playbackPositionDao = db.playbackPositionDao(),
            readingOrderParts = orders,
        )

    /** Plays the collection from one minute to another, and stops there. */
    suspend fun listened(
        from: Int,
        to: Int,
        at: Long = LONG_AGO,
        isBookFinished: Boolean = false,
        entry: String? = STORY.value,
    ) {
        heard(fromMs = from * MINUTE, toMs = to * MINUTE, at = at)
        left(atMs = to * MINUTE, at = at + (to - from) * MINUTE, isBookFinished = isBookFinished, entry = entry)
    }

    suspend fun heard(
        fromMs: Long,
        toMs: Long,
        at: Long = LONG_AGO,
    ) = db.listeningEventDao().upsert(
        ListeningEventEntity(
            id = "$fromMs-$toMs-$at",
            userId = ME,
            bookId = "tales",
            startPositionMs = fromMs,
            endPositionMs = toMs,
            startedAt = at,
            endedAt = at + toMs - fromMs,
            playbackSpeed = 1f,
            tz = "UTC",
            deviceLabel = null,
        ),
    )

    /** The player is at [toMs] of a span it still has open. */
    suspend fun playing(
        fromMs: Long,
        toMs: Long,
    ) = db.tentativeSpanDao().upsert(
        TentativeSpanEntity(
            id = "open",
            userId = ME,
            bookId = "tales",
            startPositionMs = fromMs,
            currentPositionMs = toMs,
            startedAt = LONG_AGO,
            lastHeartbeatAt = LONG_AGO + toMs - fromMs,
            playbackSpeed = 1f,
            tz = "UTC",
            deviceLabel = null,
            processId = "this",
        ),
    )

    suspend fun closesSpan(
        fromMs: Long,
        toMs: Long,
    ) {
        heard(fromMs, toMs)
        db.tentativeSpanDao().deleteById("open")
    }

    suspend fun left(
        atMinute: Int,
        book: String = "tales",
        isBookFinished: Boolean = false,
        entry: String? = STORY.value,
    ) = left(
        atMs = atMinute * MINUTE,
        at = LAST_YEAR,
        book = book,
        isBookFinished = isBookFinished,
        entry = entry,
    )

    suspend fun left(
        atMs: Long,
        at: Long = LONG_AGO,
        book: String = "tales",
        isBookFinished: Boolean = false,
        entry: String? = STORY.value,
    ) = db.playbackPositionDao().save(
        PlaybackPositionEntity(
            bookId = BookId(book),
            positionMs = atMs,
            playbackSpeed = 1f,
            updatedAt = at,
            lastPlayedAt = at,
            isFinished = isBookFinished,
            finishedAt = LONG_AGO.takeIf { isBookFinished },
            readingOrderEntryId = entry,
            listeningCountsFrom = db.playbackPositionDao().get(BookId(book))?.listeningCountsFrom,
        ),
    )

    fun shelves(): Flow<List<ContinueListeningBook>> =
        home.observeContinueListening(limit = 10).map { items ->
            items.map { it.shouldBeInstanceOf<ContinueListeningItem.Ready>().book }
        }

    suspend fun shelf(): List<ContinueListeningBook> = shelves().first()
}

private fun withCollection(block: suspend CollectionRig.() -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            db.readingOrderDao().upsert(
                ReadingOrderEntity("order", "saga", "Order", createdBy = ME, revision = 1, createdAt = 1, updatedAt = 1),
            )
            ["tales", "novel"].forEach { HeldBookFixture.seedBook(db, it, durationMs = HOUR) }
            db.readingOrderPartDao().upsert(
                ReadingOrderPartEntity(
                    id = STORY.value,
                    readingOrderId = "order",
                    bookId = "tales",
                    position = 0,
                    name = "A Story",
                    firstNumber = 2,
                    firstTitle = "A Story",
                    firstStartMs = 20 * MINUTE,
                    lastNumber = 2,
                    lastTitle = "A Story",
                    lastStartMs = 20 * MINUTE,
                    endMs = 40 * MINUTE,
                    chaptersLost = false,
                    revision = 1,
                    createdAt = 1,
                ),
            )
            CollectionRig(db, scope = this).block()
        } finally {
            db.close()
        }
    }
