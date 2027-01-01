package com.calypsan.listenup.client.data.repository

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class NewestFirstQueueTest :
    FunSpec({
        test("what is asked for last of all waits for everything else, also for what is asked after it") {
            runTest {
                val queue = NewestFirstQueue(scope = this, atOnce = 1)
                val gate = CompletableDeferred<Unit>()
                val done = mutableListOf<String>()
                queue.ask("running") { gate.await() }
                advanceUntilIdle()

                launch {
                    queue.askLast("behind") { done += "behind" }
                    done += "heard"
                }
                advanceUntilIdle()
                queue.ask("seen") { done += "seen" }
                queue.ask("seen later") { done += "seen later" }
                gate.complete(Unit)
                advanceUntilIdle()

                done shouldBe ["seen later", "seen", "behind", "heard"]
            }
        }

        test("whoever stops waiting takes it back") {
            runTest {
                val queue = NewestFirstQueue(scope = this, atOnce = 1)
                val gate = CompletableDeferred<Unit>()
                val done = mutableListOf<String>()
                queue.ask("running") { gate.await() }
                val waiter = launch { queue.askLast("behind") { done += "behind" } }
                advanceUntilIdle()

                waiter.cancel()
                gate.complete(Unit)
                advanceUntilIdle()

                done shouldBe []
            }
        }

        test("it is over for whoever waits when it fails, too") {
            runTest {
                val queue = NewestFirstQueue(scope = this, atOnce = 1)
                queue.askLast("fails") { error("no network") }
                queue.askLast("next") {}
            }
        }
    })
