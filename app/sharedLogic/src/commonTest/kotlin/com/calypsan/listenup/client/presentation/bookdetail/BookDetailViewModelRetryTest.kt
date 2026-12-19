package com.calypsan.listenup.client.presentation.bookdetail

import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Book Detail's "Can't reach your server" Retry is the player's to answer: it asks the server again, and plays the page's
 * book only when a Play of it was stopped (`PlayerSessionRetryLoadedBookTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailViewModelRetryTest :
    FunSpec({
        val dispatcher = StandardTestDispatcher()
        beforeTest { Dispatchers.setMain(dispatcher) }
        afterTest { Dispatchers.resetMain() }

        test("Retry hands the page's book to the player, inside the tap, and leaves the server probe to it") {
            runTest {
                val f = BookDetailFixture()
                val vm = watch(f.build())
                vm.loadBook("book-1")
                advanceUntilIdle()

                vm.retryConnection()

                // Nothing has been dispatched since the call: a browser only plays sound inside the tap.
                f.loadedBookRetry.retried shouldBe [BookId("book-1")]
                advanceUntilIdle()
                f.reachabilityRetries shouldBe 0
            }
        }

        test("Retry before the page has a book asks the server itself") {
            runTest {
                val f = BookDetailFixture()
                val vm = watch(f.build())

                vm.retryConnection()
                advanceUntilIdle()

                f.loadedBookRetry.retried shouldBe []
                f.reachabilityRetries shouldBe 1
            }
        }
    })
