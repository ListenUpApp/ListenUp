package com.calypsan.listenup.client.presentation.seriesdetail

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Making an order from a series page, who is offered to edit one, and the maker's note about new books. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesDetailMakeOrderTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        // ── Who is offered what ─────────────────────────────────────────────────

        test("making orders is offered only with the permission, and goes when it does") {
            runTest {
                openPage("cosmere", ReadingOrders()).ready.canMakeOrders shouldBe false

                val access = mayMake()
                val page = openPage("cosmere", ReadingOrders(), access = access)
                page.ready.canMakeOrders shouldBe true

                page.viewModel.openNewOrder()
                advanceUntilIdle()
                access.granted.value = emptySet()
                advanceUntilIdle()
                page.ready.canMakeOrders shouldBe false
                page.ready.newOrder.shouldBeNull()
            }
        }

        test("on a server that takes no books into an order, making one stays on the page and says why") {
            runTest {
                val tooOld = FeatureAvailability.NeedsNewerServer("0.9.21", "0.9.10", isAdmin = false)
                val page = openPage("cosmere", ReadingOrders(), access = mayMake(), makingOrders = tooOld)

                page.ready.canMakeOrders shouldBe true
                page.ready.makingOrders shouldBe tooOld
            }
        }

        test("a maker may edit their own orders, an admin every one, and anyone else none") {
            runTest {
                val orders = ReadingOrders([byMe, bySomeoneElse])

                openPage("cosmere", orders, access = mayMake(), reader = reader("maker")).editable() shouldBe setOf("mine")
                openPage("cosmere", orders, access = mayMake(), reader = reader("boss", isAdmin = true)).editable() shouldBe
                    setOf("mine", "theirs")
                openPage("cosmere", orders, reader = reader("maker")).editable().shouldBeEmpty()
                openPage("cosmere", orders, access = mayMake(), reader = reader("other")).editable().shouldBeEmpty()
            }
        }

        test("an order from the series above is edited there, not on a sub-series' page") {
            runTest {
                val ofMistborn = order("era", "mistborn", "Eras", "Simon", "alloy", "final-empire")
                val orders = ReadingOrders([byMe, ofMistborn])

                openPage("mistborn", orders, access = mayMake(), reader = reader("maker")).editable() shouldBe setOf("era")
                openPage("mistborn", orders, access = mayMake(), reader = reader("boss", isAdmin = true)).editable() shouldBe
                    setOf("era")
            }
        }

        // ── Making an order ─────────────────────────────────────────────────────

        test("making an order follows it with the usual Undo, closes the dialog and opens the editor") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(), access = mayMake())
                page.viewModel.openNewOrder()
                advanceUntilIdle()
                page.ready.newOrder shouldBe NewOrderUi()

                page.viewModel.createOrder("Chronological")
                advanceUntilIdle()

                val made =
                    page.repository.readingOrders.value.orders
                        .single()
                made.name shouldBe "Chronological"
                made.seriesId shouldBe SeriesId("cosmere")
                page.ready.newOrder.shouldBeNull()
                page.ready.order.selected shouldBe SeriesOrderChoiceUi.UserMade(made.id.value)
                page.viewModel.orderMade.test { awaitItem() shouldBe OrderMade(made.id.value, "cosmere") }
                page.viewModel.events.test {
                    val followed = awaitItem().shouldBeInstanceOf<SeriesDetailEvent.OrderFollowed>()
                    followed.orderName shouldBe "Chronological"

                    page.viewModel.undoChoice(followed.undo)
                    advanceUntilIdle()
                }
                // Undo takes back the follow, not the order.
                page.repository.chosen.last() shouldBe (SeriesId("cosmere") to null)
                page.repository.readingOrders.value.orders
                    .size shouldBe 1
            }
        }

        test("Undo after making an order puts back the choice the page had") {
            runTest {
                val before = ReadingOrders(choices = mapOf(SeriesId("cosmere") to ReadingOrderChoice.PublicationOrder))
                val page = openPage("cosmere", before, access = mayMake())

                page.viewModel.createOrder("Chronological")
                page.viewModel.events.test {
                    page.viewModel.undoChoice(awaitItem().shouldBeInstanceOf<SeriesDetailEvent.OrderFollowed>().undo)
                    advanceUntilIdle()
                }

                page.ready.order.selected shouldBe SeriesOrderChoiceUi.Publication
            }
        }

        test("a refused name stays in the dialog until it is typed in again, and reaches no alert") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(), access = mayMake())
                val taken = ReadingOrderError.NameAlreadyExists()
                page.repository.editFailure = taken
                page.viewModel.openNewOrder()

                page.errorBus.errors.test {
                    page.viewModel.createOrder("Taken")
                    advanceUntilIdle()
                    expectNoEvents()
                }
                page.ready.newOrder shouldBe NewOrderUi(nameError = taken)
                page.repository.chosen.shouldBeEmpty()

                page.viewModel.clearNewOrderError()
                advanceUntilIdle()
                page.ready.newOrder shouldBe NewOrderUi()
            }
        }

        test("an order that can't be saved for another reason reports why and keeps the dialog") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(), access = mayMake())
                val error = TransportError.NetworkUnavailable()
                page.repository.editFailure = error
                page.viewModel.openNewOrder()

                page.errorBus.errors.test {
                    page.viewModel.createOrder("Chronological")
                    awaitItem() shouldBe error
                }
                advanceUntilIdle()
                page.ready.newOrder shouldBe NewOrderUi()
            }
        }

        test("a second tap while the order is being followed makes no second order") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(), access = mayMake())
                val following = CompletableDeferred<Unit>()
                page.repository.beforeChoosing = { following.await() }
                page.viewModel.openNewOrder()

                page.viewModel.createOrder("Chronological")
                page.viewModel.createOrder("Chronological")
                advanceUntilIdle()
                page.ready.newOrder shouldBe NewOrderUi(isCreating = true)

                following.complete(Unit)
                advanceUntilIdle()
                page.repository.readingOrders.value.orders
                    .size shouldBe 1
                page.ready.newOrder.shouldBeNull()
            }
        }

        test("an order that is made but can't be followed still opens its editor") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(), access = mayMake())
                val error = TransportError.NetworkUnavailable()
                page.repository.chooseResult = AppResult.Failure(error)

                page.errorBus.errors.test {
                    page.viewModel.createOrder("Chronological")
                    awaitItem() shouldBe error
                }
                page.viewModel.orderMade.test { awaitItem().seriesId shouldBe "cosmere" }
            }
        }

        test("without the permission nothing is made") {
            runTest {
                val page = openPage("cosmere", ReadingOrders())

                page.viewModel.createOrder("Chronological")
                advanceUntilIdle()

                page.repository.readingOrders.value.orders
                    .shouldBeEmpty()
            }
        }

        test("an order made after the reader moved on opens no editor, and leaves the next series' dialog alone") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(), access = mayMake())
                val following = CompletableDeferred<Unit>()
                page.repository.beforeChoosing = { following.await() }
                page.viewModel.createOrder("Chronological")
                advanceUntilIdle()

                page.viewModel.loadSeries("mistborn")
                page.viewModel.openNewOrder()
                page.viewModel.orderMade.test {
                    following.complete(Unit)
                    advanceUntilIdle()
                    expectNoEvents()
                }
                page.ready.newOrder shouldBe NewOrderUi()

                // Nor does it wait for the reader to come back.
                page.viewModel.loadSeries("cosmere")
                page.viewModel.orderMade.test {
                    advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("a name refused after the reader moved on opens no dialog over the next series") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(), access = mayMake())
                val creating = CompletableDeferred<Unit>()
                page.repository.beforeCreating = { creating.await() }
                page.repository.editFailure = ReadingOrderError.NameAlreadyExists()
                page.viewModel.createOrder("Taken")
                advanceUntilIdle()

                page.viewModel.loadSeries("mistborn")
                creating.complete(Unit)
                advanceUntilIdle()

                page.ready.newOrder.shouldBeNull()
            }
        }

        test("an order is made and followed even if the reader leaves the page in between") {
            runTest {
                val page = openPage("cosmere", ReadingOrders(), access = mayMake())
                val creating = CompletableDeferred<Unit>()
                page.repository.beforeCreating = { creating.await() }
                page.viewModel.createOrder("Chronological")
                advanceUntilIdle()

                page.leave()
                creating.complete(Unit)
                advanceUntilIdle()

                val stored = page.repository.readingOrders.value
                stored.choices[SeriesId("cosmere")] shouldBe stored.orders.single().choice
            }
        }

        test("a new order is offered by the series' name on a sub-series page only") {
            runTest {
                openPage("cosmere", ReadingOrders(), access = mayMake()).ready.newOrderSeriesName.shouldBeNull()
                openPage("mistborn", ReadingOrders(), access = mayMake()).ready.newOrderSeriesName shouldBe "Mistborn"
            }
        }

        // ── New books ───────────────────────────────────────────────────────────

        test("the maker is told how many books came after the order's last change") {
            runTest {
                val page = openPage("cosmere", showing(byMe), grown, mayMake(), reader("maker"))

                page.ready.nudge shouldBe NewBooksNudgeUi(orderId = "mine", seriesName = "Cosmere", count = 2)

                page.repository.readingOrders.value = showing(byMe.copy(lastChangedAt = 500))
                advanceUntilIdle()
                page.ready.nudge.shouldBeNull()
            }
        }

        test("nobody else is told, nor the maker while the page shows another order or series") {
            runTest {
                val shown = showing(byMe)

                openPage("cosmere", shown, grown, mayMake(), reader("boss", isAdmin = true)).ready.nudge.shouldBeNull()
                openPage("cosmere", shown, grown, reader = reader("maker")).ready.nudge.shouldBeNull()
                openPage("mistborn", shown, grown, mayMake(), reader("maker")).ready.nudge.shouldBeNull()
                openPage("cosmere", ReadingOrders([byMe]), grown, mayMake(), reader("maker")).ready.nudge.shouldBeNull()
            }
        }

        test("a book the hierarchy leaves out is never counted as new") {
            runTest {
                // Held: it reached the device, and the series' own book list, but not the hierarchy.
                val page =
                    openPage("cosmere", showing(byMe), grown, mayMake(), reader("maker"), held = setOf("warbreaker"))

                page.ready.nudge?.count shouldBe 1
            }
        }
    })

private val byMe = order("mine", "cosmere", "Mine", "Simon", "elantris", "final-empire").copy(lastChangedAt = 100)

private val bySomeoneElse = order("theirs", "cosmere", "Theirs", "Jess", "elantris").copy(createdBy = "jess")

/** The library, with Elantris and two books outside [byMe] added after its last change. */
private val grown =
    library.map { book ->
        if (book.id.value in setOf("elantris", "alloy", "warbreaker")) book.copy(addedAt = Timestamp(200)) else book
    }

private fun mayMake() = FakePermissionsRepository(Permission.MAKE_READING_ORDERS)

private fun showing(order: ReadingOrder) = ReadingOrders([order], mapOf(order.seriesId to order.choice))

private fun OpenPage.editable(): Set<String> =
    ready.order.groups
        .flatMap { it.options }
        .filter { it.canEdit }
        .map { it.orderId }
        .toSet()
