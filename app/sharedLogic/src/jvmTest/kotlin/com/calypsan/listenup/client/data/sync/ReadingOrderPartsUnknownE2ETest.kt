package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.client.data.repository.unsyncedBook
import com.calypsan.listenup.client.data.sync.testing.ClientEngineScope
import com.calypsan.listenup.client.data.sync.testing.seedReaderOnServer
import com.calypsan.listenup.client.data.sync.testing.withClientSyncEngineAgainstServer
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

private val RO = ReadingOrderId("ro")

/**
 * An app that doesn't know parts of books, against a server that has them: the real sync engine and its real list of
 * domains. It has to go once this client knows parts; until then this client is that app.
 */
class ReadingOrderPartsUnknownE2ETest :
    FunSpec({
        test("no part or mark reaches an app that doesn't know them, live or on catch-up, and its order stays right") {
            withClientSyncEngineAgainstServer {
                val coast = serverSeriesRepository.resolveOrCreate("Lantern Coast")
                for (id in ["b1", "b2", "b3"]) {
                    val book =
                        bookIn(coast, id).copy(
                            chapters = [BookChapterPayload(id = "", title = "One", duration = 1_000, startTime = 0)],
                        )
                    serverBookRepository.upsert(book).shouldBeInstanceOf<AppResult.Success<*>>()
                    clientDatabase.bookDao().upsert(unsyncedBook(id))
                }
                seedReaderOnServer()
                val server = serverReadingOrderService
                server.createReadingOrder(RO, coast, "Mine").shouldSucceed()
                addBook("e1", "b1")
                addPart("p1")

                // On catch-up.
                engine.start(currentUserId = "u1")
                waitUntil { entriesHere() == ["e1"] }

                // Live: the book sent after the parts shows that they went by.
                addPart("p2")
                server.markReadingOrderPart(ReadingOrderEntryId("p2"), finishedAt = 5, countsFrom = null).shouldSucceed()
                addBook("e2", "b2")
                waitUntil { entriesHere() == ["e1", "e2"] }
                clientDatabase.readingOrderBookDao().liveForOrder(RO.value).map { it.bookId } shouldContainExactly ["b1", "b2"]

                // Its own rearrangement keeps the parts behind their neighbours.
                readingOrderRepository
                    .reorder(RO, ["e2", "e1"].map(::ReadingOrderEntryId))
                    .shouldBeInstanceOf<AppResult.Success<*>>()
                waitUntil { queue.observeQueueDepth().first() == 0 }
                queue.observeFailedOperations().first().shouldBeEmpty()
                sequenceOnServer() shouldContainExactly ["e2", "e1", "p1", "p2"]

                val fresh = openAnotherDevice()
                fresh.sync()
                fresh.sync()
                fresh.readingOrderRepository
                    .observeReadingOrders()
                    .first()
                    .orders
                    .single()
                    .entries
                    .map { it.id.value } shouldBe ["e2", "e1"]
            }
        }
    })

private suspend fun ClientEngineScope.addBook(
    entry: String,
    book: String,
) = serverReadingOrderService.addBookToReadingOrder(RO, BookId(book), ReadingOrderEntryId(entry)).shouldSucceed()

private suspend fun ClientEngineScope.addPart(entry: String) {
    val only = ReadingOrderPartChapter(number = 1, title = "One", startMs = 0)
    serverReadingOrderService
        .addReadingOrderPart(RO, ReadingOrderEntryId(entry), ReadingOrderPart(BookId("b3"), "Part", only, only))
        .shouldSucceed()
}

private suspend fun ClientEngineScope.entriesHere(): List<String> =
    readingOrderRepository
        .observeReadingOrders()
        .first()
        .orders
        .firstOrNull()
        ?.entries
        .orEmpty()
        .map { it.id.value }

private suspend fun ClientEngineScope.sequenceOnServer(): List<String> =
    (
        serverReadingOrderBookRepository.liveMembers(RO.value).map { it.id to it.position } +
            serverReadingOrderPartRepository.liveParts(RO.value).map { it.id to it.position }
    ).sortedBy { [_, position] -> position }
        .map { [id, _] -> id }

private fun AppResult<Unit>.shouldSucceed() = shouldBeInstanceOf<AppResult.Success<Unit>>()

private suspend fun waitUntil(predicate: suspend () -> Boolean) {
    withTimeout(30.seconds) {
        while (!predicate()) delay(20.milliseconds)
    }
}
