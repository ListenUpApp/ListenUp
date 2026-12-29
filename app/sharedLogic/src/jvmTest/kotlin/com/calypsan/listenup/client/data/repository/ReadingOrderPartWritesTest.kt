package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.BookSeriesCrossRef
import com.calypsan.listenup.client.data.local.db.ChapterEntity
import com.calypsan.listenup.client.data.local.db.CollectionBookEntity
import com.calypsan.listenup.client.data.local.db.CollectionEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ListeningEventEntity
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.local.db.TentativeSpanEntity
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.readingorder.PartMark
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.db.realReadingOrderRepository
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.fake.UP_TO_DATE_SERVER
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ChapterId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

private const val ME = "me"
private const val MINUTE = 60_000L
private val RO = ReadingOrderId("ro")

/** A collection of three stories, twenty minutes each. */
private val TALES = BookId("tales")
private val NOVEL = BookId("novel")

/** Putting parts of books in an order offline, and marking them, over real Room and the real outbox. */
class ReadingOrderPartWritesTest :
    FunSpec({
        // ── Add ─────────────────────────────────────────────────────────────────

        test("added parts come last, one after the other, and share one sequence with whole books") {
            withParts {
                val _ = orders.addBooks(RO, [NOVEL]).value()

                val ids = orders.addParts(RO, [story(1), story(3)]).value()
                val _ = orders.addBooks(RO, [TALES]).value()

                val entries = entries()
                entries.map { it.label() } shouldContainExactly ["novel", "Story 1", "Story 3", "tales"]
                entries.filterIsInstance<ReadingOrderEntry.Part>().map { it.id } shouldContainExactly ids
                entries[1].shouldBeInstanceOf<ReadingOrderEntry.Part>().stretch.endMs shouldBe 20 * MINUTE
                queuedKinds() shouldContainExactly
                    [
                        "reading_order_books create",
                        "reading_order_parts create",
                        "reading_order_parts create",
                        "reading_order_books create",
                    ]
            }
        }

        test("a part can be taken of a book with more than one chapter") {
            withParts {
                db.chapterDao().upsertAll(
                    [ChapterEntity(ChapterId("only"), NOVEL, title = "All of it", duration = MINUTE, startTime = 0)],
                )

                orders.observeDividableBooks().first() shouldBe setOf(TALES)
            }
        }

        test("the last chapter's part ends where the book does") {
            withParts {
                val _ = orders.addParts(RO, [story(2, last = 3)]).value()

                entries().single().shouldBeInstanceOf<ReadingOrderEntry.Part>().endMs shouldBe 61 * MINUTE
            }
        }

        test("the same part can be in an order twice, and parts may overlap") {
            withParts {
                val _ = orders.addParts(RO, [story(1), story(1), story(1, last = 2)]).value()

                entries().size shouldBe 3
            }
        }

        test("a name is trimmed, and one that is blank or longer than 200 characters is refused") {
            withParts {
                val _ = orders.addParts(RO, [story(1).copy(name = "  First  "), story(2).copy(name = "x".repeat(200))]).value()

                orders.addParts(RO, [story(1), story(2).copy(name = " ")]).refusedAsInvalid()
                orders.addParts(RO, [story(2).copy(name = "x".repeat(201))]).refusedAsInvalid()

                entries().map { it.label() } shouldContainExactly ["First", "x".repeat(200)]
            }
        }

        test("a part whose chapters this device doesn't have, exactly, is refused and adds none") {
            withParts {
                val good = story(1)

                orders.addParts(RO, [good, good.copy(first = good.first.copy(title = "Other"))]).refusedAsInvalid()
                orders.addParts(RO, [good.copy(last = good.last.copy(startMs = 5))]).refusedAsInvalid()
                orders.addParts(RO, [good.copy(last = good.last.copy(number = 9))]).refusedAsInvalid()
                orders.addParts(RO, [good.copy(first = good.first.copy(number = 0))]).refusedAsInvalid()
                orders.addParts(RO, [good.copy(first = story(2).first)]).refusedAsInvalid()

                entries().shouldBeEmpty()
                queuedKinds().shouldBeEmpty()
            }
        }

        test("a part of a book held for review is refused") {
            withParts {
                hold(TALES)

                orders
                    .addParts(RO, [story(1)])
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<BookError.HeldForReview>()
                queuedKinds().shouldBeEmpty()
            }
        }

        // ── Change ──────────────────────────────────────────────────────────────

        test("a changed part keeps its place and its id, and is found again if its chapters were lost") {
            withParts {
                val [first, _] = orders.addParts(RO, [story(1), story(2)]).value()
                val stored = db.readingOrderPartDao().findById(first.value).shouldNotBeNull()
                db.readingOrderPartDao().upsert(stored.copy(chaptersLost = true))

                orders.changePart(RO, first, story(2, last = 3).copy(name = "Both")).value()
                orders.changePart(RO, first, story(3).copy(name = "Third")).value()

                val changed = entries().first().shouldBeInstanceOf<ReadingOrderEntry.Part>()
                changed.id shouldBe first
                changed.name shouldBe "Third"
                changed.first.number shouldBe 3
                changed.endMs shouldBe 61 * MINUTE
                changed.hasLostChapters shouldBe false
                // The second change replaces the first in the queue.
                queuedKinds().count { it == "reading_order_parts update" } shouldBe 1
            }
        }

        test("a part can't become part of another book, nor change once it is removed") {
            withParts {
                val [part] = orders.addParts(RO, [story(1)]).value()
                givesStoriesTo(NOVEL)

                orders.changePart(RO, part, story(1).copy(bookId = NOVEL)).refusedAsInvalid()
                orders.removeEntry(RO, part).value()
                orders
                    .changePart(RO, part, story(2))
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<ReadingOrderError.NotFound>()
            }
        }

        // ── Split ───────────────────────────────────────────────────────────────

        test("a split puts the parts where the whole book was") {
            withParts {
                val _ = orders.addBooks(RO, [BookId("a"), TALES, BookId("b")]).value()

                val _ = orders.splitBook(RO, entries()[1].id, [story(1), story(2)], keepsBook = false).value()

                entries().map { it.label() } shouldContainExactly ["a", "Story 1", "Story 2", "b"]
                queuedKinds().drop(3) shouldContainExactly
                    [
                        "reading_order_parts create",
                        "reading_order_parts create",
                        "reading_order_books delete",
                        "reading_order_books update",
                    ]
            }
        }

        test("a split that keeps the book puts the parts right behind it") {
            withParts {
                val _ = orders.addBooks(RO, [TALES, BookId("b")]).value()

                val _ = orders.splitBook(RO, entries().first().id, [story(1), story(2)], keepsBook = true).value()

                entries().map { it.label() } shouldContainExactly ["tales", "Story 1", "Story 2", "b"]
            }
        }

        test("a split into a part of another book, or into nothing, changes nothing") {
            withParts {
                val _ = orders.addBooks(RO, [TALES]).value()
                givesStoriesTo(NOVEL)
                val before = queuedKinds()

                orders
                    .splitBook(RO, entries().single().id, [story(1).copy(bookId = NOVEL)], keepsBook = false)
                    .refusedAsInvalid()
                orders.splitBook(RO, entries().single().id, [], keepsBook = false).value().shouldBeEmpty()

                entries().map { it.label() } shouldContainExactly ["tales"]
                queuedKinds() shouldContainExactly before
            }
        }

        // ── Move, remove and put back ───────────────────────────────────────────

        test("parts and whole books move among each other") {
            withParts {
                val _ = orders.addBooks(RO, [NOVEL]).value()
                val _ = orders.addParts(RO, [story(1), story(2)]).value()

                orders.reorder(RO, entries().map { it.id }.reversed()).value()

                entries().map { it.label() } shouldContainExactly ["Story 2", "Story 1", "novel"]
                queuedKinds().last() shouldBe "reading_order_books update"
            }
        }

        test("a removed part comes back as the same entry, right behind the one it followed") {
            withParts {
                val _ = orders.addBooks(RO, [NOVEL]).value()
                val [first, _] = orders.addParts(RO, [story(1), story(2)]).value()
                val before = entries().first().id
                orders.removeEntry(RO, first).value()
                entries().map { it.label() } shouldContainExactly ["novel", "Story 2"]

                orders.restorePart(RO, first, after = before).value()

                entries().map { it.label() } shouldContainExactly ["novel", "Story 1", "Story 2"]
                entries()[1].id shouldBe first
            }
        }

        test("deleting the order takes its parts along, and what was marked but not sent") {
            withParts {
                val [part] = orders.addParts(RO, [story(1)]).value()
                val _ = orders.markPartFinished(part).value()

                orders.delete(RO).value()

                db.readingOrderPartDao().liveIds().shouldBeEmpty()
                queuedKinds().filter { "marks" in it }.shouldBeEmpty()
                // Nothing would ever take it away: the server never had it.
                db.readingOrderPartMarkDao().findById("$ME:${part.value}").shouldBeNull()
            }
        }

        // ── Marks ───────────────────────────────────────────────────────────────

        test("a part marked as finished is finished, and undoing it leaves one op that says nothing") {
            withParts {
                val [part] = orders.addParts(RO, [story(1)]).value()

                val before = orders.markPartFinished(part).value()
                progress(part).shouldBeInstanceOf<PartProgress.Finished>()

                before shouldBe PartMark()
                orders.setPartMark(part, before).value()

                progress(part) shouldBe PartProgress.NotStarted
                queuedKinds().count { it == "reading_order_part_marks upsert" } shouldBe 1
            }
        }

        test("a heard part marked as not finished starts afresh, and what is heard afterwards counts") {
            withParts {
                val [part, other] = orders.addParts(RO, [story(1), story(2)]).value()
                heard(from = 0, to = 40 * MINUTE, startedAt = 100)
                progress(part).shouldBeInstanceOf<PartProgress.Finished>()

                val _ = orders.markPartNotFinished(part).value()

                split shouldContainExactly [TALES]
                progress(part) shouldBe PartProgress.NotStarted
                progress(other).shouldBeInstanceOf<PartProgress.Finished>()
                heard(from = 0, to = 10 * MINUTE, startedAt = Long.MAX_VALUE - 10_000_000)
                progress(part).shouldBeInstanceOf<PartProgress.InProgress>().percent shouldBe 50
            }
        }

        test("what the player is hearing right now counts as far as its last heartbeat") {
            withParts {
                val [part] = orders.addParts(RO, [story(1)]).value()
                db.tentativeSpanDao().upsert(
                    TentativeSpanEntity(
                        id = "open",
                        userId = ME,
                        bookId = TALES.value,
                        startPositionMs = 0,
                        currentPositionMs = 5 * MINUTE,
                        startedAt = 100,
                        lastHeartbeatAt = 200,
                        playbackSpeed = 1f,
                        tz = "UTC",
                        deviceLabel = null,
                        processId = "p",
                    ),
                )

                progress(part) shouldBe PartProgress.InProgress(5 * MINUTE, percent = 25, remainingMs = 15 * MINUTE)
            }
        }

        test("the parts of a finished book are finished") {
            withParts {
                val [part] = orders.addParts(RO, [story(1)]).value()
                db.playbackPositionDao().save(
                    PlaybackPositionEntity(
                        bookId = TALES,
                        positionMs = 0,
                        playbackSpeed = 1f,
                        updatedAt = 50,
                        lastPlayedAt = 50,
                        isFinished = true,
                        finishedAt = 50,
                    ),
                )

                progress(part) shouldBe PartProgress.Finished(50)
            }
        }

        // ── What the server can take ────────────────────────────────────────────

        for ([case, abilities, refusal] in [
            Triple("never reached", null, UNTIL_CONNECTED),
            Triple("without parts", serverWithout(ServerFeature.READING_ORDER_PARTS), TOO_OLD),
        ]) {
            test("a server $case gets no part: every write is refused, with nothing changed or queued") {
                withParts {
                    val _ = orders.addBooks(RO, [TALES]).value()
                    val [part, removed] = orders.addParts(RO, [story(1), story(2)]).value()
                    orders.removeEntry(RO, removed).value()
                    val entries = entries()
                    val queued = queuedKinds()

                    server.serverAbilities.value = abilities

                    orders.addParts(RO, [story(1)]).refused(refusal)
                    orders.changePart(RO, part, story(2)).refused(refusal)
                    orders.splitBook(RO, entries.first().id, [story(1)], keepsBook = false).refused(refusal)
                    orders.restorePart(RO, removed, after = null).refused(refusal)
                    orders.markPartFinished(part).refused(refusal)
                    orders.markPartNotFinished(part).refused(refusal)
                    orders.setPartMark(part, PartMark(finishedAtMs = 1)).refused(refusal)

                    entries() shouldBe entries
                    queuedKinds() shouldContainExactly queued
                    split.shouldBeEmpty()

                    // The same screen, once the server has answered.
                    server.answer(UP_TO_DATE_SERVER)
                    val _ = orders.addParts(RO, [story(1)]).value()
                }
            }
        }

        test("a server without guests takes only books of the order's series, and parts all the same") {
            withParts {
                server.serverAbilities.value = serverWithout(ServerFeature.READING_ORDER_GUESTS)
                inSeries("saga", parent = null, books = ["a"])
                inSeries("saga-spinoff", parent = "saga", books = ["b"])
                inSeries("elsewhere", parent = null, books = ["novel"])

                orders.addBooks(RO, [BookId("a"), NOVEL]).refusedByServer()
                orders.restoreBook(RO, NOVEL, after = null).refusedByServer()
                orders.addBooks(RO, [BookId("a"), BookId("b")]).value() shouldBe 2
                val _ = orders.addParts(RO, [story(1)]).value()

                entries().map { it.label() } shouldContainExactly ["a", "b", "Story 1"]
            }
        }

        test("a server too old to edit an order's books refuses that, and still takes its new name") {
            withParts {
                orders.addBooks(RO, [BookId("a"), BookId("b")]).value() shouldBe 2
                val entries = entries()
                val queued = queuedKinds()
                server.serverAbilities.value = serverWithout(ServerFeature.EDIT_READING_ORDER)

                orders.addBooks(RO, [NOVEL]).refusedByServer()
                orders.restoreBook(RO, NOVEL, after = null).refusedByServer()
                orders.removeEntry(RO, entries.first().id).refusedByServer()
                orders.reorder(RO, entries.map { it.id }.reversed()).refusedByServer()

                entries() shouldBe entries
                queuedKinds() shouldContainExactly queued
                orders.rename(RO, "Publication order").value()
            }
        }

        test("no order is made on a server that couldn't fill it") {
            withParts {
                server.serverAbilities.value = serverWithout(ServerFeature.EDIT_READING_ORDER)

                orders.create(SeriesId("saga"), "Mine").refusedByServer()

                orders
                    .observeReadingOrders()
                    .first()
                    .orders
                    .map { it.name } shouldContainExactly ["Ultimate"]
                queuedKinds() shouldBe emptyList()
            }
        }

        test("before the server was ever reached, an edit of books says to connect, not that the server is too old") {
            withParts {
                server.serverAbilities.value = null

                orders.addBooks(RO, [NOVEL]).refused(UNTIL_CONNECTED)
                orders.create(SeriesId("saga"), "Mine").refused(UNTIL_CONNECTED)
            }
        }

        test("a server with guests but not parts takes a book from anywhere") {
            withParts {
                server.serverAbilities.value = serverWithout(ServerFeature.READING_ORDER_PARTS)

                orders.addBooks(RO, [NOVEL]).value() shouldBe 1
            }
        }

        // ── What the reader can open ────────────────────────────────────────────

        test("readable books are those on the device that aren't held, named whole or in part") {
            withParts {
                val _ = orders.addBooks(RO, [NOVEL, BookId("not-here"), BookId("a")]).value()
                val _ = orders.addParts(RO, [story(1)]).value()
                hold(BookId("a"))

                orders.observeReadingOrders().first().readableBooks shouldBe setOf(NOVEL, TALES)
            }
        }

        for ([case, abilities] in [
            "never reached" to null,
            "without guests" to serverWithout(ServerFeature.READING_ORDER_GUESTS),
        ]) {
            test("with a server $case, a book from outside an order's series counts nowhere") {
                withParts {
                    val _ = orders.addBooks(RO, [NOVEL]).value()
                    server.serverAbilities.value = abilities

                    orders.observeReadingOrders().test {
                        awaitItem().readableBooks.shouldBeEmpty()

                        server.answer(UP_TO_DATE_SERVER)
                        awaitItem().readableBooks shouldBe setOf(NOVEL)
                    }
                }
            }
        }

        test("a place says nothing about the book while its part is in an order, and is the book's own afterwards") {
            withParts {
                val [part] = orders.addParts(RO, [story(1)]).value()
                db.playbackPositionDao().save(
                    PlaybackPositionEntity(
                        bookId = TALES,
                        positionMs = 5 * MINUTE,
                        playbackSpeed = 1f,
                        updatedAt = 1,
                        lastPlayedAt = 1,
                        readingOrderEntryId = part.value,
                    ),
                )

                orders.observeReadingStates(setOf(TALES)).test {
                    awaitItem() shouldBe mapOf(TALES to BookReadingState.Unfinished)

                    orders.removeEntry(RO, part).value()
                    awaitItem() shouldBe mapOf(TALES to BookReadingState.InProgress)
                }
            }
        }

        test("a lost part is out of reach only when its book is too short for it") {
            withParts {
                val [part] = orders.addParts(RO, [story(3)]).value()
                val stored = db.readingOrderPartDao().findById(part.value).shouldNotBeNull()
                db.readingOrderPartDao().upsert(stored.copy(chaptersLost = true))

                entries().single().shouldBeInstanceOf<ReadingOrderEntry.Part>().isOutOfReach shouldBe false
                HeldBookFixture.seedBook(db, TALES.value, durationMs = 30 * MINUTE)
                entries().single().shouldBeInstanceOf<ReadingOrderEntry.Part>().isOutOfReach shouldBe true
            }
        }
    })

private class PartsWritesRig(
    val db: ListenUpDatabase,
    scope: CoroutineScope,
) {
    val server = FakeServerSupport()

    /** The books whose open listening span was split, in order. */
    val split = mutableListOf<BookId>()
    private val queue =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { AppResult.Success(Unit) },
            transactionRunner = RoomTransactionRunner(db),
        )
    private val authSession = FakeAuthSession(userId = ME)
    val orders =
        realReadingOrderRepository(
            db = db,
            authSession = authSession,
            appScope = scope,
            offlineEditor = OfflineEditor(queue, RoomTransactionRunner(db), authSession),
            serverSupport = server,
            splitOpenSpan = { split += it },
        )

    suspend fun entries(): List<ReadingOrderEntry> {
        val [order] = orders.observeReadingOrders().first().orders
        return order.entries
    }

    suspend fun progress(id: ReadingOrderEntryId): PartProgress? =
        orders.observePartProgress(entries().filterIsInstance<ReadingOrderEntry.Part>()).first()[id]

    suspend fun queuedKinds() = queue.observePendingOperations().first().map { "${it.domainName} ${it.opType}" }

    suspend fun heard(
        from: Long,
        to: Long,
        startedAt: Long,
    ) = db.listeningEventDao().upsert(
        ListeningEventEntity(
            id = "$from-$to-$startedAt",
            userId = ME,
            bookId = TALES.value,
            startPositionMs = from,
            endPositionMs = to,
            startedAt = startedAt,
            endedAt = startedAt + to - from,
            playbackSpeed = 1f,
            tz = "UTC",
            deviceLabel = null,
        ),
    )

    /** Gives [book] the chapters [story] tells of. */
    suspend fun givesStoriesTo(book: BookId) =
        db.chapterDao().upsertAll(
            (1..3).map { number ->
                ChapterEntity(
                    id = ChapterId("${book.value}-$number"),
                    bookId = book,
                    title = chapter(number).title,
                    duration = 20 * MINUTE,
                    startTime = chapter(number).startMs,
                )
            },
        )

    suspend fun hold(book: BookId) {
        db.collectionDao().upsert(
            CollectionEntity(id = "inbox", libraryId = "lib", ownerId = ME, name = "Inbox", isInbox = true, updatedAt = 1),
        )
        db.collectionBookDao().upsert(CollectionBookEntity("inbox", book.value, syncId = "held", createdAt = 1))
    }

    suspend fun inSeries(
        id: String,
        parent: String?,
        books: List<String>,
    ) {
        db.seriesDao().upsert(
            SeriesEntity(
                id = SeriesId(id),
                name = id,
                description = null,
                parentId = parent,
                createdAt = Timestamp(0),
                updatedAt = Timestamp(0),
            ),
        )
        db.bookSeriesDao().insertAll(books.map { BookSeriesCrossRef(BookId(it), SeriesId(id)) })
    }
}

private fun serverWithout(feature: ServerFeature) = UP_TO_DATE_SERVER.copy(features = UP_TO_DATE_SERVER.features - feature.wireKey)

/** Twenty minutes each, and the book goes on for a minute after the last. */
private fun story(
    number: Int,
    last: Int = number,
): ReadingOrderPart =
    ReadingOrderPart(
        bookId = TALES,
        name = "Story $number",
        first = chapter(number),
        last = chapter(last),
    )

private fun chapter(number: Int) =
    ReadingOrderPartChapter(number = number, title = "Chapter of $number", startMs = (number - 1) * 20 * MINUTE)

private fun ReadingOrderEntry.label(): String =
    when (this) {
        is ReadingOrderEntry.WholeBook -> bookId.value
        is ReadingOrderEntry.Part -> name
    }

private fun withParts(block: suspend PartsWritesRig.() -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            db.readingOrderDao().upsert(
                ReadingOrderEntity("ro", "saga", "Ultimate", createdBy = ME, revision = 1, createdAt = 1, updatedAt = 1),
            )
            ["a", "b", NOVEL.value].forEach { HeldBookFixture.seedBook(db, it) }
            HeldBookFixture.seedBook(db, TALES.value, durationMs = 61 * MINUTE)
            PartsWritesRig(db, scope = this).apply { givesStoriesTo(TALES) }.block()
        } finally {
            db.close()
        }
    }

private fun <T> AppResult<T>.value(): T = shouldBeInstanceOf<AppResult.Success<T>>().data

private fun AppResult<*>.refusedAsInvalid() {
    shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<ReadingOrderError.InvalidInput>()
}

private const val TOO_OLD = "This needs a newer ListenUp server."
private const val UNTIL_CONNECTED = "Connect to your server to change this."

private fun AppResult<*>.refused(message: String) {
    shouldBeInstanceOf<AppResult.Failure>().error.message shouldBe message
}

private fun AppResult<*>.refusedByServer() = refused(TOO_OLD)
