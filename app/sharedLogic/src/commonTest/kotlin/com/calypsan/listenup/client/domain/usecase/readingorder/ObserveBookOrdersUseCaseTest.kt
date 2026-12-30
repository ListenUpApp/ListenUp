package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.client.domain.model.Series
import app.cash.turbine.test
import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.domain.model.BookOrders
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.model.partEntry
import com.calypsan.listenup.client.domain.readingorder.COSMERE
import com.calypsan.listenup.client.domain.readingorder.MEMBERSHIPS
import com.calypsan.listenup.client.domain.readingorder.MISTBORN
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.STORMLIGHT
import com.calypsan.listenup.client.domain.readingorder.choice
import com.calypsan.listenup.client.domain.readingorder.cosmereHierarchy
import com.calypsan.listenup.client.domain.readingorder.order
import com.calypsan.listenup.client.domain.readingorder.ultimate
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.test.fake.FakeReadingOrderRepository
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** The reading orders that hold a book, as Book Detail lists them. `hero` is the ultimate order's 4th of 8. */
class ObserveBookOrdersUseCaseTest :
    FunSpec({
        val hierarchy = MutableStateFlow(SeriesHierarchy.Empty)
        val chronology =
            order("chronology", COSMERE, "warbreaker", "hero", name = "In-world chronology").copy(makerName = "Jess")

        fun rig(
            orders: ReadingOrders,
            library: SeriesHierarchy = cosmereHierarchy(),
        ): Triple<ObserveBookOrdersUseCase, FakeReadingOrderRepository, SeriesRepository> {
            hierarchy.value = library
            val repository = FakeReadingOrderRepository(MutableStateFlow(orders))
            val series = mock<SeriesRepository> { every { observeHierarchy() } returns hierarchy }
            return Triple(ObserveBookOrdersUseCase(repository, series), repository, series)
        }

        val ultimateLine = BookOrderLine("ultimate", "Ultimate Read Order", number = 4, total = 8, seriesId = "cosmere")
        val chronologyRow =
            BookOrderRow(
                orderId = "chronology",
                orderName = "In-world chronology",
                makerName = "Jess",
                number = 2,
                total = 2,
                seriesId = "cosmere",
                seriesName = "Cosmere",
            )

        test("a line for the order you follow, a row for the one you don't") {
            runTest {
                val [bookOrders] = rig(ReadingOrders([ultimate, chronology], mapOf(COSMERE to ultimate.choice)))

                bookOrders("hero").first() shouldBe BookOrders(lines = [ultimateLine], others = [chronologyRow])
            }
        }

        test("following from elsewhere moves an order to the lines, and holding the book for review clears them all") {
            runTest {
                val [bookOrders, repository] = rig(ReadingOrders([ultimate, chronology]))
                bookOrders("hero").test {
                    awaitItem().run { lines.size to others.map { it.orderId } } shouldBe (0 to ["chronology", "ultimate"])

                    val _ = repository.choose(MISTBORN, ultimate.choice)
                    awaitItem() shouldBe
                        BookOrders(lines = [ultimateLine.copy(seriesId = "mistborn")], others = [chronologyRow])

                    hierarchy.value = cosmereHierarchy(MEMBERSHIPS.filter { it.bookId != "hero" })
                    awaitItem() shouldBe BookOrders()
                }
            }
        }

        test("an order followed only on a series without the book says so, and the others say nothing") {
            runTest {
                val [bookOrders] = rig(ReadingOrders([ultimate, chronology], mapOf(STORMLIGHT to ultimate.choice)))

                bookOrders("hero").first().run { lines to others.map { it.orderId to it.followingOn } } shouldBe
                    (emptyList<BookOrderLine>() to listOf("chronology" to null, "ultimate" to "Stormlight"))
            }
        }

        test("an order with stories of the book names them, the next ones first") {
            runTest {
                val ferry = partEntry("The Ferry", "tide-tables")
                val lamp = partEntry("The Lamp", "tide-tables")
                val stories = order("stories", HARBOUR, "salt-road").run { copy(entries = entries + ferry + lamp) }
                val [bookOrders, repository] = rig(ReadingOrders([stories], mapOf(HARBOUR to stories.choice)), harbourTales)

                bookOrders("tide-tables").test {
                    awaitItem().lines.single().run {
                        parts shouldBe ["The Ferry", "The Lamp"]
                        number shouldBe 2
                        total shouldBe 3
                    }
                    repository.partProgress.value = mapOf(ferry.id to PartProgress.Finished(atMs = 1))
                    awaitItem().lines.single().parts shouldBe ["The Lamp", "The Ferry"]
                }
            }
        }

        test("an order with the whole book too gives the book's own place") {
            runTest {
                val stories =
                    order("stories", HARBOUR, "salt-road", "tide-tables")
                        .run { copy(entries = [partEntry("The Ferry", "tide-tables")] + entries) }
                val [bookOrders] = rig(ReadingOrders([stories]), harbourTales)

                bookOrders("tide-tables").first().others.single().run {
                    parts shouldBe []
                    number shouldBe 3
                }
            }
        }

        test("a book in no order never reads the library's hierarchy") {
            runTest {
                val [bookOrders, _, series] = rig(ReadingOrders([ultimate], mapOf(COSMERE to ultimate.choice)))

                bookOrders("shadows").first() shouldBe BookOrders()
                verify(VerifyMode.not) { series.observeHierarchy() }
            }
        }
    })

private val HARBOUR = SeriesId("harbour")

private val harbourTales =
    SeriesHierarchy(
        series = [Series(HARBOUR, "Harbour Tales")],
        memberships = ["salt-road", "tide-tables"].map { SeriesBookRef(HARBOUR.value, it) },
    )
