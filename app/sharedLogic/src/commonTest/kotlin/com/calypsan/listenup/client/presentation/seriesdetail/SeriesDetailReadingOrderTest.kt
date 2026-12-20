package com.calypsan.listenup.client.presentation.seriesdetail

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.repository.SeriesLineageResolver
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.client.test.fake.FakeReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * A series page's reading order: what it lists, what it offers, what Continue resumes, and following an order
 * with Undo. Over one small Cosmere library:
 *
 * cosmere ─┬─ mistborn ─┬─ era1 (final-empire, well)
 *          │            ├─ era2 (alloy)
 *          │            └─ secret-history
 *          └─ elantris, warbreaker
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesDetailReadingOrderTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        // ── What the page lists ─────────────────────────────────────────────────

        test("a page nobody has made an order for is today's page, with nothing more to offer") {
            runTest {
                val page = openPage("cosmere", ReadingOrders())

                page.ready.order shouldBe SeriesOrderUi()
                page.ready.order.featured
                    .shouldBeNull()
                page.ready.resumeBook
                    .shouldNotBeNull()
                    .order
                    .shouldBeNull()
            }
        }

        test("a page with a single book offers no switcher until someone has made an order") {
            runTest {
                openPage("cosmere", ReadingOrders()).ready.offersOrders shouldBe true
                openPage("era2", ReadingOrders()).ready.offersOrders shouldBe false
            }
        }

        test("Publication order is one dated list, undated books last") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ReadingOrderChoice.PublicationOrder))

                page.ready.order.selected shouldBe SeriesOrderChoiceUi.Publication
                page.ready.order.list
                    .shouldBeInstanceOf<SeriesOrderList.ByPublication>()
                    .rows
                    .map { it.book.id.value to it.year } shouldContainExactly
                    [
                        "elantris" to 2005,
                        "final-empire" to 2006,
                        "well" to 2007,
                        "warbreaker" to 2009,
                        "alloy" to 2011,
                        "secret-history" to null,
                    ]
                page.ready.books.map { it.id.value } shouldContainExactly SERIES_ORDER
            }
        }

        test("a user-made order is numbered, says where each book sits, and folds the books outside it") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ultimate.choice))

                val list = page.numbered
                list.name shouldBe "Ultimate Read Order"
                list.rows.map { Triple(it.entryId, it.number, it.book.id.value) } shouldContainExactly
                    [
                        Triple("ultimate-0", 1, "elantris"),
                        Triple("ultimate-1", 2, "final-empire"),
                        Triple("ultimate-2", 3, "secret-history"),
                        Triple("ultimate-3", 4, "alloy"),
                    ]
                list.rows.map { it.place } shouldContainExactly
                    [
                        BookPlaceUi("Cosmere", isAlsoIn = true, sequence = null),
                        BookPlaceUi("Mistborn Era 1", isAlsoIn = false, sequence = "1"),
                        BookPlaceUi("Mistborn", isAlsoIn = true, sequence = null),
                        BookPlaceUi("Mistborn Era 2", isAlsoIn = false, sequence = "1"),
                    ]
                list.total shouldBe 4
                list.fullOrderOn.shouldBeNull()
                list.notInOrder.map { it.id.value } shouldContainExactly ["well", "warbreaker"]
                list.isNotInOrderCollapsed shouldBe true
            }
        }

        test("a sub-series opens in the order chosen above it, keeping the full order's numbers") {
            runTest {
                val page = openPage("mistborn", following("cosmere", ultimate.choice))

                page.ready.order.selected shouldBe SeriesOrderChoiceUi.UserMade("ultimate")
                page.ready.order.inheritedFrom shouldBe SeriesCrumb("cosmere", "Cosmere")
                page.numbered.rows.map { it.number to it.book.id.value } shouldContainExactly
                    [2 to "final-empire", 3 to "secret-history", 4 to "alloy"]
                page.numbered.total shouldBe 4
                page.numbered.fullOrderOn shouldBe SeriesCrumb("cosmere", "Cosmere")
            }
        }

        test("an order from above that the page chose itself still links to the full order, but is not inherited") {
            runTest {
                val page = openPage("mistborn", following("mistborn", ultimate.choice))

                page.ready.order.inheritedFrom
                    .shouldBeNull()
                page.numbered.fullOrderOn shouldBe SeriesCrumb("cosmere", "Cosmere")
            }
        }

        test("on a page with no sub-series, a book's place is the series and its number") {
            runTest {
                val page = openPage("era1", following("cosmere", ultimate.choice))

                page.numbered.rows
                    .single()
                    .place shouldBe BookPlaceUi("Mistborn Era 1", isAlsoIn = false, sequence = "1")
            }
        }

        test("a book in two of the page's series is placed under the first that lists it, with its number there") {
            runTest {
                val inTwo =
                    book("final-empire", "era1", 1.0, 2006).copy(
                        series =
                            [
                                BookSeries(seriesId = "cosmere", seriesName = "cosmere", sequence = 9.0),
                                BookSeries(seriesId = "era1", seriesName = "era1", sequence = 1.0),
                            ],
                    )
                val books = library.map { if (it.id == inTwo.id) inTwo else it }
                val page = openPage("cosmere", following("cosmere", ultimate.choice), books)

                page.numbered.rows
                    .single { it.book.id == inTwo.id }
                    .place shouldBe BookPlaceUi("Mistborn Era 1", isAlsoIn = false, sequence = "1")
            }
        }

        test("an order that holds a book twice lists it twice, told apart by entry id") {
            runTest {
                val twice = order("twice", "era1", "Again", "Simon", "final-empire", "well", "final-empire")
                val page = openPage("era1", ReadingOrders([twice], mapOf(SeriesId("era1") to twice.choice)))

                page.numbered.rows.map { Triple(it.entryId, it.number, it.book.id.value) } shouldContainExactly
                    [
                        Triple("twice-0", 1, "final-empire"),
                        Triple("twice-1", 2, "well"),
                        Triple("twice-2", 3, "final-empire"),
                    ]
                // Three places, but two books, wherever the page counts them.
                page.numbered.booksHere shouldBe 2
                page.numbered.total shouldBe 2
                page.ready.order.featured
                    .shouldNotBeNull()
                    .run { booksHere to total } shouldBe (2 to 2)
            }
        }

        test("the switcher offers the page's own orders, then those above, and marks the one showing") {
            runTest {
                val page = openPage("mistborn", following("cosmere", ultimate.choice))

                page.ready.order.groups shouldContainExactly
                    [
                        SeriesOrderGroupUi(
                            seriesId = "mistborn",
                            seriesName = "Mistborn",
                            isOwn = true,
                            options = [SeriesOrderOptionUi("novellas", "With novellas", "Jess", 1, 1, isSelected = false)],
                        ),
                        SeriesOrderGroupUi(
                            seriesId = "cosmere",
                            seriesName = "Cosmere",
                            isOwn = false,
                            options = [SeriesOrderOptionUi("ultimate", "Ultimate Read Order", "Simon", 3, 4, isSelected = true)],
                        ),
                    ]
                page.ready.order.featured
                    ?.orderId shouldBe "ultimate"
            }
        }

        test("with no user-made order showing, the first on offer is featured") {
            runTest {
                val page = openPage("mistborn", ReadingOrders(orders))

                page.ready.order.featured
                    ?.orderId shouldBe "novellas"
            }
        }

        // ── Not in this order ───────────────────────────────────────────────────

        test("the books outside an order fold and unfold") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ultimate.choice))

                page.viewModel.toggleNotInOrder()
                advanceUntilIdle()
                page.numbered.isNotInOrderCollapsed shouldBe false

                page.viewModel.toggleNotInOrder()
                advanceUntilIdle()
                page.numbered.isNotInOrderCollapsed shouldBe true
            }
        }

        test("an order with no books yet opens on the books that could go in it") {
            runTest {
                val empty = order("new", "cosmere", "New order", "Simon")
                val page = openPage("cosmere", ReadingOrders([empty], mapOf(SeriesId("cosmere") to empty.choice)))

                page.numbered.rows.shouldBeEmpty()
                page.numbered.isNotInOrderCollapsed shouldBe false
                page.numbered.notInOrder.map { it.id.value } shouldContainExactly SERIES_ORDER
                page.ready.resumeTarget shouldBe BookId("final-empire")
            }
        }

        test("opening another series folds the group again") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ultimate.choice))
                page.viewModel.toggleNotInOrder()
                advanceUntilIdle()

                page.viewModel.loadSeries("mistborn")
                advanceUntilIdle()

                page.numbered.isNotInOrderCollapsed shouldBe true
            }
        }

        // ── Continue ────────────────────────────────────────────────────────────

        test("Continue skips the finished books of the order and names its place in it") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ultimate.choice))

                page.finish("elantris", "final-empire", "secret-history")
                advanceUntilIdle()

                page.ready.resumeTarget shouldBe BookId("alloy")
                page.ready.resumeBook shouldBe
                    SeriesResumeUi(
                        bookId = "alloy",
                        title = "alloy",
                        seriesName = "Mistborn Era 2",
                        sequence = "1",
                        hasStarted = true,
                        order = ResumeOrderUi("Ultimate Read Order", 4),
                    )
            }
        }

        test("a book in progress in the order comes before an earlier unstarted one") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ultimate.choice))

                page.start("alloy")
                advanceUntilIdle()

                page.ready.resumeTarget shouldBe BookId("alloy")
            }
        }

        test("Continue turns to the books outside the order only when everything in it is finished") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ultimate.choice))

                page.start("warbreaker")
                advanceUntilIdle()
                page.ready.resumeTarget shouldBe BookId("elantris")

                page.finish("elantris", "final-empire", "secret-history", "alloy")
                advanceUntilIdle()
                page.ready.resumeTarget shouldBe BookId("warbreaker")
                page.ready.resumeBook
                    .shouldNotBeNull()
                    .order
                    .shouldBeNull()

                page.finish(*SERIES_ORDER.toTypedArray())
                advanceUntilIdle()
                page.ready.resumeTarget.shouldBeNull()
            }
        }

        test("in Publication order Continue goes by date") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ReadingOrderChoice.PublicationOrder))

                page.ready.resumeTarget shouldBe BookId("elantris")
                page.ready.resumeBook
                    .shouldNotBeNull()
                    .order
                    .shouldBeNull()
            }
        }

        test("a playback position doesn't list the books again") {
            runTest {
                val page = openPage("cosmere", following("cosmere", ultimate.choice))
                val before = page.ready.order

                page.start("final-empire")
                advanceUntilIdle()

                page.ready.bookProgress.keys shouldBe setOf(BookId("final-empire"))
                page.ready.order shouldBeSameInstanceAs before
            }
        }

        // ── Following an order ──────────────────────────────────────────────────

        test("choosing an order follows it, and says so once") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(orders))

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.UserMade("ultimate"))

                    val followed = awaitItem().shouldBeInstanceOf<SeriesDetailEvent.OrderFollowed>()
                    followed shouldBe
                        SeriesDetailEvent.OrderFollowed(
                            choice = SeriesOrderChoiceUi.UserMade("ultimate"),
                            orderName = "Ultimate Read Order",
                            seriesId = "cosmere",
                            seriesName = "Cosmere",
                            undo = followed.undo,
                        )
                    advanceUntilIdle()
                    expectNoEvents()
                }
                page.repository.chosen shouldContainExactly [SeriesId("cosmere") to ultimate.choice]
                page.ready.order.selected shouldBe SeriesOrderChoiceUi.UserMade("ultimate")
            }
        }

        test("choosing the order already showing does nothing, inherited or not") {
            runTest {
                val page = openPage("mistborn", following("cosmere", ultimate.choice))

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.UserMade("ultimate"))
                    advanceUntilIdle()
                    expectNoEvents()
                }
                page.repository.chosen.shouldBeEmpty()
            }
        }

        test("undo goes back to inheriting, not to a copy of what was inherited") {
            runTest {
                val page = openPage("mistborn", following("cosmere", ultimate.choice))

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                    val undo = awaitUndo()
                    advanceUntilIdle()
                    page.ready.order.selected shouldBe SeriesOrderChoiceUi.Publication

                    page.viewModel.undoChoice(undo)
                    advanceUntilIdle()
                }

                page.repository.chosen.last() shouldBe (SeriesId("mistborn") to null)
                page.ready.order.inheritedFrom shouldBe SeriesCrumb("cosmere", "Cosmere")
            }
        }

        test("undo puts back the page's own choice after a pick that cleared it") {
            runTest {
                val page =
                    openPage(
                        "mistborn",
                        ReadingOrders(
                            orders,
                            mapOf(
                                SeriesId("cosmere") to ultimate.choice,
                                SeriesId("mistborn") to ReadingOrderChoice.SeriesOrder,
                            ),
                        ),
                    )

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.UserMade("ultimate"))
                    val undo = awaitUndo()
                    page.repository.chosen.last() shouldBe (SeriesId("mistborn") to null)

                    page.viewModel.undoChoice(undo)
                    advanceUntilIdle()
                }
                page.repository.chosen.last() shouldBe (SeriesId("mistborn") to ReadingOrderChoice.SeriesOrder)
            }
        }

        test("the second of two quick picks undoes to the first, and only once") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(orders))
                page.viewModel.chooseOrder(SeriesOrderChoiceUi.UserMade("ultimate"))
                page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                advanceUntilIdle()

                page.viewModel.events.test {
                    val undo = awaitUndo()
                    page.viewModel.undoChoice(undo)
                    page.viewModel.undoChoice(undo)
                    advanceUntilIdle()
                    expectNoEvents()
                }

                page.repository.chosen.map { it.second } shouldContainExactly
                    [ultimate.choice, ReadingOrderChoice.PublicationOrder, ultimate.choice]
            }
        }

        test("the first confirmation's Undo leaves a later pick alone") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(orders))

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.UserMade("ultimate"))
                    val first = awaitUndo()
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                    val second = awaitUndo()

                    page.viewModel.undoChoice(first)
                    advanceUntilIdle()
                    page.ready.order.selected shouldBe SeriesOrderChoiceUi.Publication

                    page.viewModel.undoChoice(second)
                    advanceUntilIdle()
                    page.ready.order.selected shouldBe SeriesOrderChoiceUi.UserMade("ultimate")
                }
            }
        }

        test("undo does nothing once another series is open") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(orders))

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                    val undo = awaitUndo()

                    page.viewModel.loadSeries("mistborn")
                    page.viewModel.undoChoice(undo)
                    advanceUntilIdle()
                }

                page.repository.chosen.size shouldBe 1
            }
        }

        test("a confirmation nobody saw before the series changed never shows, there or back") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(orders))
                page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                advanceUntilIdle()

                page.viewModel.loadSeries("mistborn")
                page.viewModel.events.test {
                    advanceUntilIdle()
                    expectNoEvents()
                    page.viewModel.loadSeries("cosmere")
                    advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("a pick saved after the reader moved on is kept, but not confirmed on the next series") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(orders))
                val saving = CompletableDeferred<Unit>()
                page.repository.beforeChoosing = { saving.await() }

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                    advanceUntilIdle()
                    page.viewModel.loadSeries("mistborn")
                    saving.complete(Unit)
                    advanceUntilIdle()
                    expectNoEvents()
                }

                page.repository.readingOrders.value.choices shouldBe
                    mapOf(SeriesId("cosmere") to ReadingOrderChoice.PublicationOrder)
            }
        }

        test("a choice that can't be saved reports why and confirms nothing") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(orders))
                val error = TransportError.NetworkUnavailable()
                page.repository.chooseResult = AppResult.Failure(error)

                page.errorBus.errors.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                    awaitItem() shouldBe error
                }
                page.viewModel.events.test {
                    advanceUntilIdle()
                    expectNoEvents()
                }
                page.ready.order.selected shouldBe SeriesOrderChoiceUi.Series
            }
        }

        test("an undo that can't be saved reports why, and the same Undo works again") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(orders))
                val error = TransportError.NetworkUnavailable()

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                    val undo = awaitUndo()

                    page.repository.chooseResult = AppResult.Failure(error)
                    page.errorBus.errors.test {
                        page.viewModel.undoChoice(undo)
                        awaitItem() shouldBe error
                    }
                    page.ready.order.selected shouldBe SeriesOrderChoiceUi.Publication

                    page.repository.chooseResult = AppResult.Success(Unit)
                    page.viewModel.undoChoice(undo)
                    advanceUntilIdle()
                    page.ready.order.selected shouldBe SeriesOrderChoiceUi.Series
                }
            }
        }
    })

/** An open page, over a repository that applies what it is told. */
private class OpenPage(
    val viewModel: SeriesDetailViewModel,
    val repository: FakeReadingOrderRepository,
    val errorBus: ErrorBus,
    private val positions: MutableStateFlow<Map<BookId, PlaybackPosition>>,
) {
    val ready get() = viewModel.state.value.shouldBeInstanceOf<SeriesDetailUiState.Ready>()
    val numbered get() = ready.order.list.shouldBeInstanceOf<SeriesOrderList.Numbered>()

    fun finish(vararg books: String) = books.forEach { position(it, isFinished = true) }

    fun start(book: String) = position(book, isFinished = false)

    private fun position(
        book: String,
        isFinished: Boolean,
    ) {
        positions.value +=
            BookId(book) to
            PlaybackPosition(
                bookId = book,
                positionMs = 600_000,
                playbackSpeed = 1f,
                hasCustomSpeed = false,
                volumeBoostDb = 0f,
                hasCustomBoost = false,
                measuredGainDb = null,
                updatedAtMs = 0,
                syncedAtMs = null,
                lastPlayedAtMs = null,
                isFinished = isFinished,
            )
    }
}

private fun TestScope.openPage(
    seriesId: String,
    readingOrders: ReadingOrders,
    books: List<BookListItem> = library,
): OpenPage {
    val hierarchy = hierarchyOf(books)
    val seriesRepository: SeriesRepository = mock()
    every { seriesRepository.observeHierarchy() } returns flowOf(hierarchy)
    every { seriesRepository.observeSeriesWithBooks(any()) } calls { [id: String] -> flowOf(hierarchy.seriesWithBooks(id, books)) }
    every { seriesRepository.observeSeriesLineage(any()) } calls
        { [id: String] ->
            val lineages = SeriesLineageResolver(hierarchy.series)
            flowOf(lineages.resolve(id, books.filter { it.id.value in hierarchy.subtreeBookIds(id) }))
        }
    val imageRepository: ImageRepository = mock()
    every { imageRepository.seriesCoverExists(any()) } returns false
    val positions = MutableStateFlow<Map<BookId, PlaybackPosition>>(emptyMap())
    val playbackPositions: PlaybackPositionRepository = mock()
    every { playbackPositions.observeAll() } returns positions
    val networkMonitor: NetworkMonitor = mock()
    every { networkMonitor.onlineFlow } returns MutableStateFlow(true)
    val repository = FakeReadingOrderRepository(MutableStateFlow(readingOrders))
    val errorBus = ErrorBus()
    val viewModel =
        SeriesDetailViewModel(
            seriesRepository = seriesRepository,
            readingOrderRepository = repository,
            imageRepository = imageRepository,
            playbackPositionRepository = playbackPositions,
            permissionsRepository = FakePermissionsRepository(),
            networkMonitor = networkMonitor,
            seriesEditRepository = mock(),
            errorBus = errorBus,
        )
    backgroundScope.launch { viewModel.state.collect { } }
    viewModel.loadSeries(seriesId)
    advanceUntilIdle()
    return OpenPage(viewModel, repository, errorBus, positions)
}

private val ultimate =
    order("ultimate", "cosmere", "Ultimate Read Order", "Simon", "elantris", "final-empire", "secret-history", "alloy")

private val orders = [ultimate, order("novellas", "mistborn", "With novellas", "Jess", "final-empire")]

/** The Cosmere page in Series order. */
private val SERIES_ORDER: List<String> =
    ["final-empire", "well", "alloy", "secret-history", "elantris", "warbreaker"]

private val library: List<BookListItem> =
    [
        book("final-empire", "era1", 1.0, 2006),
        book("well", "era1", 2.0, 2007),
        book("alloy", "era2", 1.0, 2011),
        book("secret-history", "mistborn", null, null),
        book("elantris", "cosmere", null, 2005),
        book("warbreaker", "cosmere", null, 2009),
    ]

private fun hierarchyOf(books: List<BookListItem>) =
    SeriesHierarchy(
        series =
            [
                Series(SeriesId("cosmere"), "Cosmere"),
                Series(SeriesId("mistborn"), "Mistborn", parentId = SeriesId("cosmere"), parentPosition = 0),
                Series(SeriesId("era1"), "Mistborn Era 1", parentId = SeriesId("mistborn"), parentPosition = 0),
                Series(SeriesId("era2"), "Mistborn Era 2", parentId = SeriesId("mistborn"), parentPosition = 1),
            ],
        memberships = books.flatMap { book -> book.series.map { SeriesBookRef(it.seriesId, book.id.value) } },
    )

private fun SeriesHierarchy.seriesWithBooks(
    id: String,
    books: List<BookListItem>,
): SeriesWithBooks? =
    byId(id)?.let { series ->
        val sequences = books.associate { book -> book to book.series.firstOrNull { it.seriesId == id } }.filterValues { it != null }
        SeriesWithBooks(series, sequences.keys.toList(), sequences.entries.associate { it.key.id.value to it.value?.sequence })
    }

/** The next confirmation's Undo. */
private suspend fun ReceiveTurbine<SeriesDetailEvent>.awaitUndo(): OrderUndoToken =
    awaitItem().shouldBeInstanceOf<SeriesDetailEvent.OrderFollowed>().undo

private fun following(
    seriesId: String,
    choice: ReadingOrderChoice,
) = ReadingOrders(orders, mapOf(SeriesId(seriesId) to choice))

private val ReadingOrder.choice get() = ReadingOrderChoice.UserMade(id)

private fun order(
    id: String,
    seriesId: String,
    name: String,
    makerName: String,
    vararg books: String,
) = ReadingOrder(
    id = ReadingOrderId(id),
    seriesId = SeriesId(seriesId),
    name = name,
    createdBy = "maker",
    makerName = makerName,
    lastChangedAt = 0,
    entries = books.mapIndexed { index, book -> ReadingOrderEntry(ReadingOrderEntryId("$id-$index"), BookId(book)) },
)

private fun book(
    id: String,
    seriesId: String,
    sequence: Double?,
    year: Int?,
) = BookListItem(
    id = BookId(id),
    libraryId = LibraryId("library"),
    folderId = FolderId("folder"),
    title = id,
    authors = [],
    narrators = [],
    duration = 3_600_000,
    coverPath = null,
    addedAt = Timestamp(0),
    updatedAt = Timestamp(0),
    series = [BookSeries(seriesId = seriesId, seriesName = seriesId, sequence = sequence)],
    publishYear = year,
)
