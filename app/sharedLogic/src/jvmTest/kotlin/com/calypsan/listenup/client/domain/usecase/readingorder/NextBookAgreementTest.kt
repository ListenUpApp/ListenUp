package com.calypsan.listenup.client.domain.usecase.readingorder

import app.cash.turbine.test
import com.calypsan.listenup.client.data.local.db.awaitItemMatching
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.home.HomeSlotPresenter
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModelRig
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeActivityRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeBookRatingRepository
import com.calypsan.listenup.client.test.fake.FakeHomeRepository
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.client.test.fake.positionFor
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Every place that suggests a next book, over one real database: they must all name the same one. */
@OptIn(ExperimentalCoroutinesApi::class)
class NextBookAgreementTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        test("with two orders followed and one of them being read, every suggestion is the other one's next book") {
            withRig { testScope ->
                seedCosmere()
                book("secret-history", "mistborn")
                order("alternate", "mistborn", "final-empire", "secret-history", "alloy")
                follow("cosmere", "ultimate")
                follow("mistborn", "alternate")
                listen("secret-history")
                val now = currentEpochMilliseconds() + 1_000
                finish("final-empire", at = now)

                val home = homeSlots(now)
                val upNext = observeUpNext().first { it.isNotEmpty() }.single().bookId
                val justFinished = home.slots().mapNotNull { (it as? HomeSlot.JustFinished)?.card?.next?.bookId }.first()
                val _ = home.dismissFinished("final-empire")
                val nothingInProgress =
                    home.slots().mapNotNull { (it as? HomeSlot.NothingInProgress)?.candidate?.bookId }.first()

                [upNext, justFinished, nothingInProgress, playerSuggestion(testScope)] shouldBe List(4) { "well" }
            }
        }
    })

/** [withUpNextRig], with the test's own scope for the player, which keeps its time on it. */
private fun withRig(block: suspend UpNextRoomRig.(TestScope) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            UpNextRoomRig(db, scope).block(this)
        } finally {
            db.closeAfterCancelling(scope)
        }
    }

private fun UpNextRoomRig.homeSlots(now: Long) =
    HomeSlotPresenter(
        loadedBooks = loadedBook,
        positions = positions,
        inbox = FakeInboxRepository(),
        nextInSeries = observeNextInSeries::invoke,
        books = books,
        ratings = FakeBookRatingRepository(),
        activities = FakeActivityRepository(),
        authSession = FakeAuthSession(userId = "me"),
        home = FakeHomeRepository(),
        nowMs = { now },
    )

/** The slot as a visit to Home decides it. The book in progress is left out, so that every kind of card can show. */
private fun HomeSlotPresenter.slots(): Flow<HomeSlot> =
    observe(
        continueListening = flowOf([]),
        isLibraryArriving = flowOf(false),
        decisionRuns = flowOf(0),
        dismissedHere = flowOf(emptyMap()),
    ).mapNotNull { it?.slot }

/** What the player offers when `final-empire` ends in it. */
private suspend fun UpNextRoomRig.playerSuggestion(testScope: TestScope): String? {
    val player = PlayerViewModelRig(testScope, storedBookId = "final-empire", observeNextInSeries = observeNextInSeries)
    try {
        player.s.withBook("final-empire")
        var suggested: String? = null
        player.vm.uiState.test {
            testScope.runCurrent()
            // It ends while it is loaded: a launch never restores a finished book.
            player.s.positions.setPosition(positionFor("final-empire", positionMs = 300_000, isFinished = true, finishedAtMs = 2_000))
            val ended = awaitItemMatching { (it as? PlayerUiState.Loaded)?.finished?.nextBook != null }
            suggested = (ended as PlayerUiState.Loaded).finished?.nextBook?.bookId
            cancelAndIgnoreRemainingEvents()
        }
        return suggested
    } finally {
        player.close()
    }
}
