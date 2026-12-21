package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSeriesPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.client.data.repository.unsyncedBook
import com.calypsan.listenup.client.data.sync.testing.AnotherDevice
import com.calypsan.listenup.client.data.sync.testing.ClientEngineScope
import com.calypsan.listenup.client.data.sync.testing.seedReaderOnServer
import com.calypsan.listenup.client.data.sync.testing.withClientSyncEngineAgainstServer
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.readingorder.newBooksSince
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random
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
                seedReaderOnServer()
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

        test("an order made and deleted offline leaves nothing on the server, and nothing refused") {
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
                seedReaderOnServer()
                engine.start(currentUserId = "u1")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                val _ = readingOrderRepository.addBooks(id, [BookId("b1")]).value()
                readingOrderRepository.choose(cosmere, ReadingOrderChoice.UserMade(id)).value()
                waitUntilDrained()

                serverReadingOrderFollowRepository.countFollowers(id.value) shouldBe 1

                readingOrderRepository.delete(id).value()
                waitUntilDrained()

                serverReadingOrderRepository.findLive(id.value).shouldBeNull()
                serverReadingOrderBookRepository.liveMembers(id.value).shouldBeEmpty()
                serverReadingOrderFollowRepository.countFollowers(id.value) shouldBe 0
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
                readingOrderRepository.restoreBook(id, BookId("b4"), after = null).value()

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
                readingOrderRepository.restoreBook(id, BookId("b2"), after = localEntries(id).first()).value()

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

                    readingOrderRepository.restoreBook(id, BookId(book), localEntries(id).getOrNull(index - 1)).value()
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
                hide(id, "hidden")

                // Taking b1 out leaves nothing to say the hidden book came after it rather than first.
                for ([index, book, expected] in [
                    Triple(2, "b3", ["b1", "hidden", "b2", "b3"]),
                    Triple(1, "b2", ["b1", "hidden", "b2", "b3"]),
                    Triple(0, "b1", ["hidden", "b1", "b2", "b3"]),
                ]) {
                    readingOrderRepository.removeEntry(id, localEntries(id)[index]).value()
                    readingOrderRepository.restoreBook(id, BookId(book), localEntries(id).getOrNull(index - 1)).value()
                    localOrder(id).books() shouldContainExactly ["b1", "b2", "b3"]
                    drainAll()
                    serverBooks(id) shouldContainExactly expected
                }
            }
        }

        test("a book put back among books the reader can't see leaves each of those where it was") {
            withClientSyncEngineAgainstServer {
                val books = ["a", "h1", "b", "h2", "c", "d"]
                val cosmere = seedCosmere(*books.toTypedArray())
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                readingOrderRepository.addBooks(id, books.map(::BookId)).value() shouldBe 6
                drainAll()
                hide(id, "h1", "h2")
                val [_, b, c] = localEntries(id)

                readingOrderRepository.removeEntry(id, c).value()
                readingOrderRepository.restoreBook(id, BookId("c"), after = b).value()
                drainAll()

                serverBooks(id) shouldContainExactly books
            }
        }

        test("a short rearrangement replacing a fuller one still queued leaves this device and the server alike") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1", "b2", "b3", "b4")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                readingOrderRepository.addBooks(id, ["b1", "b2", "b3", "b4"].map(::BookId)).value() shouldBe 4
                drainAll()
                val entries = localEntries(id)

                readingOrderRepository.reorder(id, entries.reversed()).value()
                readingOrderRepository.reorder(id, [entries[1], entries[3]]).value()
                drainAll()

                localOrder(id).books() shouldContainExactly ["b2", "b1", "b4", "b3"]
                serverBooks(id) shouldContainExactly localOrder(id).books()
            }
        }

        test("a device that never saw a book taken out still knows the order changed then, and doesn't nudge again") {
            withClientSyncEngineAgainstServer {
                val cosmere = seedCosmere("b1", "b2")
                engine.start(currentUserId = "u1")
                val id = readingOrderRepository.create(cosmere, "Mine").value()
                readingOrderRepository.addBooks(id, ["b1", "b2"].map(::BookId)).value() shouldBe 2
                waitUntilDrained()
                val filledAt = serverReadingOrderRepository.findLive(id.value).shouldNotBeNull().updatedAt
                val newcomer = bookAddedAt(filledAt + 1)
                waitUntil { currentEpochMilliseconds() > filledAt + 1 }
                readingOrderRepository.removeEntry(id, localEntries(id).first()).value()
                waitUntilDrained()

                val fresh = openAnotherDevice()
                fresh.sync()

                fresh.order(id).lastChangedAt shouldBeGreaterThan filledAt
                newBooks(fresh.order(id), newcomer).shouldBeEmpty()
                waitUntil { localOrder(id).lastChangedAt == fresh.order(id).lastChangedAt }
            }
        }

        test("whatever is edited offline, beside books the reader can't see, this device and the server agree") {
            withClientSyncEngineAgainstServer {
                val visible = (1..8).map { "b$it" }
                val hidden = ["h1", "h2", "h3"]
                val cosmere = seedCosmere(*(visible + hidden).toTypedArray())
                val random = Random(seed = 962)
                repeat(60) { run ->
                    val id = readingOrderRepository.create(cosmere, "Order $run").value()
                    val start = (visible.shuffled(random).take(5) + hidden).shuffled(random)
                    readingOrderRepository.addBooks(id, start.map(::BookId)).value() shouldBe start.size
                    drainAll()
                    hide(id, "h1", "h2", "h3")

                    val log = mutableListOf("start $start")
                    repeat(3) {
                        repeat(random.nextInt(1, 6)) { log += editAtRandom(id, visible, random) }
                        drainAll()
                        withClue("run $run: $log") {
                            serverBooks(id) - hidden.toSet() shouldContainExactly localOrder(id).books()
                            serverBooks(id).filter { it in hidden } shouldContainExactlyInAnyOrder hidden
                        }
                    }
                }
            }
        }
    })

/** Makes one edit a reader could, chosen by [random], and says what it was. */
private suspend fun ClientEngineScope.editAtRandom(
    id: ReadingOrderId,
    books: List<String>,
    random: Random,
): String {
    val entries = localOrder(id).entries
    val missing = books - entries.map { it.bookId.value }.toSet()
    return when (random.nextInt(4)) {
        0 if missing.isNotEmpty() -> {
            val added = missing.shuffled(random).take(random.nextInt(1, 3))
            val _ = readingOrderRepository.addBooks(id, added.map(::BookId)).value()
            "add $added"
        }

        1 if entries.isNotEmpty() -> {
            val removed = entries.random(random)
            readingOrderRepository.removeEntry(id, removed.id).value()
            "remove ${removed.bookId.value}"
        }

        2 if missing.isNotEmpty() -> {
            val book = missing.random(random)
            val after = (entries + null).random(random)
            readingOrderRepository.restoreBook(id, BookId(book), after?.id).value()
            "restore $book after ${after?.bookId ?: "nothing"}"
        }

        else -> {
            val listed = entries.shuffled(random).take(random.nextInt(entries.size + 1))
            readingOrderRepository.reorder(id, listed.map { it.id }).value()
            "reorder ${listed.map { it.bookId.value }}"
        }
    }
}

/** What losing access to [books] does to their entries on this device. The server still has them. */
private suspend fun ClientEngineScope.hide(
    id: ReadingOrderId,
    vararg books: String,
) {
    val lost = localOrder(id).entries.filter { it.bookId.value in books }.map { it.id.value }
    lost.size shouldBe books.size
    clientDatabase.readingOrderBookDao().tombstoneByIds(lost, now = 1)
}

private suspend fun ClientEngineScope.serverBooks(id: ReadingOrderId) =
    serverReadingOrderBookRepository.liveMembers(id.value).map { it.bookId }

/** Puts [books] in a Cosmere series on the server, and on this device, where the reader sees them. */
private suspend fun ClientEngineScope.seedCosmere(vararg books: String): SeriesId {
    val cosmere = serverSeriesRepository.resolveOrCreate("Cosmere")
    books.forEach { id ->
        serverBookRepository.upsert(bookIn(cosmere, id)).shouldBeInstanceOf<AppResult.Success<*>>()
        clientDatabase.bookDao().upsert(unsyncedBook(id))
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

/** Book [id] as the server stores it, in [series]. */
internal fun bookIn(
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
