package com.calypsan.listenup.client.core

import com.calypsan.listenup.client.test.fake.BusyDatabase
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class) // currentTime and runCurrent
class RoomTimeLimitTest :
    FunSpec({
        test("work that ends in time gives its result") {
            runTest {
                resultWithin(5.seconds) {
                    delay(4.seconds)
                    "done"
                } shouldBe "done"
                endsWithin(5.seconds) { delay(4.seconds) } shouldBe true
            }
        }

        test("work that waits for the database is stopped at the limit, by an ordinary cancel") {
            runTest {
                val database = BusyDatabase()

                resultWithin<String>(5.seconds) { database.read() } shouldBe null
                endsWithin(5.seconds) { database.read() } shouldBe false

                currentTime shouldBe 10_000
                database.heardTimeout shouldBe false
            }
        }

        test("with no time left the work never starts") {
            runTest {
                var hasStarted = false

                endsWithin(Duration.ZERO) { hasStarted = true } shouldBe false

                hasStarted shouldBe false
            }
        }

        test("stopped work has ended by the time the caller hears of it") {
            runTest {
                var hasEnded = false

                endsWithin(5.seconds) {
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) { delay(1.seconds) }
                        hasEnded = true
                    }
                } shouldBe false

                hasEnded shouldBe true
            }
        }

        test("work that finishes although it was stopped gives its result") {
            runTest {
                resultWithin(5.seconds) {
                    try {
                        awaitCancellation()
                    } catch (_: CancellationException) {
                        "saved"
                    }
                } shouldBe "saved"
                endsWithin(5.seconds) {
                    try {
                        awaitCancellation()
                    } catch (_: CancellationException) {
                        // Finishes all the same.
                    }
                } shouldBe true
            }
        }

        test("a failure is the caller's") {
            runTest {
                shouldThrow<IllegalStateException> { endsWithin(5.seconds) { error("no disk") } }.message shouldBe "no disk"
            }
        }

        test("a failure while being stopped is the caller's too") {
            runTest {
                shouldThrow<IllegalStateException> {
                    endsWithin(5.seconds) {
                        try {
                            awaitCancellation()
                        } catch (_: CancellationException) {
                            error("no disk")
                        }
                    }
                }.message shouldBe "no disk"
            }
        }

        test("the caller's own cancel stops the work and is not taken for the limit") {
            runTest {
                val database = BusyDatabase()
                var wentOn = false
                val caller =
                    launch {
                        val _ = endsWithin(5.seconds) { database.read() }
                        wentOn = true
                    }
                runCurrent()

                caller.cancelAndJoin()

                wentOn shouldBe false
                currentTime shouldBe 0
            }
        }
    })
