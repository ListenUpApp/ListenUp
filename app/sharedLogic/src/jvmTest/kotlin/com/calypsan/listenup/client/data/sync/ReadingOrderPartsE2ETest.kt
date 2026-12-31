package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.client.data.local.db.ChapterEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.repository.unsyncedBook
import com.calypsan.listenup.client.data.sync.testing.AnotherDevice
import com.calypsan.listenup.client.data.sync.testing.ClientEngineScope
import com.calypsan.listenup.client.data.sync.testing.withClientSyncEngineAgainstServer
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.db.partMarksOnSave
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ChapterId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

private const val USER = "u1"
private const val STORY_MS = 1_200_000L
private const val STORIES = 4

/** Parts of books edited and marked offline, then drained to a real server in the same process. */
class ReadingOrderPartsE2ETest :
    FunSpec({
        test("a book and its parts, moved among each other and the book taken out offline, arrive in one sequence") {
            withClientSyncEngineAgainstServer {
                val id = readingOrderRepository.create(seedSaga("a", "tales"), "Mine").value()
                val _ = readingOrderRepository.addBooks(id, [BookId("tales"), BookId("a")]).value()
                val _ = readingOrderRepository.addParts(id, [story(1), story(2)]).value()
                val [tales, a, first] = entries(id)
                val second = entries(id).last()
                readingOrderRepository.reorder(id, [second, a, tales, first].map { it.id }).value()
                readingOrderRepository.removeEntry(id, tales.id).value()
                labels(id) shouldContainExactly ["Story 2", "a", "Story 1"]

                engine.start(currentUserId = USER)
                waitUntilDrained()

                elsewhere(id) shouldContainExactly ["Story 2", "a", "Story 1"]
                labels(id) shouldContainExactly ["Story 2", "a", "Story 1"]
            }
        }

        test("a book split into parts offline has them in its place on every device") {
            withClientSyncEngineAgainstServer {
                val id = readingOrderRepository.create(seedSaga("a", "tales", "b"), "Mine").value()
                val _ = readingOrderRepository.addBooks(id, ["a", "tales", "b"].map(::BookId)).value()
                val _ = readingOrderRepository.splitBook(id, entries(id)[1].id, [story(1), story(3)], keepsBook = true).value()

                engine.start(currentUserId = USER)
                waitUntilDrained()

                elsewhere(id) shouldContainExactly ["a", "tales", "Story 1", "Story 3", "b"]
            }
        }

        for ([case, changed, left] in [
            Triple("one of its parts", setOf(3), ["a", "tales", "Story 1", "b"]),
            Triple("all of its parts", setOf(1, 3), ["a", "tales", "b"]),
        ]) {
            test("a book split offline stays in its place, on every device, when the server refuses $case") {
                withClientSyncEngineAgainstServer {
                    val saga = seedSaga("a", "tales", "b")
                    val id = readingOrderRepository.create(saga, "Mine").value()
                    val _ = readingOrderRepository.addBooks(id, ["a", "tales", "b"].map(::BookId)).value()
                    drainAll()
                    // The server's chapters change while this device is away.
                    renamesOnServer(saga, changed)
                    val _ = readingOrderRepository.splitBook(id, entries(id)[1].id, [story(1), story(3)], keepsBook = false).value()
                    labels(id) shouldContainExactly ["a", "Story 1", "Story 3", "b"]

                    engine.start(currentUserId = USER)
                    waitUntil { queue.observeQueueDepth().first() == 0 }

                    queue.observeFailedOperations().first().size shouldBe changed.size
                    elsewhere(id) shouldContainExactly left
                    waitUntil { labels(id) == left }
                }
            }
        }

        test("a first add the server refuses leaves the rest of the sequence the same on both sides") {
            withClientSyncEngineAgainstServer {
                val saga = seedSaga("a", "tales")
                // On this device only, so the server can't put it in an order.
                clientDatabase.bookDao().upsert(unsyncedBook("unknown"))
                val id = readingOrderRepository.create(saga, "Mine").value()
                val _ = readingOrderRepository.addBooks(id, [BookId("unknown")]).value()
                val _ = readingOrderRepository.addParts(id, [story(1), story(2)]).value()
                val _ = readingOrderRepository.addBooks(id, [BookId("a")]).value()
                readingOrderRepository.reorder(id, entries(id).map { it.id }.reversed()).value()

                engine.start(currentUserId = USER)
                waitUntil { queue.observeQueueDepth().first() == 0 }

                queue.observeFailedOperations().first().size shouldBe 1
                elsewhere(id) shouldContainExactly ["a", "Story 2", "Story 1"]
                waitUntil { labels(id) == listOf("a", "Story 2", "Story 1") }
            }
        }

        test("a part taken out and put back offline is the same entry, in its place") {
            withClientSyncEngineAgainstServer {
                val id = readingOrderRepository.create(seedSaga("a", "tales"), "Mine").value()
                val _ = readingOrderRepository.addParts(id, [story(1), story(2), story(3)]).value()
                val [first, second, _] = entries(id)
                readingOrderRepository.removeEntry(id, second.id).value()
                readingOrderRepository.restorePart(id, second.id, after = first.id).value()

                engine.start(currentUserId = USER)
                waitUntilDrained()

                elsewhere(id) shouldContainExactly ["Story 1", "Story 2", "Story 3"]
                openAnotherDevice().run {
                    sync()
                    entriesOf(id)[1].id shouldBe second.id
                }
            }
        }

        test("a part marked before its add was sent is finished on the reader's other device") {
            withClientSyncEngineAgainstServer {
                val id = readingOrderRepository.create(seedSaga("tales"), "Mine").value()
                val [first, second] = readingOrderRepository.addParts(id, [story(1), story(2)]).value()
                val before = readingOrderRepository.markPartFinished(first).value()
                val _ = readingOrderRepository.markPartFinished(second).value()
                readingOrderRepository.setPartMark(first, before).value()

                engine.start(currentUserId = USER)
                waitUntilDrained()

                val other = openAnotherDevice()
                other.sync()
                val progress = other.progress(id)
                progress[first] shouldBe PartProgress.NotStarted
                progress[second].shouldBeInstanceOf<PartProgress.Finished>()
            }
        }

        test("a story skipped to its end offline is finished everywhere, unless it was marked as not finished since") {
            withClientSyncEngineAgainstServer {
                val id = readingOrderRepository.create(seedSaga("tales"), "Mine").value()
                val [first, second] = readingOrderRepository.addParts(id, [story(1), story(2)]).value()
                drainAll()
                positions(FakeServerSupport()).reachesTheEndOf(first, number = 1)
                positions(FakeServerSupport()).reachesTheEndOf(second, number = 2)
                delay(5.milliseconds)
                val since = currentEpochMilliseconds()
                serverReadingOrderService.markReadingOrderPart(first, finishedAt = since, countsFrom = null).value()
                serverReadingOrderService.markReadingOrderPart(first, finishedAt = null, countsFrom = null).value()

                engine.start(currentUserId = USER)
                waitUntilDrained()

                val other = openAnotherDevice()
                other.sync()
                val elsewhere = other.progress(id)
                elsewhere[first] shouldBe PartProgress.NotStarted
                elsewhere[second].shouldBeInstanceOf<PartProgress.Finished>()
                waitUntil {
                    val here = entries(id).filterIsInstance<ReadingOrderEntry.Part>()
                    readingOrderRepository.observePartProgress(here).first() == elsewhere
                }
            }
        }

        test("an undone start leaves no finish behind, though this device's clock is ahead of the server's") {
            withClientSyncEngineAgainstServer(partMarkClock = clockBehindBy(2.seconds)) {
                val id = readingOrderRepository.create(seedSaga("tales"), "Mine").value()
                val [first] = readingOrderRepository.addParts(id, [story(1)]).value()
                engine.start(currentUserId = USER)
                waitUntilDrained()
                val here = positions(FakeServerSupport())
                val startedAt = currentEpochMilliseconds()
                here.reachesTheEndOf(first, number = 1)
                val finishedAt = markHere(first)?.finishedAt.shouldNotBeNull()
                waitUntilDrained()
                // The server has given the finish a time of its own, and that has come back.
                waitUntil { markHere(first)?.finishedAt.let { it != null && it < finishedAt } }

                here.undoesStart(startedAt)
                waitUntilDrained()

                withClue("on this device") { waitUntil { markHere(first)?.finishedAt == null } }
                val other = openAnotherDevice()
                other.sync()
                other.progress(id)[first] shouldBe PartProgress.NotStarted
            }
        }

        test("an undone start leaves another device's finish alone, also one this device hadn't heard of") {
            withClientSyncEngineAgainstServer {
                val id = readingOrderRepository.create(seedSaga("tales"), "Mine").value()
                val [first] = readingOrderRepository.addParts(id, [story(1)]).value()
                drainAll()
                val earlier = currentEpochMilliseconds() - 60_000
                serverReadingOrderService.markReadingOrderPart(first, finishedAt = earlier, countsFrom = null).value()
                val here = positions(FakeServerSupport())
                val startedAt = currentEpochMilliseconds()
                here.reachesTheEndOf(first, number = 1)
                here.undoesStart(startedAt)

                engine.start(currentUserId = USER)
                waitUntilDrained()

                val other = openAnotherDevice()
                other.sync()
                other.progress(id)[first] shouldBe PartProgress.Finished(earlier)
                waitUntil { markHere(first)?.finishedAt == earlier }
            }
        }

        test("a story finished on two devices keeps its first day on both, whichever of them was offline") {
            withClientSyncEngineAgainstServer {
                val id = readingOrderRepository.create(seedSaga("tales"), "Mine").value()
                val [first] = readingOrderRepository.addParts(id, [story(1)]).value()
                drainAll()
                val here = positions(FakeServerSupport())
                val startedAt = currentEpochMilliseconds()
                here.reachesTheEndOf(first, number = 1)
                val firstDay = markHere(first)?.finishedAt.shouldNotBeNull()
                delay(20.milliseconds)
                val later = currentEpochMilliseconds()
                serverReadingOrderService.markReadingOrderPart(first, finishedAt = later, countsFrom = null).value()
                val other = openAnotherDevice()
                other.sync()
                other.progress(id)[first] shouldBe PartProgress.Finished(later)

                engine.start(currentUserId = USER)
                waitUntilDrained()

                other.sync()
                other.progress(id)[first] shouldBe PartProgress.Finished(firstDay)
                waitUntil { markHere(first).let { it?.finishedAt == firstDay && it.revision > 0 } }

                withClue("Undone, the other device's own finish is what is left") {
                    here.undoesStart(startedAt)
                    waitUntilDrained()
                    other.sync()
                    other.progress(id)[first] shouldBe PartProgress.Finished(later)
                    waitUntil { markHere(first)?.finishedAt == later }
                }
            }
        }

        test("discarding a book's progress clears its heard parts on the other device; an old app's leaves them") {
            withClientSyncEngineAgainstServer {
                val id = readingOrderRepository.create(seedSaga("tales"), "Mine").value()
                val [first] = readingOrderRepository.addParts(id, [story(1)]).value()
                hearsStoryOneOnServer()
                engine.start(currentUserId = USER)
                waitUntilDrained()
                waitUntil { clientDatabase.playbackPositionDao().get(BookId("tales")) != null }
                val other = openAnotherDevice()
                other.sync()
                other.progress(id)[first].shouldBeInstanceOf<PartProgress.Finished>()

                positions(FakeServerSupport(abilities = null)).discardProgress(BookId("tales")).value()
                waitUntilDrained()
                other.sync()
                other.progress(id)[first].shouldBeInstanceOf<PartProgress.Finished>()

                positions(FakeServerSupport()).discardProgress(BookId("tales")).value()
                waitUntilDrained()
                other.sync()
                other.progress(id)[first] shouldBe PartProgress.NotStarted
            }
        }

        test("whatever is edited offline, books and parts mixed, this device and the server agree") {
            withClientSyncEngineAgainstServer {
                val books = ["a", "b", "c", "d"]
                val saga = seedSaga(*(books + "tales").toTypedArray())
                val random = Random(seed = 1728)
                val other = openAnotherDevice()
                repeat(30) { run ->
                    val id = readingOrderRepository.create(saga, "Order $run").value()
                    val log = mutableListOf<String>()
                    repeat(3) {
                        repeat(random.nextInt(1, 6)) { log += editAtRandom(id, books, random) }
                        drainAll()
                        other.sync()
                        withClue("run $run: $log") {
                            other.entriesOf(id).map { it.id } shouldContainExactly entries(id).map { it.id }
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
    val current = entries(id)
    val whole = current.filterIsInstance<ReadingOrderEntry.WholeBook>()
    return when (random.nextInt(6)) {
        0 -> {
            val book = books.random(random)
            "add $book: ${readingOrderRepository.addBooks(id, [BookId(book)]).value()}"
        }

        1 -> {
            val number = random.nextInt(1, STORIES + 1)
            val _ = readingOrderRepository.addParts(id, [story(number)]).value()
            "add story $number"
        }

        2 if current.isNotEmpty() -> {
            val removed = current.random(random)
            readingOrderRepository.removeEntry(id, removed.id).value()
            "remove ${removed.label()}"
        }

        3 if current.any { it is ReadingOrderEntry.Part } -> {
            val part = current.filterIsInstance<ReadingOrderEntry.Part>().random(random)
            readingOrderRepository.removeEntry(id, part.id).value()
            val after = (current - part + null).random(random)
            readingOrderRepository.restorePart(id, part.id, after?.id).value()
            "put ${part.name} back after ${after?.label() ?: "nothing"}"
        }

        4 if whole.any { it.bookId.value == "tales" } -> {
            val keeps = random.nextBoolean()
            val tales = whole.first { it.bookId.value == "tales" }
            val _ = readingOrderRepository.splitBook(id, tales.id, [story(1), story(2)], keeps).value()
            "split, keeping the book: $keeps"
        }

        else -> {
            val _ = readingOrderRepository.addBooks(id, [BookId("tales")]).value()
            val listed = entries(id).shuffled(random)
            readingOrderRepository.reorder(id, listed.map { it.id }).value()
            "reorder ${listed.map { it.label() }}"
        }
    }
}

/** Puts [books] in a series on the server and on this device; `tales` has [STORIES] stories. */
private suspend fun ClientEngineScope.seedSaga(vararg books: String): SeriesId {
    val saga = serverSeriesRepository.resolveOrCreate("Saga")
    books.forEach { id ->
        val book = bookIn(saga, id)
        val stored = if (id == "tales") book.copy(totalDuration = STORIES * STORY_MS, chapters = chapters()) else book
        serverBookRepository.upsert(stored).shouldBeInstanceOf<AppResult.Success<*>>()
        clientDatabase.bookDao().upsert(unsyncedBook(id))
    }
    clientDatabase.chapterDao().upsertAll(
        chapters().map { ChapterEntity(ChapterId(it.id), BookId("tales"), it.title, it.duration, it.startTime) },
    )
    return saga
}

/** Gives the chapters with these [numbers] of `tales` another name on the server. */
private suspend fun ClientEngineScope.renamesOnServer(
    saga: SeriesId,
    numbers: Set<Int>,
) {
    val renamed = chapters().mapIndexed { index, chapter -> if (index + 1 in numbers) chapter.copy(title = "Renamed") else chapter }
    serverBookRepository
        .upsert(bookIn(saga, "tales").copy(totalDuration = STORIES * STORY_MS, chapters = renamed))
        .shouldBeInstanceOf<AppResult.Success<*>>()
}

private fun chapters() =
    (1..STORIES).map { number ->
        BookChapterPayload(id = "c$number", title = "Chapter $number", duration = STORY_MS, startTime = (number - 1) * STORY_MS)
    }

private fun story(number: Int): ReadingOrderPart {
    val only = ReadingOrderPartChapter(number = number, title = "Chapter $number", startMs = (number - 1) * STORY_MS)
    return ReadingOrderPart(BookId("tales"), name = "Story $number", first = only, last = only)
}

/** Another device played the first story to its end. */
private suspend fun ClientEngineScope.hearsStoryOneOnServer() {
    val event =
        ListeningEventSyncPayload(
            id = "heard",
            bookId = "tales",
            startPositionMs = 0,
            endPositionMs = STORY_MS,
            startedAt = 1_000,
            endedAt = 1_000 + STORY_MS,
            playbackSpeed = 1f,
            tz = "UTC",
            deviceLabel = null,
            revision = 0,
            updatedAt = 1,
            createdAt = 1,
            deletedAt = null,
        )
    serverListeningEventRepository.upsert(event, clientOpId = null, userId = USER).shouldBeInstanceOf<AppResult.Success<*>>()
    serverPlaybackPositionRepository
        .recordPosition(
            userId = USER,
            bookId = "tales",
            positionMs = STORY_MS,
            lastPlayedAt = 1_000 + STORY_MS,
            finished = false,
            playbackSpeed = 1f,
            currentChapterId = null,
        ).shouldBeInstanceOf<AppResult.Success<*>>()
}

private fun clockBehindBy(lag: Duration) =
    object : Clock {
        override fun now() = Clock.System.now() - lag
    }

/** What this device holds about the part [entryId]. */
private suspend fun ClientEngineScope.markHere(entryId: ReadingOrderEntryId) =
    clientDatabase.readingOrderPartMarkDao().findById("$USER:${entryId.value}")

/** The listener skips to the end of the story with this [number], the part [entryId]. */
private suspend fun PlaybackPositionRepository.reachesTheEndOf(
    entryId: ReadingOrderEntryId,
    number: Int,
) = savePlaybackState(
    BookId("tales"),
    PlaybackUpdate.PeriodicUpdate(
        positionMs = number * STORY_MS - 1,
        speed = 1f,
        readingOrderEntryId = entryId.value,
        reachesPartEnd = true,
    ),
).value()

/** The listener takes back the start they made at [startedAt], in a book that had no place before. */
private suspend fun PlaybackPositionRepository.undoesStart(startedAt: Long) =
    savePlaybackState(BookId("tales"), PlaybackUpdate.PutBack(place = null, jumpedAtMs = startedAt)).value()

private fun ClientEngineScope.positions(support: FakeServerSupport) =
    PlaybackPositionRepositoryImpl(
        dao = clientDatabase.playbackPositionDao(),
        partMarks = partMarksOnSave(clientDatabase, sentPartMarks),
        transactionRunner = RoomTransactionRunner(clientDatabase),
        pendingQueue = queue,
        authSession = FakeAuthSession(userId = USER),
        serverSupport = support,
        deviceInfo = { DeviceInfo(deviceName = "Test phone") },
    )

private suspend fun ReadingOrderRepository.entriesOf(id: ReadingOrderId) =
    observeReadingOrders()
        .first()
        .orders
        .single { it.id == id }
        .entries

private suspend fun ClientEngineScope.entries(id: ReadingOrderId) = readingOrderRepository.entriesOf(id)

private suspend fun ClientEngineScope.labels(id: ReadingOrderId) = entries(id).map { it.label() }

private suspend fun AnotherDevice.entriesOf(id: ReadingOrderId) = readingOrderRepository.entriesOf(id)

/** What a device that comes online now has in the order [id]: what the server holds. */
private suspend fun ClientEngineScope.elsewhere(id: ReadingOrderId): List<String> {
    val other = openAnotherDevice()
    other.sync()
    return other.entriesOf(id).map { it.label() }
}

private suspend fun AnotherDevice.progress(id: ReadingOrderId): Map<ReadingOrderEntryId, PartProgress> =
    readingOrderRepository.observePartProgress(entriesOf(id).filterIsInstance<ReadingOrderEntry.Part>()).first()

private fun ReadingOrderEntry.label() =
    when (this) {
        is ReadingOrderEntry.WholeBook -> bookId.value
        is ReadingOrderEntry.Part -> name
    }

/** Sends everything queued without the engine. */
private suspend fun ClientEngineScope.drainAll() {
    while (queue.observeQueueDepth().first() > 0) {
        val _ = queue.drain()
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
