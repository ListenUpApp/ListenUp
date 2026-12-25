package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderPartSyncPayload
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.api.sync.SyncPayload
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.domains.AccessDeltaPolicy
import com.calypsan.listenup.client.data.sync.domains.readingOrderPartMarksDomain
import com.calypsan.listenup.client.data.sync.domains.readingOrderPartsDomain
import com.calypsan.listenup.client.data.sync.domains.readingOrdersDomain
import com.calypsan.listenup.client.data.sync.domains.toHandler
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/** The mirrors of the parts of books in reading orders and of the user's marks on them (#1728). */
class ReadingOrderPartDomainsTest :
    FunSpec({
        test("a part mirrors with its chapters, and the echo of an optimistic one replaces it in place") {
            withDb { db ->
                db.readingOrderPartDao().upsert(unsentPart("p1", "ro"))
                val handler = readingOrderPartsDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())

                handler.onEvent(created(part("p1", "b1", revision = 5)))

                val row = db.readingOrderPartDao().liveForOrder("ro").single()
                [row.id, row.bookId, row.name, row.firstTitle, row.lastTitle] shouldBe ["p1", "b1", "Sea", "Two", "Four"]
                [row.firstNumber, row.lastNumber, row.position] shouldBe [2, 4, 3]
                [row.firstStartMs, row.lastStartMs, row.endMs, row.revision] shouldBe [100L, 300L, 400L, 5L]
                row.chaptersLost shouldBe true
            }
        }

        test("a part's tombstone applies by id, and the row still says what the part was") {
            withDb { db ->
                val handler = readingOrderPartsDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onCatchUpItem(part("p1", "b1", revision = 1), isTombstone = false)

                handler.onCatchUpItem(
                    part("p1", bookId = "", revision = 2).copy(readingOrderId = "", name = "", deletedAt = 700),
                    isTombstone = true,
                )

                db.readingOrderPartDao().liveForOrder("ro").shouldBeEmpty()
                val row = db.readingOrderPartDao().findById("p1").shouldNotBeNull()
                [row.deletedAt, row.name, row.bookId] shouldBe [700L, "Sea", "b1"]
            }
        }

        test("a part put back here stays while that is still queued, and its older delete is not forgotten") {
            withDb { db ->
                var isQueued = true
                val handler =
                    readingOrderPartsDomain(db).toHandler(
                        transactionRunner = RoomTransactionRunner(db),
                        registry = ClientSyncDomainRegistry(),
                        inFlightOutbox = { domain, id -> isQueued && domain == "reading_order_parts" && id == "p1" },
                    )
                db.readingOrderPartDao().upsert(unsentPart("p1", "ro", revision = 4))

                handler.onEvent(SyncEvent.Deleted(id = "p1", revision = 5, occurredAt = 700))

                db
                    .readingOrderPartDao()
                    .liveForOrder("ro")
                    .single()
                    .revision shouldBe 5

                isQueued = false
                handler.onEvent(created(part("p1", "b1", revision = 6)))
                db
                    .readingOrderPartDao()
                    .liveForOrder("ro")
                    .single()
                    .revision shouldBe 6
            }
        }

        test("marks are re-read for a mark, and for an order that has parts, but not for one without") {
            withDb { db ->
                val keying = readingOrderPartMarksDomain(db).outboxKeying.shouldNotBeNull()
                db.readingOrderPartDao().upsert(unsentPart("p1", "ro", revision = 1).copy(deletedAt = 9))
                db.readingOrderPartMarkDao().upsert(localMark("p1", revision = 1))

                keying.refetchFor("u1:p1") shouldBe TargetedFetch.WholeDomain
                keying.refetchFor("ro") shouldBe TargetedFetch.WholeDomain
                // The server may be too old to know what a mark is, and would then be asked again for good.
                keying.refetchFor("order without parts").shouldBeNull()
            }
        }

        test("the books gate prunes the parts of a book the viewer may no longer see, and keeps their marks") {
            withDb { db ->
                val domain = readingOrderPartsDomain(db)
                val handler = domain.toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onCatchUpItem(part("p1", "b1", revision = 1), isTombstone = false)
                handler.onCatchUpItem(part("p2", "b1", revision = 2), isTombstone = false)
                handler.onCatchUpItem(part("p3", "b2", revision = 3), isTombstone = false)
                db.readingOrderPartMarkDao().upsert(localMark("p1", revision = 4))
                val gate = domain.accessGate.shouldNotBeNull()
                val targeted = gate.delta.shouldBeInstanceOf<AccessDeltaPolicy.Targeted>()

                targeted.candidatesFor(["b1"]) shouldBe setOf("p1", "p2")
                gate.tombstoneByIds(["p1", "p2"], 1_000)

                gate.liveIds() shouldContainExactly ["p3"]
                db
                    .readingOrderPartMarkDao()
                    .findById("u1:p1")
                    .shouldNotBeNull()
                    .deletedAt
                    .shouldBeNull()
            }
        }

        test("parts and marks the server hasn't acknowledged stay out of the digest") {
            withDb { db ->
                db.readingOrderPartDao().upsert(unsentPart("p1", "ro"))
                db.readingOrderPartDao().upsert(unsentPart("p2", "ro", revision = 4))
                db.readingOrderPartMarkDao().upsert(localMark("p1", revision = 0))
                db.readingOrderPartMarkDao().upsert(localMark("p2", revision = 5))

                db.readingOrderPartDao().digestRows(Long.MAX_VALUE).map { it.id } shouldContainExactly ["p2"]
                db.readingOrderPartMarkDao().digestRows(Long.MAX_VALUE).map { it.id } shouldContainExactly ["u1:p2"]
            }
        }

        test("a re-read keyed by an order takes every book it has parts of, and by a part just that part") {
            withDb { db ->
                val keying = readingOrderPartsDomain(db).outboxKeying.shouldNotBeNull()
                db.readingOrderPartDao().upsert(unsentPart("p1", "ro", revision = 1))
                db.readingOrderPartDao().upsert(unsentPart("p2", "ro", revision = 2).copy(bookId = "book-p1", deletedAt = 9))
                db.readingOrderPartDao().upsert(unsentPart("p3", "ro", revision = 3).copy(deletedAt = 9))

                keying.refetchFor("ro") shouldBe TargetedFetch.ByBookIds(["book-p1", "book-p3"])
                keying.refetchFor("p1") shouldBe TargetedFetch.ByIds(["p1"])
                keying.refetchFor("order without parts").shouldBeNull()
            }
        }

        test("discarding an unacknowledged order takes its unacknowledged parts") {
            withDb { db ->
                val handler = readingOrdersDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                db.readingOrderDao().upsert(unsentOrder("ro"))
                db.readingOrderPartDao().upsert(unsentPart("p1", "ro"))
                db.readingOrderPartDao().upsert(unsentPart("x1", "other"))

                handler.discardUnacknowledged("ro")

                db.readingOrderPartDao().findById("p1").shouldBeNull()
                db
                    .readingOrderPartDao()
                    .findById("x1")
                    .shouldNotBeNull()
                    .id shouldBe "x1"
            }
        }

        test("a mark is taken as the server sends it, and its tombstone takes it away") {
            withDb { db ->
                val handler = readingOrderPartMarksDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                db.readingOrderPartMarkDao().upsert(localMark("p1", revision = 1).copy(countsFrom = 40))

                // A finish of the book got there first, so the server kept the mark without the time.
                handler.onEvent(created(mark("p1", finishedAt = 6, countsFrom = null, revision = 2)))

                val row = db.readingOrderPartMarkDao().findById("u1:p1").shouldNotBeNull()
                [row.finishedAt, row.countsFrom, row.revision] shouldBe [6L, null, 2L]

                handler.onEvent(SyncEvent.Deleted(id = "u1:p1", revision = 3, occurredAt = 800))
                db
                    .readingOrderPartMarkDao()
                    .findById("u1:p1")
                    .shouldNotBeNull()
                    .deletedAt shouldBe 800L
            }
        }

        test("a finished book lets all listening count again, but not for a mark made later or on another book") {
            withDb { db ->
                val dao = db.readingOrderPartMarkDao()
                db.readingOrderPartDao().upsert(unsentPart("p1", "ro").copy(bookId = "b1"))
                db.readingOrderPartDao().upsert(unsentPart("p2", "ro").copy(bookId = "b1"))
                db.readingOrderPartDao().upsert(unsentPart("p3", "ro").copy(bookId = "b1", deletedAt = 9))
                db.readingOrderPartDao().upsert(unsentPart("x1", "ro").copy(bookId = "b2"))
                dao.upsert(localMark("p1", revision = 1).copy(countsFrom = 100))
                dao.upsert(localMark("p2", revision = 2).copy(countsFrom = 101))
                dao.upsert(localMark("p3", revision = 3).copy(countsFrom = 50))
                dao.upsert(localMark("x1", revision = 4).copy(countsFrom = 50))

                dao.bookFinished(BookId("b1"), finishMadeAt = 100)

                ["p1", "p2", "p3", "x1"].map { dao.findById("u1:$it")?.countsFrom } shouldBe [null, 101L, null, 50L]
                dao.findById("u1:p1")?.finishedAt shouldBe 5L
                dao.revisionOf("u1:p1") shouldBe 1L
            }
        }
    })

private fun localMark(
    entryId: String,
    revision: Long,
) = ReadingOrderPartMarkEntity(
    id = "u1:$entryId",
    entryId = entryId,
    finishedAt = 5,
    revision = revision,
    createdAt = 1,
    updatedAt = 1,
)

private fun part(
    id: String,
    bookId: String,
    revision: Long,
) = ReadingOrderPartSyncPayload(
    id = id,
    readingOrderId = "ro",
    bookId = bookId,
    position = 3,
    name = "Sea",
    first = ReadingOrderPartChapter(number = 2, title = "Two", startMs = 100),
    last = ReadingOrderPartChapter(number = 4, title = "Four", startMs = 300),
    endMs = 400,
    chaptersLost = true,
    revision = revision,
    updatedAt = 1,
    createdAt = 1,
)

private fun mark(
    entryId: String,
    finishedAt: Long?,
    countsFrom: Long?,
    revision: Long,
) = ReadingOrderPartMarkSyncPayload(
    id = "u1:$entryId",
    entryId = entryId,
    finishedAt = finishedAt,
    countsFrom = countsFrom,
    revision = revision,
    updatedAt = 1,
    createdAt = 1,
)

private fun <T : SyncPayload> created(payload: T) =
    SyncEvent.Created(id = payload.id, revision = payload.revision, occurredAt = 1, payload = payload)

private fun withDb(block: suspend (ListenUpDatabase) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            block(db)
        } finally {
            db.close()
        }
    }
