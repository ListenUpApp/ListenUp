package com.calypsan.listenup.client.presentation.readingorder

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.playback.JumpRig
import com.calypsan.listenup.client.playback.MIN
import com.calypsan.listenup.client.playback.STORY_ENDS
import com.calypsan.listenup.client.playback.STORY_STARTS
import com.calypsan.listenup.client.playback.TALES_MS
import com.calypsan.listenup.client.playback.firstStory
import com.calypsan.listenup.client.playback.hears
import com.calypsan.listenup.client.playback.onRecord
import com.calypsan.listenup.client.playback.partSpec
import com.calypsan.listenup.client.playback.realPartsOnRecord
import com.calypsan.listenup.client.playback.tales
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.book
import com.calypsan.listenup.client.test.db.realReadingOrderRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.core.error.ErrorBus
import androidx.lifecycle.viewModelScope
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds

/** The sheet of a part, over real reading orders, listening and marks. */
class PartSheetViewModelTest :
    FunSpec({
        test("a part never started says what it is and how long") {
            sheetSpec {
                val sheet = sheet { true }
                sheet.name shouldBe "The Snow Queen"
                sheet.bookTitle shouldBe tales.value
                sheet.note shouldBe EntryNote.FromBook(tales.value)
                sheet.chapters shouldBe ShownChapters(1, 1)
                sheet.durationMs shouldBe STORY_ENDS - STORY_STARTS
                sheet.progress.shouldBeNull()
                sheet.play shouldBe PartPlayOffer.Play
                sheet.offersMark shouldBe true
            }
        }

        test("a part left partway continues") {
            sheetSpec {
                rig.hears(firstStory, to = 30 * MIN)
                rig.heard(5 * MIN)
                rig.pause()
                sheet { it.play == PartPlayOffer.Continue }.progress.shouldBeInstanceOf<EntryProgressUi.InProgress>()
            }
        }

        test("marking it as finished and Undo") {
            sheetSpec {
                val _ = sheet { true }
                viewModel.marked.test {
                    viewModel.markFinished(true)
                    val marked = awaitItem()
                    marked.isFinished shouldBe true
                    val finished = sheet { it.isFinished }
                    finished.finishedAtMs.shouldNotBeNull()
                    finished.play shouldBe PartPlayOffer.ListenAgain
                    finished.isFinishedWithBook shouldBe false

                    viewModel.undoMark(marked.undo)
                    sheet { !it.isFinished }.play shouldBe PartPlayOffer.Play
                }
            }
        }

        test("a finished part started again goes on, or starts over") {
            sheetSpec {
                val _ = sheet { true }
                viewModel.markFinished(true)
                val _ = sheet { it.isFinished }
                rig.idle(YEARS)
                rig.hears(firstStory, to = 30 * MIN)
                rig.pause()

                val sheet = sheet { it.play == PartPlayOffer.ContinueOrStartOver }
                sheet.isFinished shouldBe true
                rig.session.session.partPlay
                    .play(rig.onRecord(firstStory))
                rig.testScope.testScheduler.runCurrent()
                rig.player.positionMs.value shouldBe 30 * MIN
            }
        }

        test("with the whole book finished there is nothing to mark here") {
            sheetSpec {
                val _ = rig.positions.savePlaybackState(tales, PlaybackUpdate.BookFinished(TALES_MS))
                val sheet = sheet { it.isFinishedWithBook }
                sheet.offersMark shouldBe false
                sheet.canMark shouldBe false
                sheet.play shouldBe PartPlayOffer.ListenAgain
            }
        }

        test("a server that takes no marks keeps the row, and says why") {
            sheetSpec {
                val tooOld = FeatureAvailability.NeedsNewerServer(neededVersion = "2.0", serverVersion = "1.0", isAdmin = false)
                availabilities[ServerFeature.READING_ORDER_PARTS] = tooOld
                val sheet = sheet { it.marking == tooOld }
                sheet.offersMark shouldBe true
                sheet.canMark shouldBe false
            }
        }

        test("the sheet goes when the part leaves the order") {
            sheetSpec {
                val _ = sheet { true }
                rig.db.readingOrderPartDao().softDelete(firstStory.value, deletedAt = 5, revision = 2)
                withContext(Dispatchers.Default) {
                    withTimeout(10.seconds) { viewModel.uiState.first { it is PartSheetUiState.Gone } }
                }
            }
        }
    })

private class SheetRig(
    val rig: JumpRig,
    scope: CoroutineScope,
) {
    val availabilities = FakeFeatureAvailabilities()
    val viewModel =
        PartSheetViewModel(
            entryId = firstStory.value,
            readingOrders = realReadingOrderRepository(rig.db, FakeAuthSession(userId = "u1"), scope),
            books =
                FakeBookRepository(
                    [book(tales.value, "winter", sequence = null, year = null)],
                    mapOf(tales.value to [Chapter("one", "The Snow Queen", TALES_MS, 0)]),
                ),
            positions = rig.positions,
            partsOnRecord = realPartsOnRecord(rig.db),
            availabilities = availabilities,
            errorBus = ErrorBus(),
        )

    /** The sheet once it [isAsExpected]: Room answers off the test's own clock. */
    suspend fun sheet(isAsExpected: (PartSheetUiState.Ready) -> Boolean): PartSheetUiState.Ready =
        withContext(Dispatchers.Default) {
            withTimeout(10.seconds) {
                viewModel.uiState.filterIsInstance<PartSheetUiState.Ready>().first(isAsExpected)
            }
        }
}

/** The mark is dated by the real clock, so the rig's has to get past it. */
private const val YEARS = 200L * 365 * 24 * 60 * MIN

@OptIn(ExperimentalCoroutinesApi::class)
private fun sheetSpec(block: suspend SheetRig.() -> Unit) =
    partSpec {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Dispatchers.setMain(Dispatchers.Default)
        val sheet = SheetRig(this, scope)
        val watching = scope.launch { sheet.viewModel.uiState.collect {} }
        try {
            sheet.block()
        } finally {
            watching.cancel()
            sheet.viewModel.viewModelScope.coroutineContext.job
                .cancelAndJoin()
            scope.cancel()
            Dispatchers.resetMain()
        }
    }
