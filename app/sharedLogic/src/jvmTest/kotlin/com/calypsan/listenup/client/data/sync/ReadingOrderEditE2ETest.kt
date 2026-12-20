package com.calypsan.listenup.client.data.sync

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
    })

private suspend fun ClientEngineScope.seedCosmere(vararg books: String): SeriesId {
    val cosmere = serverSeriesRepository.resolveOrCreate("Cosmere")
    books.forEach { id ->
        serverBookRepository.upsert(bookIn(cosmere, id)).shouldBeInstanceOf<AppResult.Success<*>>()
    }
    return cosmere
}

private suspend fun ClientEngineScope.localEntries(id: ReadingOrderId) =
    readingOrderRepository
        .observeReadingOrders()
        .first()
        .orders
        .single { it.id == id }
        .entries
        .map { it.id }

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
