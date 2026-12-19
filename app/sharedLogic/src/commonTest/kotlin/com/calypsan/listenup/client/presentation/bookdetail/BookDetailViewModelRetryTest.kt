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
 * Book Detail's "Can't reach your server" Retry. For the book the player holds, stopped by a failure, it is the
 * player's Retry, which probes the server and plays the book; for any other book it only probes the server again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailViewModelRetryTest :
    FunSpec({
        val dispatcher = StandardTestDispatcher()
        beforeTest { Dispatchers.setMain(dispatcher) }
        afterTest { Dispatchers.resetMain() }

        test("Retry on the page of the player's stopped book is the player's Retry, which plays it") {
            runTest {
                val f = BookDetailFixture()
                f.loadedBookRetry.stoppedBookId = BookId("book-1")
                val vm = watch(f.build())
                vm.loadBook("book-1")
                advanceUntilIdle()

                vm.retryConnection()
                advanceUntilIdle()

                f.loadedBookRetry.offered shouldBe [BookId("book-1")]
                // The player's Retry probes the server itself; a second probe here would only race it.
                f.reachabilityRetries shouldBe 0
            }
        }

        test("Retry on the page of a book the player is not stopped on only probes the server again") {
            runTest {
                val f = BookDetailFixture()
                f.loadedBookRetry.stoppedBookId = BookId("another-book")
                val vm = watch(f.build())
                vm.loadBook("book-1")
                advanceUntilIdle()

                vm.retryConnection()
                advanceUntilIdle()

                f.loadedBookRetry.offered shouldBe [BookId("book-1")]
                f.reachabilityRetries shouldBe 1
            }
        }
    })
