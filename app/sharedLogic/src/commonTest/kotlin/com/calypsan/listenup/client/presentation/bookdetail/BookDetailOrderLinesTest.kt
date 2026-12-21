package com.calypsan.listenup.client.presentation.bookdetail

import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.domain.model.BookOrders
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Book Detail's reading-order lines: they follow the reader's choices, and one book's never show on another. */
@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailOrderLinesTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        val line = BookOrderLine("ultimate", "Ultimate Read Order", number = 4, total = 12, seriesId = "cosmere")
        val row =
            BookOrderRow(
                orderId = "chronology",
                orderName = "In-world chronology",
                makerName = "Jess",
                number = 9,
                total = 18,
                seriesId = "cosmere",
                seriesName = "Cosmere",
            )

        fun BookDetailViewModel.ready() = state.value.shouldBeInstanceOf<BookDetailUiState.Ready>()

        test("the page has the book's lines and other orders, and an open page follows a change made elsewhere") {
            runTest {
                val f = BookDetailFixture()
                f.ordersOf("book-1").value = BookOrders(others = [row])
                val vm = f.build()
                backgroundScope.launch { vm.state.collect {} }
                vm.loadBook("book-1")
                runCurrent()
                advanceUntilIdle()
                vm.ready().run { orderLines to otherOrders } shouldBe (emptyList<BookOrderLine>() to listOf(row))

                f.ordersOf("book-1").value = BookOrders(lines = [line])
                runCurrent()
                advanceUntilIdle()
                vm.ready().run { orderLines to otherOrders } shouldBe (listOf(line) to emptyList<BookOrderRow>())
            }
        }

        test("switching books never shows the last book's lines") {
            runTest {
                val f = BookDetailFixture()
                f.ordersOf("book-1").value = BookOrders(lines = [line])
                val vm = f.build()
                val wrong = MutableStateFlow(0)
                backgroundScope.launch {
                    vm.state.filterIsInstance<BookDetailUiState.Ready>().collect { ready ->
                        if (ready.book.id.value == "book-2" && ready.orderLines.isNotEmpty()) wrong.value++
                    }
                }
                vm.loadBook("book-1")
                runCurrent()
                advanceUntilIdle()
                vm.ready().orderLines shouldBe [line]

                f.ordersDelayMs = 1_000 // the page is ready before its orders are
                vm.loadBook("book-2")
                runCurrent()
                advanceUntilIdle()
                vm.ready().run { book.id.value to orderLines } shouldBe ("book-2" to [])
                wrong.value shouldBe 0
            }
        }
    })
