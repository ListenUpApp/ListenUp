package com.calypsan.listenup.client.domain.usecase.readingorder

import app.cash.turbine.test
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.readingorder.COSMERE
import com.calypsan.listenup.client.domain.readingorder.MEMBERSHIPS
import com.calypsan.listenup.client.domain.readingorder.choice
import com.calypsan.listenup.client.domain.readingorder.cosmereHierarchy
import com.calypsan.listenup.client.domain.readingorder.ultimate
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.test.SimulatedFailure
import com.calypsan.listenup.client.test.fake.FakeLoadedBookRepository
import com.calypsan.listenup.client.test.fake.FakeReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.SeriesId
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The shared pipeline behind every "what comes next": how it recovers, what it waits for, and what it skips. */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveFollowedReadingUseCaseTest :
    FunSpec({
        test("a failed read follows nothing, and is tried again while someone is still watching") {
            runTest {
                var reads = 0
                val hierarchy =
                    flow {
                        if (reads++ == 0) throw SimulatedFailure("boom")
                        emit(cosmereHierarchy())
                    }

                Rig(backgroundScope, hierarchy).observe().test {
                    awaitItem() shouldBe FollowedReading()
                    awaitItem().orders.single().order shouldBe ultimate
                }
            }
        }

        test("nothing is said until the player has read back its book, so a started one is never offered") {
            runTest {
                val rig = Rig(backgroundScope)
                rig.player.loaded.value = LoadedBook.Restoring

                rig.observe().test {
                    realDelay(200.milliseconds)
                    expectNoEvents()
                    rig.player.loaded.value = LoadedBook.Loaded("well", isPlaying = false, isFinished = false)
                    awaitItem().states shouldBe mapOf(BookId("well") to BookReadingState.InProgress)
                }
            }
        }

        test("a part in the player is in progress, and its book is not") {
            runTest {
                val rig = Rig(backgroundScope)
                rig.player.loaded.value =
                    LoadedBook.Loaded("well", isPlaying = true, isFinished = false, part = ReadingOrderEntryId("story"))

                rig.observe().test {
                    val reading = awaitItem()
                    reading.states shouldBe emptyMap()
                    reading.partStates shouldBe mapOf(ReadingOrderEntryId("story") to BookReadingState.InProgress)
                }
            }
        }

        test("a part of a finished book in the player is in progress too") {
            runTest {
                val rig = Rig(backgroundScope)
                rig.player.loaded.value =
                    LoadedBook.Loaded("well", isPlaying = true, isFinished = true, part = ReadingOrderEntryId("story"))

                rig.observe().first().partStates shouldBe
                    mapOf(ReadingOrderEntryId("story") to BookReadingState.InProgress)
            }
        }

        test("someone who comes back later never sees where the reader was when the last one left") {
            runTest {
                val rig = Rig(backgroundScope)
                rig.observe().first().states shouldBe emptyMap()
                // The pipeline keeps its own time on the dispatcher it reads on, so this waits on the wall clock.
                realDelay(5_500.milliseconds)

                val finished = mapOf(BookId("well") to BookReadingState.Finished(1))
                rig.orders.readingStates.value = finished
                rig.observe().first().states shouldBe finished
            }
        }

        test("a burst of synced books is not placed once each") {
            runTest {
                val books = ultimate.entries.map { it.bookId.value }
                val burstTaken = CompletableDeferred<Unit>()
                val firstAnswerDone = CompletableDeferred<Unit>()
                val asked = MutableStateFlow<List<Set<BookId>>>([])
                val hierarchy =
                    flow {
                        for (count in 1..books.size) {
                            emit(cosmereHierarchy(books.take(count).map { SeriesBookRef(COSMERE.value, it) }))
                            if (count == 1) asked.first { it.isNotEmpty() }
                        }
                        burstTaken.complete(Unit)
                        awaitCancellation()
                    }
                // The first answer is slow to let go, so the rest of the burst arrives while it is still held.
                val rig = Rig(backgroundScope, hierarchy, asked) { firstAnswerDone.await() }

                rig.observe().test {
                    withContext(Dispatchers.Default) { withTimeout(2.seconds) { burstTaken.await() } }
                    firstAnswerDone.complete(Unit)
                    asked.first { it.last().size == books.size }
                    // The last few may still be on their way when the first lets go, and are then placed on their own.
                    asked.value.size shouldBeLessThan books.size
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a change elsewhere in the library doesn't read the followed books again") {
            runTest {
                val hierarchy = MutableStateFlow(cosmereHierarchy())
                val asked = MutableStateFlow<List<Set<BookId>>>([])
                val rig = Rig(backgroundScope, hierarchy, asked)

                rig.observe().test {
                    awaitItem()
                    hierarchy.value =
                        SeriesHierarchy(
                            series = cosmereHierarchy().series + Series(SeriesId("discworld"), name = "Discworld"),
                            memberships = MEMBERSHIPS + SeriesBookRef("discworld", "mort"),
                        )
                    realDelay(200.milliseconds)
                    asked.value.size shouldBe 1
                }
            }
        }
    })

/** The pipeline over fakes, with `ultimate` followed on the Cosmere. */
private class Rig(
    scope: CoroutineScope,
    hierarchy: Flow<SeriesHierarchy> = flowOf(cosmereHierarchy()),
    /** The books each read of the reader's progress asked for. */
    asked: MutableStateFlow<List<Set<BookId>>> = MutableStateFlow([]),
    /** Holds up every read that is being cancelled. */
    beforeLettingGo: suspend () -> Unit = {},
) {
    val orders =
        FakeReadingOrderRepository(MutableStateFlow(ReadingOrders([ultimate], mapOf(COSMERE to ultimate.choice))))
    val player = FakeLoadedBookRepository()

    val observe =
        ObserveFollowedReadingUseCase(
            readingOrderRepository =
                object : ReadingOrderRepository by orders {
                    override fun observeReadingStates(bookIds: Set<BookId>): Flow<Map<BookId, BookReadingState>> =
                        orders
                            .observeReadingStates(bookIds)
                            .onStart { asked.update { it + setOf(bookIds) } }
                            .onCompletion { withContext(NonCancellable) { beforeLettingGo() } }
                },
            seriesRepository = mock<SeriesRepository> { every { observeHierarchy() } returns hierarchy },
            loadedBookRepository = player,
            scope = scope,
        )
}

/** Waits on the wall clock: the pipeline works on a real dispatcher, which virtual time doesn't wait for. */
private suspend fun realDelay(duration: Duration) = withContext(Dispatchers.Default) { delay(duration) }
