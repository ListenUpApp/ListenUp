package com.calypsan.listenup.client.presentation.seriesdetail

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Duration.Companion.seconds

/** A series page opened to look at an order: it shows that order, says what the reader follows, and stores nothing. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesDetailJustLookingTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        val chronology = order("chronology", "cosmere", "In-world chronology", "Jess", "warbreaker", "final-empire")
        val looked = SeriesOrderChoiceUi.UserMade("chronology")
        val followed = SeriesOrderChoiceUi.UserMade("ultimate")

        fun library(vararg choices: Pair<String, ReadingOrderChoice>) =
            ReadingOrders([ultimate, chronology], choices.associate { [series, choice] -> SeriesId(series) to choice })

        test("the page shows the order looked at, names the one followed there, and stores nothing") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()

                page.ready.order.selected shouldBe looked
                page.ready.order.featured
                    ?.orderId shouldBe "chronology"
                page.numbered.rows.map { it.book.id.value } shouldContainExactly ["warbreaker", "final-empire"]
                page.ready.order.justLooking shouldBe JustLookingUi(followed, "Ultimate Read Order")
                page.repository.chosen.shouldBeEmpty()
            }
        }

        test("the note names a built-in order, or one followed on a series above and which series that is, or nothing") {
            runTest {
                val cosmere = SeriesCrumb("cosmere", "Cosmere")

                fun justLooking(
                    seriesId: String,
                    vararg choices: Pair<String, ReadingOrderChoice>,
                ): JustLookingUi? {
                    val page = openPage(seriesId, library(*choices))
                    page.viewModel.lookAtOrder(seriesId, "chronology")
                    advanceUntilIdle()
                    return page.ready.order.justLooking
                }

                justLooking("cosmere", "cosmere" to ReadingOrderChoice.PublicationOrder) shouldBe
                    JustLookingUi(SeriesOrderChoiceUi.Publication, followedName = null)
                justLooking("mistborn", "cosmere" to ultimate.choice) shouldBe
                    JustLookingUi(followed, "Ultimate Read Order", followedInheritedFrom = cosmere)
                justLooking("mistborn", "cosmere" to ReadingOrderChoice.PublicationOrder) shouldBe
                    JustLookingUi(SeriesOrderChoiceUi.Publication, followedName = null, followedInheritedFrom = cosmere)
                justLooking("mistborn", "cosmere" to ReadingOrderChoice.SeriesOrder) shouldBe
                    JustLookingUi(SeriesOrderChoiceUi.Series, followedName = null, followedInheritedFrom = cosmere)
                justLooking("cosmere") shouldBe JustLookingUi(followed = null, followedName = null)
            }
        }

        test("an order already followed, or one the page can't show, is not just looking") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "ultimate")
                advanceUntilIdle()
                page.ready.order.justLooking
                    .shouldBeNull()

                page.viewModel.lookAtOrder("cosmere", "deleted")
                advanceUntilIdle()
                page.ready.order.selected shouldBe followed
                page.ready.order.justLooking
                    .shouldBeNull()
            }
        }

        test("Follow stores the order and ends the look, and Undo goes back to the order followed before") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()

                page.viewModel.events.test {
                    page.viewModel.chooseOrder(page.ready.order.selected)
                    val undo = awaitItem().shouldBeInstanceOf<SeriesDetailEvent.OrderFollowed>().undo
                    advanceUntilIdle()
                    page.repository.chosen shouldContainExactly [SeriesId("cosmere") to chronology.choice]
                    page.ready.order.run { selected to justLooking } shouldBe (looked to null)

                    page.viewModel.undoChoice(undo)
                    advanceUntilIdle()
                }
                page.ready.order.run { selected to justLooking } shouldBe (followed to null)
            }
        }

        test("picking another order goes straight to it, never through the one followed before") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()
                val selected = mutableListOf<SeriesOrderChoiceUi>()
                backgroundScope.launch {
                    page.viewModel.state
                        .filterIsInstance<SeriesDetailUiState.Ready>()
                        .collect { selected += it.order.selected }
                }
                runCurrent()

                page.viewModel.chooseOrder(SeriesOrderChoiceUi.Publication)
                advanceUntilIdle()
                runCurrent() // advanceUntilIdle alone never starts a background-only task

                selected.distinct() shouldContainExactly [looked, SeriesOrderChoiceUi.Publication]
                page.ready.order.justLooking
                    .shouldBeNull()
            }
        }

        test("picking the order followed all along ends the look and stores nothing") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()

                page.viewModel.chooseOrder(followed)
                advanceUntilIdle()

                page.ready.order.run { selected to justLooking } shouldBe (followed to null)
                page.repository.chosen.shouldBeEmpty()
            }
        }

        test("a Follow that could not be saved leaves the page just looking") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()
                page.repository.chooseResult = AppResult.Failure(TransportError.NetworkUnavailable())

                page.viewModel.chooseOrder(looked)
                advanceUntilIdle()

                page.ready.order.justLooking shouldBe JustLookingUi(followed, "Ultimate Read Order")
            }
        }

        test("following it on another device ends the look for good, and opening the page the same way again doesn't restart it") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()

                page.repository.readingOrders.update { it.copy(choices = mapOf(SeriesId("cosmere") to chronology.choice)) }
                advanceUntilIdle()
                page.repository.readingOrders.update { it.copy(choices = mapOf(SeriesId("cosmere") to ultimate.choice)) }
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()

                page.ready.order.run { selected to justLooking } shouldBe (followed to null)
            }
        }

        test("a page that is just looking says so without a break: when it reloads, and whatever else changes meanwhile") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()
                page.screen.cancel()
                val looks = mutableListOf<JustLookingUi?>()

                fun watch() =
                    backgroundScope.launch {
                        page.viewModel.state
                            .filterIsInstance<SeriesDetailUiState.Ready>()
                            .collect { looks += it.order.justLooking }
                    }

                fun change(transform: (ReadingOrders) -> ReadingOrders) {
                    page.repository.readingOrders.update(transform)
                    advanceUntilIdle()
                    runCurrent()
                }

                // Out of sight long enough for the page to load again when the reader comes back.
                val before = watch()
                runCurrent()
                before.cancel()
                advanceTimeBy(6.seconds)
                val _ = watch()
                page.viewModel.lookAtOrder("cosmere", "chronology")
                runCurrent()
                advanceUntilIdle()

                change { it.copy(orders = [ultimate, chronology.copy(name = "Renamed", entries = chronology.entries.reversed())]) }
                change { it.copy(orders = it.orders + order("new", "cosmere", "New", "Jess", "alloy")) }
                change { it.copy(choices = mapOf(SeriesId("cosmere") to ReadingOrderChoice.PublicationOrder)) }
                page.finish("warbreaker")
                advanceUntilIdle()
                runCurrent()

                looks.distinct() shouldContainExactly
                    [JustLookingUi(followed, "Ultimate Read Order"), JustLookingUi(SeriesOrderChoiceUi.Publication, followedName = null)]
            }
        }

        test("a pick on the page just left doesn't end the look at the next one") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                advanceUntilIdle()
                page.viewModel.chooseOrder(followed)
                page.viewModel.lookAtOrder("mistborn", "chronology")
                advanceUntilIdle()

                page.ready.order.justLooking shouldBe JustLookingUi(followed, "Ultimate Read Order", SeriesCrumb("cosmere", "Cosmere"))
            }
        }

        test("opening another series ends the look") {
            runTest {
                val page = openPage("cosmere", library("cosmere" to ultimate.choice))
                page.viewModel.lookAtOrder("cosmere", "chronology")
                advanceUntilIdle()

                page.viewModel.loadSeries("mistborn")
                advanceUntilIdle()

                page.ready.order.run { selected to justLooking } shouldBe (followed to null)
            }
        }
    })

private val ultimate =
    order("ultimate", "cosmere", "Ultimate Read Order", "Simon", "elantris", "final-empire", "secret-history", "alloy")
