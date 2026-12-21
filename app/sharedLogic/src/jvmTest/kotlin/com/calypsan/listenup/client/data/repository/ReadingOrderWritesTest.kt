package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.core.currentEpochMilliseconds
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import io.kotest.matchers.shouldNotBe
import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.CollectionBookEntity
import com.calypsan.listenup.client.data.local.db.CollectionEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.PendingOperation
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

private const val ME = "me"
private val COSMERE = SeriesId("cosmere")
private val RO = ReadingOrderId("ro")

/** Making and editing reading orders offline, over real Room and the real outbox; only the server is a fake. */
class ReadingOrderWritesTest :
    FunSpec({
        // ── Make and rename ─────────────────────────────────────────────────────

        test("an order made offline is there at once, under its trimmed name, and queues its create") {
            withOrders {
                val id = repository.create(COSMERE, "  My order ").value()

                val order = orders().single()
                order.id shouldBe id
                order.seriesId shouldBe COSMERE
                order.name shouldBe "My order"
                order.createdBy shouldBe ME
                order.entries.shouldBeEmpty()
                order.lastChangedAt shouldBeGreaterThan 0
                db.readingOrderDao().revisionOf(id.value) shouldBe 0
                queued().single().entityId shouldBe id.value
                queuedLines() shouldContainExactly ["Create(seriesId=cosmere, name=My order)"]
            }
        }

        test("a name that is blank, too long or taken on the series is refused before anything is written") {
            withOrders {
                db.readingOrderDao().upsert(order("ro", name = "Ultimate  Order"))

                repository.create(COSMERE, "   ").error().shouldBeInstanceOf<ReadingOrderError.InvalidName>()
                repository.create(COSMERE, "x".repeat(81)).error().shouldBeInstanceOf<ReadingOrderError.InvalidName>()
                repository
                    .create(COSMERE, "ultimate order")
                    .error()
                    .shouldBeInstanceOf<ReadingOrderError.NameAlreadyExists>()

                orders().size shouldBe 1
                queued().shouldBeEmpty()
            }
        }

        test("a name is free when only a deleted order, or one on another series, has it") {
            withOrders {
                db.readingOrderDao().upsert(order("gone", name = "Mine", deletedAt = 5))
                db.readingOrderDao().upsert(order("elsewhere", name = "Mine", seriesId = "discworld"))

                val _ = repository.create(COSMERE, "Mine").value()
            }
        }

        test("making an order with nobody signed in fails, and writes nothing") {
            withOrders(userId = null) {
                repository.create(COSMERE, "Mine").shouldBeInstanceOf<AppResult.Failure>()

                orders().shouldBeEmpty()
                queued().shouldBeEmpty()
            }
        }

        test("a rename shows at once, keeps the server's revision, and two leave one op") {
            withOrders {
                db.readingOrderDao().upsert(order("ro", revision = 7))

                repository.rename(RO, "Second").value()
                repository.rename(RO, " Third ").value()

                val renamed = db.readingOrderDao().findById("ro").shouldNotBeNull()
                renamed.name shouldBe "Third"
                renamed.revision shouldBe 7
                renamed.updatedAt shouldBeGreaterThan 1
                queuedLines() shouldContainExactly ["Rename(name=Third)"]
            }
        }

        test("a rename is checked against the series' other orders, not against itself") {
            withOrders {
                db.readingOrderDao().upsert(order("ro", name = "Mine"))
                db.readingOrderDao().upsert(order("ro2", name = "Taken"))

                repository.rename(RO, " ").error().shouldBeInstanceOf<ReadingOrderError.InvalidName>()
                repository.rename(RO, "TAKEN").error().shouldBeInstanceOf<ReadingOrderError.NameAlreadyExists>()
                repository.rename(RO, "Mine ").value()
                queued().shouldBeEmpty()
                repository.rename(RO, "MINE").value()

                queuedLines() shouldContainExactly ["Rename(name=MINE)"]
            }
        }

        test("changing an order that is gone is NotFound, and queues nothing") {
            withOrders {
                db.readingOrderDao().upsert(order("ro", deletedAt = 5))

                [
                    repository.rename(RO, "New"),
                    repository.addBooks(RO, [BookId("b1")]),
                    repository.restoreBook(RO, BookId("b1"), after = null),
                    repository.removeEntry(RO, ReadingOrderEntryId("e1")),
                    repository.reorder(RO, [ReadingOrderEntryId("e1")]),
                ].forEach { it.error().shouldBeInstanceOf<ReadingOrderError.NotFound>() }

                queued().shouldBeEmpty()
            }
        }

        // ── Books ───────────────────────────────────────────────────────────────

        test("books go at the end in the order given, past removed ones, skipping those already in") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                db.readingOrderBookDao().upsert(entry("e1", "b1", position = 3))
                db.readingOrderBookDao().upsert(entry("e2", "b2", position = 8, deletedAt = 5))

                repository.addBooks(RO, ["b4", "b1", "b2", "b4", "b3"].map(::BookId)).value() shouldBe 3

                val live = db.readingOrderBookDao().liveForOrder("ro")
                live.map { it.bookId to it.position } shouldContainExactly
                    ["b1" to 3, "b4" to 9, "b2" to 10, "b3" to 11]
                live.drop(1).map { it.revision }.distinct() shouldContainExactly [0]
                queued().map { it.entityId } shouldContainExactly live.drop(1).map { it.syncId }
                repository.addBooks(RO, [BookId("b1")]).value() shouldBe 0
                queued().size shouldBe 3
            }
        }

        test("the server gets the books in the order they were added, though all were queued in one instant") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                val books = (1..30).map { "b$it" }

                val _ = repository.addBooks(RO, books.map(::BookId)).value()
                val _ = queue.drain()

                sent.map { (it.decoded() as ReadingOrderBookMutation.Add).bookId } shouldContainExactly books
            }
        }

        test("a held book refuses the whole request") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                holdForReview("held")

                repository
                    .addBooks(RO, [BookId("b1"), BookId("held")])
                    .error()
                    .shouldBeInstanceOf<BookError.HeldForReview>()

                orders().single().entries.shouldBeEmpty()
                queued().shouldBeEmpty()
            }
        }

        test("books are added all together or not at all") {
            withOrders(wrapEntryDao = ::RefusingSecondBook) {
                db.readingOrderDao().upsert(order("ro"))

                repository.addBooks(RO, [BookId("b1"), BookId("b2")]).shouldBeInstanceOf<AppResult.Failure>()

                orders().single().entries.shouldBeEmpty()
                queued().shouldBeEmpty()
            }
        }

        test("removing an entry keeps its revision and queues one op; an entry not in the order queues none") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                db.readingOrderBookDao().upsert(entry("e1", "b1", position = 0, revision = 6))
                db.readingOrderBookDao().upsert(entry("x1", "b1", position = 0, orderId = "other"))

                repository.removeEntry(RO, ReadingOrderEntryId("e1")).value()
                repository.removeEntry(RO, ReadingOrderEntryId("e1")).value()
                repository.removeEntry(RO, ReadingOrderEntryId("x1")).value()
                repository.removeEntry(RO, ReadingOrderEntryId("unknown")).value()

                val removed = db.readingOrderBookDao().findById("e1").shouldNotBeNull()
                removed.deletedAt.shouldNotBeNull()
                removed.revision shouldBe 6
                db
                    .readingOrderBookDao()
                    .findById("x1")
                    .shouldNotBeNull()
                    .deletedAt
                    .shouldBeNull()
                queuedLines() shouldContainExactly ["Remove(entryId=e1, readingOrderId=ro)"]
            }
        }

        // ── Rearranging ─────────────────────────────────────────────────────────

        test("a reorder leaves what it doesn't list behind the entry it followed, and tells the server all of it") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                ["a", "b", "c", "d"].forEachIndexed { i, id ->
                    db.readingOrderBookDao().upsert(entry(id, "book-$id", position = i * 2, revision = 4))
                }

                repository.reorder(RO, ["d", "ghost", "b", "d"].map(::ReadingOrderEntryId)).value()

                orders().single().entries.map { it.id.value } shouldContainExactly ["a", "d", "b", "c"]
                val rows = db.readingOrderBookDao().liveForOrder("ro")
                rows.map { it.position } shouldContainExactly [0, 1, 2, 3]
                rows.map { it.revision }.distinct() shouldContainExactly [4]
                queued().single().entityId shouldBe "ro"
                queuedLines() shouldContainExactly ["Reorder(readingOrderId=ro, orderedEntryIds=[a, d, b, c])"]
            }
        }

        test("a short rearrangement queued over a fuller one loses none of its moves") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                ["a", "b", "c", "d"].forEachIndexed { i, id ->
                    db.readingOrderBookDao().upsert(entry(id, "book-$id", position = i))
                }

                repository.reorder(RO, ["d", "c", "b", "a"].map(::ReadingOrderEntryId)).value()
                repository.reorder(RO, ["b", "d"].map(::ReadingOrderEntryId)).value()

                val here = orders().single().entries.map { it.id.value }
                here shouldContainExactly ["b", "a", "d", "c"]
                queuedLines() shouldContainExactly ["Reorder(readingOrderId=ro, orderedEntryIds=$here)"]
            }
        }

        test("rearranging twice leaves one op and counts as a change; rearranging nothing does neither") {
            withOrders {
                db.readingOrderDao().upsert(order("ro", revision = 7))
                ["a", "b", "c"].forEachIndexed { i, id ->
                    db.readingOrderBookDao().upsert(entry(id, "book-$id", position = i))
                }
                repository.reorder(RO, ["a", "b", "c"].map(::ReadingOrderEntryId)).value()
                queued().shouldBeEmpty()
                orders().single().lastChangedAt shouldBe 1

                repository.reorder(RO, ["c", "a", "b"].map(::ReadingOrderEntryId)).value()
                repository.reorder(RO, ["b", "c", "a"].map(::ReadingOrderEntryId)).value()

                queuedLines() shouldContainExactly ["Reorder(readingOrderId=ro, orderedEntryIds=[b, c, a])"]
                orders().single().lastChangedAt shouldBeGreaterThan 1
                db.readingOrderDao().revisionOf("ro") shouldBe 7
            }
        }

        // ── Putting a removed book back ─────────────────────────────────────────

        [
            Restored(after = null, books = ["gone", "b1", "b2", "b3"]),
            Restored(after = "e-b1", books = ["b1", "gone", "b2", "b3"]),
            Restored(after = "e-b3", books = ["b1", "b2", "b3", "gone"]),
            Restored(after = "e-was-here", books = ["b1", "b2", "b3", "gone"]),
        ].forEach { case ->
            test("a removed book put back after ${case.after ?: "nothing"} goes there under a new entry") {
                withOrders {
                    db.readingOrderDao().upsert(order("ro"))
                    ["b1", "b2", "b3"].forEachIndexed { i, book ->
                        db.bookDao().upsert(unsyncedBook(book))
                        db.readingOrderBookDao().upsert(entry("e-$book", book, position = i))
                    }
                    db.readingOrderBookDao().upsert(entry("e-gone", "gone", position = 1, deletedAt = 5))

                    repository.restoreBook(RO, BookId("gone"), case.after?.let(::ReadingOrderEntryId)).value()

                    val live = db.readingOrderBookDao().liveForOrder("ro")
                    live.map { it.bookId } shouldContainExactly case.books
                    live.single { it.bookId == "gone" }.syncId shouldNotBe "e-gone"
                    val ops = queued().map { it.decoded() as ReadingOrderBookMutation }
                    ops.first().shouldBeInstanceOf<ReadingOrderBookMutation.Add>().bookId shouldBe "gone"
                    // The server puts an added book last, so only elsewhere does it have to be told more.
                    ops.drop(1).map { (it as ReadingOrderBookMutation.Reorder).orderedEntryIds } shouldBe
                        if (case.books.last() == "gone") [] else [live.map { it.syncId }]
                }
            }
        }

        test("undoing a removal gives back the order as the reader sees it, with the books they can't see where they were") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                ["h", "a", "b"].forEachIndexed { i, book ->
                    if (book != "h") db.bookDao().upsert(unsyncedBook(book))
                    db.readingOrderBookDao().upsert(entry("e-$book", book, position = i))
                }

                repository.removeEntry(RO, ReadingOrderEntryId("e-b")).value()
                repository.restoreBook(RO, BookId("b"), after = ReadingOrderEntryId("e-a")).value()

                orders().single().entries.map { it.bookId.value } shouldContainExactly ["h", "a", "b"]
            }
        }

        test("a book put back among books the reader can't see leaves each of those where it was") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                ["a", "h1", "b", "h2", "c", "d"].forEachIndexed { i, book ->
                    if (!book.startsWith("h")) db.bookDao().upsert(unsyncedBook(book))
                    db.readingOrderBookDao().upsert(entry("e-$book", book, position = i))
                }

                repository.removeEntry(RO, ReadingOrderEntryId("e-c")).value()
                repository.restoreBook(RO, BookId("c"), after = ReadingOrderEntryId("e-b")).value()

                orders().single().entries.map { it.bookId.value } shouldContainExactly ["a", "h1", "b", "h2", "c", "d"]
            }
        }

        for (unseen in ["held", "hidden"]) {
            test("undoing a removal leaves a $unseen book where it was") {
                withOrders {
                    db.readingOrderDao().upsert(order("ro"))
                    val books = ["a", "h", "x", "b"]
                    books.forEachIndexed { i, book ->
                        if (book != "h" || unseen == "held") db.bookDao().upsert(unsyncedBook(book))
                        db.readingOrderBookDao().upsert(entry("e-$book", book, position = i))
                    }
                    if (unseen == "held") holdForReview("h")

                    repository.removeEntry(RO, ReadingOrderEntryId("e-x")).value()
                    repository.restoreBook(RO, BookId("x"), after = ReadingOrderEntryId("e-h")).value()

                    orders().single().entries.map { it.bookId.value } shouldContainExactly books
                    serverEntriesAfter(books.map { "e-$it" }) shouldContainExactly entriesOf(RO).map { it.value }
                }
            }
        }

        test("a book put back first goes before the others the reader sees, behind unseen ones that were in front") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                ["h", "a", "b"].forEachIndexed { i, book ->
                    if (book != "h") db.bookDao().upsert(unsyncedBook(book))
                    db.readingOrderBookDao().upsert(entry("e-$book", book, position = i))
                }

                repository.removeEntry(RO, ReadingOrderEntryId("e-a")).value()
                repository.restoreBook(RO, BookId("a"), after = null).value()

                orders().single().entries.map { it.bookId.value } shouldContainExactly ["h", "a", "b"]
            }
        }

        test("putting back a book that is already in the order does nothing") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                db.readingOrderBookDao().upsert(entry("e1", "b1", position = 0))
                db.readingOrderBookDao().upsert(entry("e2", "b2", position = 1))

                repository.restoreBook(RO, BookId("b2"), after = null).value()

                orders().single().entries.map { it.id.value } shouldContainExactly ["e1", "e2"]
                queued().shouldBeEmpty()
            }
        }

        test("a book held for review since it was removed isn't put back") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                holdForReview("held")

                repository
                    .restoreBook(RO, BookId("held"), after = null)
                    .error()
                    .shouldBeInstanceOf<BookError.HeldForReview>()

                orders().single().entries.shouldBeEmpty()
                queued().shouldBeEmpty()
            }
        }

        // ── When it last changed ────────────────────────────────────────────────

        test("adding, removing and putting back a book each count as a change to the order; doing nothing doesn't") {
            withOrders {
                val b1 = BookId("b1")

                suspend fun isChangedBy(edit: suspend () -> Unit): Boolean {
                    db.readingOrderDao().upsert(order("ro", revision = 7))
                    edit()
                    db.readingOrderDao().revisionOf("ro") shouldBe 7
                    return orders().single().lastChangedAt > 1
                }

                isChangedBy { repository.addBooks(RO, [b1]).value() shouldBe 1 } shouldBe true
                isChangedBy { repository.addBooks(RO, [b1]).value() shouldBe 0 } shouldBe false
                isChangedBy { repository.restoreBook(RO, b1, after = null).value() } shouldBe false
                val entry = entriesOf(RO).single()
                isChangedBy { repository.removeEntry(RO, entry).value() } shouldBe true
                isChangedBy { repository.removeEntry(RO, entry).value() } shouldBe false
                isChangedBy { repository.restoreBook(RO, b1, after = null).value() } shouldBe true
            }
        }

        test("an edit never moves the time of change back, though this device's clock is behind the server's") {
            withOrders {
                val ahead = currentEpochMilliseconds() + 3_600_000
                db.readingOrderDao().upsert(order("ro").copy(updatedAt = ahead))

                repository.addBooks(RO, [BookId("b1")]).value() shouldBe 1

                orders().single().lastChangedAt shouldBe ahead
            }
        }

        // ── Delete ──────────────────────────────────────────────────────────────

        test("deleting takes the order, its entries and my follows of it, keeping their revisions") {
            withOrders {
                db.readingOrderDao().upsert(order("ro", revision = 7))
                db.readingOrderBookDao().upsert(entry("e1", "b1", position = 0, revision = 6))
                db.readingOrderFollowDao().upsert(follow("cosmere", "ro", revision = 5))
                db.readingOrderFollowDao().upsert(follow("mistborn", "ro", revision = 4))
                db.readingOrderFollowDao().upsert(follow("discworld", "other", revision = 3))

                repository.delete(RO).value()

                val snapshot = repository.observeReadingOrders().first()
                snapshot.orders.shouldBeEmpty()
                snapshot.choices.keys shouldBe setOf(SeriesId("discworld"))
                db.readingOrderDao().revisionOf("ro") shouldBe 7
                val entry = db.readingOrderBookDao().findById("e1").shouldNotBeNull()
                entry.deletedAt.shouldNotBeNull()
                entry.revision shouldBe 6
                db.readingOrderFollowDao().revisionOf("me:cosmere") shouldBe 5
                queuedLines() shouldContainExactly ["Delete"]

                repository.delete(RO).value()
                queued().size shouldBe 1
            }
        }

        test("of an order made, filled, followed and deleted before it was sent, only the delete is left") {
            withOrders {
                val id = repository.create(COSMERE, "Mine").value()
                val _ = repository.addBooks(id, [BookId("b1"), BookId("b2")]).value()
                repository.choose(COSMERE, ReadingOrderChoice.UserMade(id)).value()
                repository.rename(id, "Ours").value()
                repository.reorder(id, entriesOf(id).reversed()).value()

                repository.delete(id).value()

                // The app may have died after sending the create, before it could record that.
                queuedLines() shouldContainExactly ["Clear(seriesId=cosmere)", "Delete"]
                val snapshot = repository.observeReadingOrders().first()
                snapshot.orders.shouldBeEmpty()
                snapshot.choices shouldBe emptyMap()
            }
        }

        test("a create the server refused goes with its order, dead letter and all") {
            withOrders {
                val id = repository.create(COSMERE, "Mine").value()
                answer = { AppResult.Failure(ReadingOrderError.NameAlreadyExists()) }
                val _ = queue.drain()

                repository.delete(id).value()

                queued().shouldBeEmpty()
                deadLetters().shouldBeEmpty()
            }
        }

        test("an add still being retried isn't sent after its order's delete") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                val _ = repository.addBooks(RO, [BookId("b1")]).value()
                answer = { AppResult.Failure(TransportError.Server5xx(statusCode = 503)) }
                val _ = queue.drain()
                sent.clear()

                repository.delete(RO).value()
                answer = { AppResult.Success(Unit) }
                val _ = queue.drain()

                sent.map { it.decoded() } shouldContainExactly [ReadingOrderMutation.Delete]
                queued().shouldBeEmpty()
                deadLetters().shouldBeEmpty()
            }
        }

        test("a create that may have landed is sent again before the delete, and its books are not") {
            withOrders {
                val id = repository.create(COSMERE, "Mine").value()
                val _ = repository.addBooks(id, [BookId("b1")]).value()
                answer = { AppResult.Failure(TransportError.OutcomeUnknown()) }
                val _ = queue.drain()

                repository.delete(id).value()

                queuedLines() shouldContainExactly ["Create(seriesId=cosmere, name=Mine)", "Delete"]
            }
        }

        test("a follow still queued becomes a clear, so an earlier choice doesn't come back") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                db.readingOrderFollowDao().upsert(follow("cosmere", orderId = null, revision = 5))
                repository.choose(COSMERE, ReadingOrderChoice.UserMade(RO)).value()

                repository.delete(RO).value()

                queuedLines() shouldContainExactly ["Clear(seriesId=cosmere)", "Delete"]
            }
        }

        test("deleting one order leaves what is queued about another") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                db.readingOrderDao().upsert(order("ro2", name = "Other"))
                val _ = repository.addBooks(ReadingOrderId("ro2"), [BookId("b1")]).value()
                repository.rename(ReadingOrderId("ro2"), "Another").value()

                repository.delete(RO).value()

                queued().size shouldBe 3
            }
        }

        test("a delete asked for while the create is being sent waits, then tells the server") {
            withOrders {
                val id = repository.create(COSMERE, "Mine").value()
                val sending = CompletableDeferred<Unit>()
                val reply = CompletableDeferred<Unit>()
                answer = {
                    sending.complete(Unit)
                    reply.await()
                    AppResult.Success(Unit)
                }
                val drain = scope.launch { val _ = queue.drain() }
                sending.await()

                val delete = scope.async { repository.delete(id) }
                scope.testScheduler.runCurrent()
                reply.complete(Unit)
                delete.await().value()
                drain.join()

                queuedLines() shouldContainExactly ["Delete"]
            }
        }

        test("a delete asked for during a drain happens though whoever asked has gone by then") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                repository.rename(RO, "Second").value()
                val sending = CompletableDeferred<Unit>()
                val reply = CompletableDeferred<Unit>()
                answer = {
                    sending.complete(Unit)
                    reply.await()
                    AppResult.Success(Unit)
                }
                val drain = scope.launch { val _ = queue.drain() }
                sending.await()

                val screen = scope.launch { val _ = repository.delete(RO) }
                scope.testScheduler.runCurrent()
                screen.cancelAndJoin()
                reply.complete(Unit)
                drain.join()
                scope.coroutineContext.job.children
                    .toList()
                    .joinAll()

                orders().shouldBeEmpty()
                queuedLines() shouldContainExactly ["Delete"]
            }
        }

        for ([who, nextUser] in ["nobody is" to null, "somebody else is" to "jess"]) {
            test("a delete still waiting for a drain does nothing, and complains of nothing, once $who signed in") {
                withOrders {
                    db.readingOrderDao().upsert(order("ro"))
                    repository.rename(RO, "Second").value()

                    val result = deleteWhileSending { authSession.getUserIdResult = nextUser }

                    result.value()
                    orders().single().name shouldBe "Second"
                    queuedLines().shouldBeEmpty()
                }
            }
        }

        test("a delete still waiting when a sign-out wipes the library queues nothing, though the user isn't cleared yet") {
            withOrders {
                db.readingOrderDao().upsert(order("ro"))
                repository.rename(RO, "Second").value()

                val result = deleteWhileSending { db.readingOrderDao().deleteAll() }

                result.value()
                queuedLines().shouldBeEmpty()
            }
        }

        test("a delete that can't be stored leaves the order and its queued ops as they were") {
            withOrders(wrapEntryDao = ::RefusingRemovals) {
                val id = repository.create(COSMERE, "Mine").value()
                val _ = repository.addBooks(id, [BookId("b1")]).value()
                val before = queuedLines()

                repository.delete(id).shouldBeInstanceOf<AppResult.Failure>()

                orders().single().entries.size shouldBe 1
                queuedLines() shouldContainExactly before
            }
        }

        // ── Followers ───────────────────────────────────────────────────────────

        test("the follower count is the server's, or null when it can't say") {
            withOrders {
                followers = { AppResult.Success(3) }
                repository.followerCount(RO) shouldBe 3
                followers = { AppResult.Failure(ReadingOrderError.NotFound()) }
                repository.followerCount(RO).shouldBeNull()
                // What a server without the method looks like from here.
                followers = { error("no such method") }
                repository.followerCount(RO).shouldBeNull()
            }
        }
    })

private data class Restored(
    val after: String?,
    val books: List<String>,
)

private class OrdersRig(
    val db: ListenUpDatabase,
    val scope: TestScope,
    userId: String?,
    wrapEntryDao: (ReadingOrderBookDao) -> ReadingOrderBookDao,
) {
    var answer: suspend (PendingOperation) -> AppResult<Unit> = { AppResult.Success(Unit) }
    var followers: suspend () -> AppResult<Int> = { AppResult.Success(0) }
    val sent = mutableListOf<PendingOperation>()

    // The clock stands still: ops must go out in the order queued all the same.
    val queue =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { op ->
                sent += op
                answer(op)
            },
            nowMillis = { 1_000 },
            transactionRunner = RoomTransactionRunner(db),
        )
    val authSession = FakeAuthSession(userId = userId)
    val repository =
        ReadingOrderRepositoryImpl(
            orderDao = db.readingOrderDao(),
            entryDao = wrapEntryDao(db.readingOrderBookDao()),
            followDao = db.readingOrderFollowDao(),
            publicProfileDao = db.publicProfileDao(),
            playbackPositionDao = db.playbackPositionDao(),
            offlineEditor = OfflineEditor(queue, RoomTransactionRunner(db), authSession),
            authSession = authSession,
            collectionBookDao = db.collectionBookDao(),
            channel = RpcChannel.forTest(CountingService { followers() }),
            appScope = scope,
        )

    suspend fun orders() = repository.observeReadingOrders().first().orders

    suspend fun entriesOf(id: ReadingOrderId) = orders().single { it.id == id }.entries.map { it.id }

    suspend fun queued() = queue.observePendingOperations().first()

    suspend fun queuedLines() = queued().map { it.decoded().toString() }

    /**
     * Deletes the order while a drain is sending, so it has to wait, and does [meanwhile] once the delete knows who
     * asked for it and before the drain ends.
     */
    suspend fun deleteWhileSending(meanwhile: suspend () -> Unit): AppResult<Unit> {
        val sending = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<Unit>()
        answer = {
            sending.complete(Unit)
            reply.await()
            AppResult.Success(Unit)
        }
        val drain = scope.launch { val _ = queue.drain() }
        sending.await()
        val reads = authSession.userIdReads.value
        val delete = scope.async { repository.delete(RO) }
        authSession.userIdReads.first { it > reads }
        meanwhile()
        reply.complete(Unit)
        drain.join()
        return delete.await()
    }

    /** What a server whose order holds the entries [start] makes of everything queued, by the rules it applies. */
    suspend fun serverEntriesAfter(start: List<String>): List<String> =
        queued().map { it.decoded() }.fold(start) { entries, op ->
            when (op) {
                is ReadingOrderBookMutation.Add -> entries + op.entryId
                is ReadingOrderBookMutation.Remove -> entries - op.entryId
                is ReadingOrderBookMutation.Reorder -> ReadingOrderArrangement.arrange(entries, op.orderedEntryIds)
                else -> entries
            }
        }

    suspend fun deadLetters() = queue.observeFailedOperations().first()

    suspend fun holdForReview(bookId: String) {
        db.collectionDao().upsert(
            CollectionEntity(id = "inbox", libraryId = "lib", ownerId = ME, name = "Inbox", isInbox = true, updatedAt = 1),
        )
        db.collectionBookDao().upsert(CollectionBookEntity("inbox", bookId, syncId = "held-$bookId", createdAt = 1))
    }
}

private fun withOrders(
    userId: String? = ME,
    wrapEntryDao: (ReadingOrderBookDao) -> ReadingOrderBookDao = { it },
    block: suspend OrdersRig.() -> Unit,
) = runTest {
    val db = createInMemoryTestDatabase()
    try {
        OrdersRig(db, scope = this, userId, wrapEntryDao).block()
    } finally {
        db.close()
    }
}

/** A disk that fails on the second book of an add. */
private class RefusingSecondBook(
    private val delegate: ReadingOrderBookDao,
) : ReadingOrderBookDao by delegate {
    override suspend fun upsert(member: ReadingOrderBookEntity) {
        check(member.bookId != "b2") { "disk full" }
        delegate.upsert(member)
    }
}

/** A disk that fails when an order's entries are removed. */
private class RefusingRemovals(
    private val delegate: ReadingOrderBookDao,
) : ReadingOrderBookDao by delegate {
    override suspend fun tombstoneAllOfOrder(
        readingOrderId: String,
        now: Long,
    ): Unit = error("disk full")
}

private class CountingService(
    private val count: suspend () -> AppResult<Int>,
) : ReadingOrderService by mock<ReadingOrderService>() {
    override suspend fun followerCount(id: ReadingOrderId): AppResult<Int> = count()
}

private fun <T> AppResult<T>.value(): T = shouldBeInstanceOf<AppResult.Success<T>>().data

private fun AppResult<*>.error() = shouldBeInstanceOf<AppResult.Failure>().error

private fun PendingOperation.decoded(): Any =
    when (domainName) {
        OutboxChannels.ReadingOrders.name -> contractJson.decodeFromString<ReadingOrderMutation>(payload)
        OutboxChannels.ReadingOrderBooks.name -> contractJson.decodeFromString<ReadingOrderBookMutation>(payload)
        else -> contractJson.decodeFromString<ReadingOrderFollowMutation>(payload)
    }

private fun order(
    id: String,
    name: String = "Ultimate",
    seriesId: String = "cosmere",
    revision: Long = 1,
    deletedAt: Long? = null,
) = ReadingOrderEntity(
    id = id,
    seriesId = seriesId,
    name = name,
    createdBy = ME,
    revision = revision,
    createdAt = 1,
    updatedAt = 1,
    deletedAt = deletedAt,
)

private fun entry(
    id: String,
    book: String,
    position: Int,
    orderId: String = "ro",
    revision: Long = 1,
    deletedAt: Long? = null,
) = ReadingOrderBookEntity(
    readingOrderId = orderId,
    bookId = book,
    syncId = id,
    position = position,
    revision = revision,
    createdAt = 1,
    deletedAt = deletedAt,
)

private fun follow(
    seriesId: String,
    orderId: String?,
    revision: Long,
) = ReadingOrderFollowEntity(
    id = "$ME:$seriesId",
    seriesId = seriesId,
    choice = if (orderId == null) "PUBLICATION" else "ORDER",
    readingOrderId = orderId,
    revision = revision,
    createdAt = 1,
    updatedAt = 1,
)
