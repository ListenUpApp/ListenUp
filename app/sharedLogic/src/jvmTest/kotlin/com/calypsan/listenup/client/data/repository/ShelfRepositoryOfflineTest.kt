package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.test.stubImageStorage
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ShelfBookMutation
import io.kotest.matchers.string.shouldContain
import com.calypsan.listenup.api.ShelfService
import com.calypsan.listenup.api.dto.shelf.Shelf as ShelfDto
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ShelfBookEntity
import com.calypsan.listenup.client.data.local.db.ShelfEntity
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.local.db.UserDao
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.PendingOperationSender
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ShelfId
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/**
 * Offline-first contract for the shelf write surface. `updateShelf`, `deleteShelf`,
 * `addBooksToShelf`, and `removeBookFromShelf` must write Room and enqueue a durable outbox op
 * with no server present. `createShelf` (server-minted id) and `reorderBooks` (whole-shelf
 * sortOrder reconcile) stay online and enqueue nothing.
 */
class ShelfRepositoryOfflineTest :
    FunSpec({
        fun shelf(id: String) =
            ShelfEntity(
                id = id,
                name = "Reading",
                description = "desc",
                isPrivate = false,
                revision = 1,
                deletedAt = null,
                updatedAt = 100L,
                createdAt = 50L,
            )

        fun junction(
            shelfId: String,
            bookId: String,
            sortOrder: Int,
        ) = ShelfBookEntity(
            id = "$shelfId:$bookId",
            shelfId = shelfId,
            bookId = bookId,
            sortOrder = sortOrder,
            revision = 1,
            deletedAt = null,
            updatedAt = 100L,
            createdAt = 50L,
        )

        test("updateShelf applies the edit to Room and enqueues a shelves op keyed by the shelf id") {
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfDao().upsert(shelf("s1"))
                val repo = repo(db)

                val result = repo.updateShelf(ShelfId("s1"), "Renamed", "new desc", isPrivate = true)

                result.shouldBeInstanceOf<AppResult.Success<*>>()
                val row = db.shelfDao().getById("s1").shouldNotBeNull()
                row.name shouldBe "Renamed"
                row.isPrivate shouldBe true
                val op = db.pendingOperationV2Dao().nextDispatchable().single()
                op.domainName shouldBe "shelves"
                op.entityId shouldBe "s1"
                op.opType shouldBe "update"
                db.close()
            }
        }

        test("deleteShelf soft-deletes the shelf, cascade-tombstones shelf_books, and enqueues a shelves delete op") {
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfDao().upsert(shelf("s1"))
                db.shelfBookDao().upsert(junction("s1", "b1", 0))
                db.shelfBookDao().upsert(junction("s1", "b2", 1))
                val repo = repo(db)

                val result = repo.deleteShelf(ShelfId("s1"))

                result shouldBe AppResult.Success(Unit)
                db.shelfDao().getById("s1").shouldBeNull() // getById excludes tombstones
                db
                    .shelfBookDao()
                    .findById("s1:b1")
                    ?.deletedAt
                    .shouldNotBeNull()
                db
                    .shelfBookDao()
                    .findById("s1:b2")
                    ?.deletedAt
                    .shouldNotBeNull()
                val op = db.pendingOperationV2Dao().nextDispatchable().single()
                op.domainName shouldBe "shelves"
                op.entityId shouldBe "s1"
                op.opType shouldBe "delete"
                db.close()
            }
        }

        test("removeBookFromShelf tombstones the junction and enqueues a shelf_books op keyed by \$shelfId:\$bookId") {
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0))
                val repo = repo(db)

                val result = repo.removeBookFromShelf(ShelfId("s1"), BookId("b1"))

                result shouldBe AppResult.Success(Unit)
                db
                    .shelfBookDao()
                    .findById("s1:b1")
                    ?.deletedAt
                    .shouldNotBeNull()
                val op = db.pendingOperationV2Dao().nextDispatchable().single()
                op.domainName shouldBe "shelf_books"
                op.entityId shouldBe "s1:b1"
                op.opType shouldBe "delete"
                db.close()
            }
        }

        test("addBooksToShelf upserts each junction appended after the current max and enqueues one create op per book") {
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0)) // existing member at sortOrder 0
                val repo = repo(db)

                val result = repo.addBooksToShelf(ShelfId("s1"), [BookId("b2"), BookId("b3")])

                result shouldBe AppResult.Success(2)
                // SERVER-SYNC-04: the optimistic row's id is a freshly-minted opaque value, not the
                // "$shelfId:$bookId" composite — look it up by the natural pair.
                val row2 = db.shelfBookDao().findByShelfAndBook("s1", "b2").shouldNotBeNull()
                row2.sortOrder shouldBe 1
                row2.id.isBlank() shouldBe false
                row2.id shouldNotBe "s1:b2"
                val row3 = db.shelfBookDao().findByShelfAndBook("s1", "b3").shouldNotBeNull()
                row3.sortOrder shouldBe 2
                val ops = db.pendingOperationV2Dao().nextDispatchable()
                ops.map { it.entityId }.toSet() shouldBe setOf("s1:b2", "s1:b3")
                ops.forEach { op ->
                    op.domainName shouldBe "shelf_books"
                    op.opType shouldBe "create"
                }
                db.close()
            }
        }

        test("addBooksToShelf counts the books it actually added, and skips the ones already there") {
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0))
                val repo = repo(db)

                val result = repo.addBooksToShelf(ShelfId("s1"), [BookId("b1"), BookId("b2")])

                result shouldBe AppResult.Success(1)
                // b1 keeps its original row — no duplicate, no re-sort.
                val kept = db.shelfBookDao().findByShelfAndBook("s1", "b1").shouldNotBeNull()
                kept.id shouldBe "s1:b1"
                kept.sortOrder shouldBe 0
                db.pendingOperationV2Dao().nextDispatchable().map { it.entityId } shouldBe ["s1:b2"]
                db.close()
            }
        }

        test("a book taken off a shelf, put back and taken off again is off the shelf") {
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0))
                val repo = repo(db)
                repo.removeBookFromShelf(ShelfId("s1"), BookId("b1"))

                repo.addBooksToShelf(ShelfId("s1"), [BookId("b1")]) shouldBe AppResult.Success(1)
                // The same row again, unacknowledged until the server answers.
                val back = db.shelfBookDao().liveForShelf("s1").single()
                back.id shouldBe "s1:b1"
                back.revision shouldBe 0

                repo.removeBookFromShelf(ShelfId("s1"), BookId("b1"))
                db.shelfBookDao().liveForShelf("s1").shouldBeEmpty()
                db.close()
            }
        }

        test("a book with a removed row and a live one on the shelf can still be taken off it") {
            // Earlier versions left such pairs behind when a book was put back on a shelf.
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0).copy(id = "a-removed", deletedAt = 200L))
                db.shelfBookDao().upsert(junction("s1", "b1", 0).copy(id = "b-live", revision = 0))
                val repo = repo(db)

                repo.addBooksToShelf(ShelfId("s1"), [BookId("b1")]) shouldBe AppResult.Success(0)
                repo.removeBookFromShelf(ShelfId("s1"), BookId("b1"))

                db.shelfBookDao().liveForShelf("s1").shouldBeEmpty()
                db.close()
            }
        }

        test("createShelf stays online — it dispatches to the RPC and enqueues nothing") {
            runTest {
                val db = createInMemoryTestDatabase()
                val service = mock<ShelfService>()
                everySuspend { service.createShelf(any(), any(), any()) } returns
                    AppResult.Success(
                        ShelfDto(
                            id = ShelfId("s-new"),
                            name = "New",
                            description = "",
                            isPrivate = false,
                            bookCount = 0,
                            updatedAt = 0L,
                        ),
                    )
                val repo = repo(db, service)

                val result = repo.createShelf("New", null, isPrivate = false)

                result.shouldBeInstanceOf<AppResult.Success<*>>()
                db.pendingOperationV2Dao().nextDispatchable().shouldBeEmpty()
                db.close()
            }
        }

        test("reorderBooks rewrites the local order and enqueues ONE op keyed by the shelf") {
            // This spec used to assert the opposite — that reorder stayed online and enqueued
            // nothing. It was the one shelf mutation that could not be performed on a train.
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0))
                db.shelfBookDao().upsert(junction("s1", "b2", 1))
                val repo = repo(db)

                val result = repo.reorderBooks(ShelfId("s1"), [BookId("b2"), BookId("b1")])

                result shouldBe AppResult.Success(Unit)
                db.shelfBookDao().findByShelfAndBook("s1", "b2")?.sortOrder shouldBe 0
                db.shelfBookDao().findByShelfAndBook("s1", "b1")?.sortOrder shouldBe 1

                val op = db.pendingOperationV2Dao().nextDispatchable().single()
                op.domainName shouldBe "shelf_books"
                // The bare shelf id, NOT "$shelfId:$bookId" — a permutation is the shelf's, not a
                // junction's, and a key with no colon cannot collide with a junction's.
                op.entityId shouldBe "s1"
                op.opType shouldBe "update"
                // The order itself rides in the payload, not the key — this is what the dispatcher
                // hands to `reorderShelfBooks`, and the assertion the old online-path spec made.
                op.payload shouldContain "\"b2\""
                val decoded = contractJson.decodeFromString<ShelfBookMutation>(op.payload)
                decoded.shouldBeInstanceOf<ShelfBookMutation.Reorder>()
                decoded.orderedBookIds shouldBe ["b2", "b1"]
                db.close()
            }
        }

        test("dragging repeatedly offline leaves one permutation queued, not one per drag") {
            // Every reorder carries the whole terminal order, so an earlier one has nothing left to
            // say. Without coalescing, a minute of tidying offline becomes a minute of round-trips.
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0))
                db.shelfBookDao().upsert(junction("s1", "b2", 1))
                db.shelfBookDao().upsert(junction("s1", "b3", 2))
                val repo = repo(db)

                repo.reorderBooks(ShelfId("s1"), [BookId("b2"), BookId("b1"), BookId("b3")])
                repo.reorderBooks(ShelfId("s1"), [BookId("b3"), BookId("b2"), BookId("b1")])

                // countDispatchable, NOT nextDispatchable: the latter returns one op per entity
                // (`WHERE rn = 1`, preserving per-entity FIFO), so it reads as 1 whether or not the
                // earlier op was coalesced away. Counting every queued row is what tells them apart.
                db.pendingOperationV2Dao().countDispatchable() shouldBe 1
                // And it is the LAST order, not the first.
                db.shelfBookDao().findByShelfAndBook("s1", "b3")?.sortOrder shouldBe 0
                db.shelfBookDao().findByShelfAndBook("s1", "b1")?.sortOrder shouldBe 2
                db.close()
            }
        }

        test("a reorder naming a book that has left the shelf leaves the others where they are") {
            // The offline cost of keying by shelf: a reorder can be composed before a removal and
            // drain after it. The local rewrite mirrors the server's tolerance rather than
            // restating it — books not named keep their positions, and an unknown id is skipped.
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0))
                db.shelfBookDao().upsert(junction("s1", "b2", 1))
                db.shelfBookDao().upsert(junction("s1", "b3", 2))
                val repo = repo(db)

                // "gone" holds index 0 and is skipped; b3 is named at index 1 and moves there.
                // b1 and b2 are not named at all, so whatever happens must not touch them — which
                // is only visible because b2 sits where the skipped id's index would land.
                repo.reorderBooks(ShelfId("s1"), [BookId("gone"), BookId("b3")])

                db.shelfBookDao().findByShelfAndBook("s1", "b3")?.sortOrder shouldBe 1
                db.shelfBookDao().findByShelfAndBook("s1", "b1")?.sortOrder shouldBe 0
                db.shelfBookDao().findByShelfAndBook("s1", "b2")?.sortOrder shouldBe 1
                db.close()
            }
        }

        test("a reorder does not disturb a tombstoned junction") {
            // Tombstones are still rows. Renumbering one would resurrect it into the shelf's order
            // the moment the tombstone was reconciled away.
            runTest {
                val db = createInMemoryTestDatabase()
                db.shelfBookDao().upsert(junction("s1", "b1", 0))
                db.shelfBookDao().upsert(junction("s1", "b2", 1))
                db.shelfBookDao().softDelete(id = "s1:b2", deletedAt = 123L, revision = 0)
                val repo = repo(db)

                repo.reorderBooks(ShelfId("s1"), [BookId("b2"), BookId("b1")])

                val dead = db.shelfBookDao().findByShelfAndBook("s1", "b2").shouldNotBeNull()
                dead.deletedAt shouldBe 123L
                dead.sortOrder shouldBe 1
                db.close()
            }
        }
    })

private fun repo(
    db: ListenUpDatabase,
    service: ShelfService = mock(),
): ShelfRepositoryImpl {
    val queue =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = PendingOperationSender { AppResult.Success(Unit) },
        )
    val offlineEditor =
        OfflineEditor(
            pendingQueue = queue,
            transactionRunner =
                object : TransactionRunner {
                    override suspend fun <R> atomically(block: suspend () -> R): R = block()
                },
            authSession = FakeAuthSession(userId = "u1"),
        )
    val userDao = mock<UserDao> { everySuspend { getCurrentUser() } returns null }
    return ShelfRepositoryImpl(
        dao = db.shelfDao(),
        shelfBookDao = db.shelfBookDao(),
        userDao = userDao,
        channel = RpcChannel.forTest(service),
        offlineEditor = offlineEditor,
        collectionBookDao = db.collectionBookDao(),
        imageStorage = stubImageStorage(),
    )
}
