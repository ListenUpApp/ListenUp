package com.calypsan.listenup.client.presentation.history

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.activity.ListenSpan
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.client.domain.history.BookPlaces
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySpan
import com.calypsan.listenup.client.domain.history.ListeningHistory
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.history.buildListeningHistory
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import com.calypsan.listenup.client.playback.NoPartsOnRecord
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.playback.PlaybackStart
import com.calypsan.listenup.client.playback.PlayerSessionRig
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.playback.threeChapters
import com.calypsan.listenup.client.test.SimulatedFailure
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakeServerPlaces
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.ownDispatcher
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext

private const val BOOK = "book-1"

@OptIn(ExperimentalCoroutinesApi::class)
class ListeningHistoryViewModelTest :
    FunSpec({
        afterTest { Dispatchers.resetMain() }

        test("it is Loading until the history is read, then lists it") {
            historyTest {
                val vm = viewModel()
                vm.uiState.test {
                    awaitItem() shouldBe ListeningHistoryUiState.Loading
                    history.spans.value = [span("a", "2026-12-18T20:00:00Z")]

                    val ready = awaitReady()
                    ready.today shouldBe "2026-12-19"
                    ready.days.map { it.date } shouldBe ["2026-12-18"]
                    ready.totals shouldBe ListeningTotals(sittings = 1, listenedMs = 600_000L)
                    ready.openDay.shouldBeNull()
                    ready.opened.shouldBeNull()
                }
            }
        }

        test("it says which zone the days are counted in, and follows a change while it is open") {
            historyTest {
                history.spans.value = [span("a", "2026-12-18T20:00:00Z")]
                viewModel().uiState.test {
                    awaitReady().timeZone shouldBe TimeZone.UTC.id
                    history.zone.value = TimeZoneContext.System.get("Asia/Tokyo")
                    val inTokyo = awaitReady()
                    inTokyo.timeZone shouldBe "Asia/Tokyo"
                    inTokyo.days.map { it.date } shouldBe ["2026-12-19"]
                }
            }
        }

        test("no listening is Empty") {
            historyTest {
                history.spans.value = []
                viewModel().uiState.test { awaitState<ListeningHistoryUiState.Empty>() }
            }
        }

        test("while the library is still arriving, what is here so far is not shown as the whole history") {
            historyTest {
                val arriving = MutableStateFlow(true)
                history.spans.value = []
                viewModel(libraryArriving = arriving).uiState.test {
                    awaitItem() shouldBe ListeningHistoryUiState.Loading
                    expectNoEvents()
                    arriving.value = false
                    awaitState<ListeningHistoryUiState.Empty>()
                }
            }
        }

        test("a history that can't be read is an Error, and retry reads it again") {
            historyTest {
                history.failNext = SimulatedFailure("database busy")
                history.spans.value = [span("a", "2026-12-18T20:00:00Z")]
                val vm = viewModel()
                vm.uiState.test {
                    awaitState<ListeningHistoryUiState.Error>()
                    vm.retry()
                    awaitReady()
                    vm.retry()
                    expectNoEvents()
                    history.reads shouldBe 2
                }
            }
        }

        test("for one book, only that book is read") {
            historyTest {
                history.spans.value = [span("a", "2026-12-18T20:00:00Z")]
                viewModel(bookId = BOOK).uiState.test { awaitReady() }
                history.askedFor shouldBe BOOK
            }
        }

        test("it opens at the day asked for; a day without listening opens the nearest earlier one, else the nearest later") {
            historyTest {
                history.spans.value = [span("a", "2026-12-14T20:00:00Z"), span("b", "2026-12-17T20:00:00Z")]
                [
                    "2026-12-17" to "2026-12-17",
                    "2026-12-16" to "2026-12-14",
                    "2026-12-19" to "2026-12-17",
                    "2026-12-01" to "2026-12-14",
                ].forEach { [asked, opens] ->
                    viewModel(openAt = asked).uiState.test { awaitReady().openDay shouldBe opens }
                }
            }
        }

        test("a sitting opens and closes, and stays open when late sync joins an earlier listen to it") {
            historyTest {
                val opened = span("opened", "2026-12-18T20:15:00Z")
                history.spans.value = [opened]
                val vm = viewModel()
                vm.uiState.test {
                    awaitReady()
                    vm.open("opened")
                    awaitReady()
                        .opened
                        .shouldNotBeNull()
                        .sitting.key shouldBe "opened"

                    history.spans.value = [opened, span("late", "2026-12-18T20:00:00Z")]
                    awaitReady()
                        .opened
                        .shouldNotBeNull()
                        .sitting.key shouldBe "late"

                    vm.close()
                    awaitReady().opened.shouldBeNull()
                }
            }
        }

        test("a sitting whose listening is gone closes") {
            historyTest {
                history.spans.value = [span("a", "2026-12-18T20:00:00Z"), span("b", "2026-12-17T20:00:00Z")]
                val vm = viewModel()
                vm.uiState.test {
                    awaitReady()
                    vm.open("a")
                    awaitReady().opened.shouldNotBeNull()
                    history.spans.value = [span("b", "2026-12-17T20:00:00Z")]
                    awaitReady().opened.shouldBeNull()
                }
            }
        }

        test("playing from a place starts it at once and says so, with the way back") {
            historyTest {
                standsAt(150_000L)
                val vm = shownViewModel()
                vm.events.test {
                    vm.playFrom(place(40_000L), askFirst = false)

                    awaitItem().shouldBeInstanceOf<ListeningHistoryEvent.Jumped>().place shouldBe place(40_000L)
                    testScope.runCurrent()
                    startedAt() shouldBe [40_000L]
                }
            }
        }

        test("asked to ask first, a jump that would lose a place plays nothing until it is confirmed") {
            historyTest {
                standsAt(150_000L)
                val vm = shownViewModel()
                vm.events.test {
                    vm.playFrom(place(40_000L), askFirst = true)

                    awaitItem() shouldBe ListeningHistoryEvent.WouldLosePlace(place(40_000L), lost = place(150_000L))
                    testScope.runCurrent()
                    startedAt().shouldBeEmpty()

                    vm.playFrom(place(40_000L), askFirst = false)
                    awaitItem().shouldBeInstanceOf<ListeningHistoryEvent.Jumped>()
                    testScope.runCurrent()
                    startedAt() shouldBe [40_000L]
                }
            }
        }

        test("asked to ask first, a jump that loses nothing just plays") {
            historyTest {
                val vm = shownViewModel()
                vm.events.test {
                    vm.playFrom(place(40_000L), askFirst = true)

                    awaitItem().shouldBeInstanceOf<ListeningHistoryEvent.Jumped>()
                }
            }
        }

        test("a book waiting for review, or gone from the library, does not play, asked first or not") {
            historyTest {
                [listOf(BOOK_IN_LIBRARY.copy(isHeld = true)), emptyList()].forEach { books ->
                    history.books = books
                    val vm = shownViewModel()
                    vm.events.test {
                        vm.playFrom(place(40_000L), askFirst = false)
                        vm.playFrom(place(40_000L), askFirst = true)
                        testScope.runCurrent()
                        expectNoEvents()
                    }
                }
                startedAt().shouldBeEmpty()
            }
        }

        test("a book's row holds its totals, and none before the first real listen or when they can't be read") {
            historyTest {
                val totals = ListeningTotals(sittings = 23, listenedMs = 40_440_000L)
                history.totals.value = totals
                BookListeningViewModel(BOOK, history).totals.test {
                    (awaitItem() ?: awaitItem()) shouldBe totals
                    history.totals.value = null
                    awaitItem().shouldBeNull()
                }
                history.failNext = SimulatedFailure("database busy")
                BookListeningViewModel(BOOK, history).totals.test {
                    awaitItem().shouldBeNull()
                    expectNoEvents()
                }
            }
        }
    })

private suspend inline fun <reified T : ListeningHistoryUiState> ReceiveTurbine<ListeningHistoryUiState>.awaitState(): T {
    while (true) (awaitItem() as? T)?.let { return it }
}

private suspend fun ReceiveTurbine<ListeningHistoryUiState>.awaitReady(): ListeningHistoryUiState.Ready = awaitState()

private val BOOK_IN_LIBRARY =
    HistoryBook.InLibrary(BOOK, title = "Low Orbit", authorName = null, coverPath = null, coverHash = null, isHeld = false)

private val PLACES = BookPlaces(mapOf(BOOK to threeChapters))

private fun place(bookMs: Long) = PLACES.placeIn(BOOK, bookMs)

/** Ten minutes of the book. */
private fun span(
    id: String,
    startedAt: String,
): HistorySpan {
    val start = Instant.parse(startedAt).toEpochMilliseconds()
    return HistorySpan(
        id = id,
        listen = ListenSpan(userId = "u1", bookId = BOOK, startedAtMs = start, endedAtMs = start + 600_000L),
        startPositionMs = 0L,
        endPositionMs = 600_000L,
        speed = 1f,
        deviceLabel = null,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun historyTest(block: suspend HistoryRig.() -> Unit) =
    runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val rig = HistoryRig(this)
        try {
            rig.player.withBook(BOOK)
            runCurrent()
            rig.block()
        } finally {
            rig.player.close()
        }
    }

private class HistoryRig(
    val testScope: TestScope,
) {
    val history = FakeListeningHistoryRepository()
    val player = PlayerSessionRig(testScope)
    private val tracker =
        ProgressTracker(
            downloadRepository = FakeDownloadRepository(),
            positionRepository = player.positions,
            scope = player.scope,
            errorBus = ErrorBus(),
            saveDispatcher = player.scope.ownDispatcher,
        )
    private val jump =
        PlaceJump(
            session = player.session,
            progressTracker = tracker,
            positions = player.positions,
            server = FakeServerPlaces(),
            support = FakeServerSupport(),
            books = player.books,
            authSession = player.auth,
            partsOnRecord = NoPartsOnRecord,
        )

    fun viewModel(
        bookId: String? = null,
        openAt: String? = null,
        libraryArriving: Flow<Boolean> = MutableStateFlow(false),
    ) = ListeningHistoryViewModel(bookId, openAt, history, jump, libraryArriving)

    /** A view model whose history, with one sitting in it, is on the screen. */
    suspend fun shownViewModel(): ListeningHistoryViewModel {
        history.spans.value = [span("a", "2026-12-18T20:00:00Z")]
        return viewModel().also { vm -> vm.uiState.first { it is ListeningHistoryUiState.Ready } }
    }

    /** The listener's saved place in the book. */
    fun standsAt(positionMs: Long) =
        player.positions.setPosition(
            PlaybackPosition(
                bookId = BOOK,
                positionMs = positionMs,
                playbackSpeed = 1f,
                hasCustomSpeed = false,
                volumeBoostDb = 0f,
                hasCustomBoost = false,
                measuredGainDb = null,
                updatedAtMs = 1L,
                syncedAtMs = null,
                lastPlayedAtMs = 1L,
            ),
        )

    /** Where each load the player was given started. */
    fun startedAt(): List<Long> = player.engine.loads.map { [_, start] -> (start as PlaybackStart.At).positionMs }
}

/** A history made from [spans], or from [failNext] once. Nothing is read until [spans] is set. */
private class FakeListeningHistoryRepository : ListeningHistoryRepository {
    val spans = MutableStateFlow<List<HistorySpan>?>(null)
    val totals = MutableStateFlow<ListeningTotals?>(null)
    val zone = MutableStateFlow<TimeZone>(TimeZone.UTC)
    var books = [BOOK_IN_LIBRARY]
    var failNext: Throwable? = null
    var reads = 0
    var askedFor: String? = null

    override fun observe(bookId: String?): Flow<ListeningHistory> =
        read(
            combine(spans.filterNotNull(), zone) { spans, zone ->
                buildListeningHistory(
                    spans = spans,
                    books = books.associateBy { it.bookId },
                    places = PLACES,
                    thisDevice = DeviceInfo(),
                    zone = zone,
                    today = "2026-12-19",
                )
            },
        ).also { askedFor = bookId }

    override fun observeTotals(bookId: String): Flow<ListeningTotals?> = read(totals)

    override suspend fun placeIn(
        bookId: String,
        bookMs: Long,
    ): HistoryPlace = PLACES.placeIn(bookId, bookMs)

    private fun <T> read(source: Flow<T>): Flow<T> =
        flow {
            reads++
            failNext?.let { failure ->
                failNext = null
                throw failure
            }
            emitAll(source)
        }
}
