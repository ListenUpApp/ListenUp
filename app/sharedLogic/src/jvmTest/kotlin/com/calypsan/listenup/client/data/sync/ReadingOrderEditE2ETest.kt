package com.calypsan.listenup.client.data.sync

import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.readingorder.newBooksSince
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.data.sync.testing.AnotherDevice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSeriesPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.client.data.sync.testing.ClientEngineScope
import com.calypsan.listenup.client.data.sync.testing.withClientSyncEngineAgainstServer
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/** Reading orders edited offline, then drained to a real server in the same process. */
class ReadingOrderEditE2ETest :
    FunSpec({
        test("an order made, filled, rearranged, renamed and followed offline arrives whole") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1", "b2", "b3", "b4")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                readingOrderRepository.addBooks(id, ["b3", "b1", "b4", "b2"].map(::BookId)).value() shouldBe 4
                val entries = localEntries(id)
                readingOrderRepository.reorder(id, entries.reversed()).value()
                readingOrderRepository.removeEntry(id, entries.first()).value()
                readingOrderRepository.rename(id, "Ours").value()
                readingOrderRepository.choose(cosmere, ReadingOrderChoice.UserMade(id)).value()

                engine.start(currentUserId = "u1")
                waitUntilDrained()

                serverReadingOrderRepository.findLive(id.value).shouldNotBeNull().name shouldBe "Ours"
                serverReadingOrderBookRepository.liveMembers(id.value).map { it.bookId } shouldContainExactly
                    ["b2", "b4", "b1"]
                readingOrderRepository.followerCount(id) shouldBe 1
                waitUntil { clientDatabase.readingOrderBookDao().liveForOrder(id.value).all { it.revision > 0 } }
                localEntries(id) shouldContainExactly entries.drop(1).reversed()
            }
        }

        test("an order made and deleted offline never reaches the server") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                val _ = readingOrderRepository.addBooks(id, [BookId("b1")]).value()
                readingOrderRepository.choose(cosmere, ReadingOrderChoice.UserMade(id)).value()
                readingOrderRepository.delete(id).value()

                engine.start(currentUserId = "u1")
                waitUntilDrained()

                serverReadingOrderRepository.findAny(id.value).shouldBeNull()
                readingOrderRepository.followerCount(id).shouldBeNull()
            }
        }

        test("deleting a synced order takes its entries and follows on the server too") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1")
                engine.start(currentUserId = "u1")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                val _ = readingOrderRepository.addBooks(id, [BookId("b1")]).value()
                readingOrderRepository.choose(cosmere, ReadingOrderChoice.UserMade(id)).value()
                waitUntilDrained()

                readingOrderRepository.delete(id).value()
                waitUntilDrained()

                serverReadingOrderRepository.findLive(id.value).shouldBeNull()
                serverReadingOrderBookRepository.liveMembers(id.value).shouldBeEmpty()
                serverReadingOrderFollowRepository.liveFollowersOf(id.value).shouldBeEmpty()
            }
        }

        test("rearranging an order counts as a change on the maker's other device, and clears its new books there") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1", "b2")
                engine.start(currentUserId = "u1")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                readingOrderRepository.addBooks(id, ["b1", "b2"].map(::BookId)).value() shouldBe 2
                waitUntilDrained()
                val other = openAnotherDevice()
                other.sync()
                val before = other.order(id)
                val newcomer = bookAddedAt(before.lastChangedAt + 1)
                newBooks(before, newcomer).size shouldBe 1

                waitUntil { currentEpochMilliseconds() > before.lastChangedAt + 1 }
                readingOrderRepository.reorder(id, localEntries(id).reversed()).value()
                waitUntilDrained()
                other.sync()

                val after = other.order(id)
                after.books() shouldContainExactly ["b2", "b1"]
                after.lastChangedAt shouldBeGreaterThan before.lastChangedAt
                newBooks(after, newcomer).shouldBeEmpty()
            }
        }

        test("a book removed and put back offline returns to its place, after a rearrangement also still queued") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1", "b2", "b3", "b4")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                readingOrderRepository.addBooks(id, ["b1", "b2", "b3", "b4"].map(::BookId)).value() shouldBe 4
                readingOrderRepository.reorder(id, localEntries(id).reversed()).value()
                readingOrderRepository.removeEntry(id, localEntries(id).first()).value()
                readingOrderRepository.restoreBook(id, BookId("b4"), index = 0).value()

                engine.start(currentUserId = "u1")
                waitUntilDrained()

                val other = openAnotherDevice()
                other.sync()
                other.order(id).books() shouldContainExactly ["b4", "b3", "b2", "b1"]
            }
        }

        test("a book removed and put back offline, with nothing else queued behind it, returns to its place") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1", "b2", "b3")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                readingOrderRepository.addBooks(id, ["b1", "b2", "b3"].map(::BookId)).value() shouldBe 3
                readingOrderRepository.removeEntry(id, localEntries(id)[1]).value()
                readingOrderRepository.restoreBook(id, BookId("b2"), index = 1).value()

                engine.start(currentUserId = "u1")
                waitUntilDrained()

                val other = openAnotherDevice()
                other.sync()
                other.order(id).books() shouldContainExactly ["b1", "b2", "b3"]
            }
        }

        test("a book removed and added again offline is in the order once, at the end") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1", "b2", "b3")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                readingOrderRepository.addBooks(id, ["b1", "b2", "b3"].map(::BookId)).value() shouldBe 3
                readingOrderRepository.removeEntry(id, localEntries(id).first()).value()
                readingOrderRepository.addBooks(id, [BookId("b1")]).value() shouldBe 1

                engine.start(currentUserId = "u1")
                waitUntilDrained()

                val other = openAnotherDevice()
                other.sync()
                other.order(id).books() shouldContainExactly ["b2", "b3", "b1"]
            }
        }

        for ([index, book] in [0 to "b1", 1 to "b2", 2 to "b3"]) {
            test("a book put back at $index after the server took it out shows there on every device") {
                withClientSyncEngineAgainstServer {
                    val cosmere = seedCosmere("b1", "b2", "b3")
                    engine.start(currentUserId = "u1")
                    val id = readingOrderRepository.create(cosmere, "Mine").value()
                    readingOrderRepository.addBooks(id, ["b1", "b2", "b3"].map(::BookId)).value() shouldBe 3
                    waitUntilDrained()
                    val other = openAnotherDevice()
                    readingOrderRepository.removeEntry(id, localEntries(id)[index]).value()
                    waitUntilDrained()
                    other.sync()
                    other.order(id).books() shouldContainExactly ["b1", "b2", "b3"] - book

                    readingOrderRepository.restoreBook(id, BookId(book), index).value()
                    waitUntilDrained()
                    other.sync()

                    other.order(id).books() shouldContainExactly ["b1", "b2", "b3"]
                    waitUntil { localOrder(id).books() == listOf("b1", "b2", "b3") }
                }
            }
        }

        test("putting a book back keeps an entry the reader can't see in the order") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1", "hidden", "b2", "b3")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                val books = ["b1", "hidden", "b2", "b3"]
                readingOrderRepository.addBooks(id, books.map(::BookId)).value() shouldBe 4
                drainAll()
                // What losing access to the book does to its entry on this device. The server still has it.
                val hidden = localOrder(id).entries.single { it.bookId.value == "hidden" }
                clientDatabase.readingOrderBookDao().tombstoneByIds([hidden.id.value], now = 1)

                for ([index, book, expected] in [
                    Triple(0, "b1", ["b1", "hidden", "b2", "b3"]),
                    Triple(2, "b3", ["b1", "hidden", "b2", "b3"]),
                    Triple(1, "b2", ["b1", "b2", "hidden", "b3"]),
                ]) {
                    readingOrderRepository.removeEntry(id, localEntries(id)[index]).value()
                    readingOrderRepository.restoreBook(id, BookId(book), index).value()
                    localOrder(id).books() shouldContainExactly ["b1", "b2", "b3"]
                    drainAll()
                    serverReadingOrderBookRepository.liveMembers(id.value).map { it.bookId } shouldContainExactly expected
                }
            }
        }
    })

private suspend fun ClientEngineScope.seedCosmere(vararg books: String): SeriesId {
    val cosmere = serverSeriesRepository.resolveOrCreate("Cosmere")
    books.forEach { id ->
        serverBookRepository.upsert(bookIn(cosmere, id)).shouldBeInstanceOf<AppResult.Success<*>>()
    }
    return cosmere
}

private suspend fun ReadingOrderRepository.order(id: ReadingOrderId) = observeReadingOrders().first().orders.single { it.id == id }

private suspend fun ClientEngineScope.localOrder(id: ReadingOrderId) = readingOrderRepository.order(id)

private suspend fun ClientEngineScope.localEntries(id: ReadingOrderId) = localOrder(id).entries.map { it.id }

private suspend fun AnotherDevice.order(id: ReadingOrderId) = readingOrderRepository.order(id)

private fun ReadingOrder.books() = entries.map { it.bookId.value }

/** The nudge as the order's maker, the harness's user, would get it. */
private fun newBooks(
    order: ReadingOrder,
    book: BookListItem,
) = newBooksSince(order = order, subtreeBooks = [book], userId = "u1", isAdmin = false, canMake = true)

private fun bookAddedAt(epochMillis: Long) =
    BookListItem(
        id = BookId("new"),
        libraryId = LibraryId("test-library"),
        folderId = FolderId("test-folder"),
        title = "New",
        authors = [],
        narrators = [],
        duration = 1,
        coverPath = null,
        addedAt = Timestamp(epochMillis),
        updatedAt = Timestamp(epochMillis),
    )

/** Sends everything queued without the engine, so nothing is read back from the server. */
private suspend fun ClientEngineScope.drainAll() {
    while (queue.observeQueueDepth().first() > 0) {
        queue.drain().sent shouldBeGreaterThan 0
    }
}

/** Waits for the outbox to empty, and expects nothing in it to have been refused. */
private suspend fun ClientEngineScope.waitUntilDrained() {
    waitUntil { queue.observeQueueDepth().first() == 0 }
    queue.observeFailedOperations().first().shouldBeEmpty()
}

private suspend fun waitUntil(predicate: suspend () -> Boolean) {
    withTimeout(30.seconds) {
        while (!predicate()) delay(20.milliseconds)
    }
}

private fun <T> AppResult<T>.value(): T = shouldBeInstanceOf<AppResult.Success<T>>().data

private fun bookIn(
    series: SeriesId,
    id: String,
) = BookSyncPayload(
    id = id,
    libraryId = LibraryId("test-library"),
    folderId = FolderId("test-folder"),
    title = id,
    sortTitle = id,
    subtitle = null,
    description = null,
    publishYear = null,
    publisher = null,
    language = null,
    isbn = null,
    asin = null,
    abridged = false,
    explicit = false,
    totalDuration = 1_000L,
    cover = null,
    rootRelPath = "books/$id",
    inode = null,
    scannedAt = 1L,
    contributors = [],
    series = [BookSeriesPayload(id = series.value, name = "Cosmere", sequence = 1.0)],
    audioFiles = [],
    chapters = [],
    revision = 0L,
    updatedAt = 0L,
    createdAt = 0L,
    deletedAt = null,
)
