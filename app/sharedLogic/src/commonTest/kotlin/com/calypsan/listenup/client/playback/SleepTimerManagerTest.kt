package com.calypsan.listenup.client.playback

import app.cash.turbine.test
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Deterministic coverage for [SleepTimerManager]'s duration timer, driven by the coroutines-test
 * virtual clock via the injected `nowMillis` seam. Pins the load-bearing "sleep timer actually
 * fires after the configured duration" behaviour (memory flags a historical "sleep timer no-op"
 * regression), and that a cancel before the deadline suppresses the fire entirely.
 */
class SleepTimerManagerTest :
    FunSpec({

        test("a one-minute duration timer fires exactly once when the minute elapses") {
            runTest {
                val manager =
                    SleepTimerManager(
                        scope = backgroundScope,
                        nowMillis = testScheduler::currentTime,
                        elapsedMillis = testScheduler::currentTime,
                    )

                manager.sleepEvent.test {
                    manager.setTimer(SleepTimerMode.Duration(minutes = 1))

                    // Just short of the deadline: still counting down, nothing fired.
                    advanceTimeBy(59_000)
                    runCurrent()
                    expectNoEvents()
                    val active = manager.state.value
                    active.shouldBeInstanceOf<SleepTimerState.Active>()
                    active.remainingMs shouldBeGreaterThan 0L

                    // Cross the one-minute boundary: the timer fires and hands off to the fade-out.
                    advanceTimeBy(2_000)
                    runCurrent()
                    awaitItem() // exactly one sleep event
                    manager.state.value shouldBe SleepTimerState.FadingOut

                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("cancelling before the deadline suppresses the fire and resets to Inactive") {
            runTest {
                val manager =
                    SleepTimerManager(
                        scope = backgroundScope,
                        nowMillis = testScheduler::currentTime,
                        elapsedMillis = testScheduler::currentTime,
                    )

                manager.sleepEvent.test {
                    manager.setTimer(SleepTimerMode.Duration(minutes = 1))
                    advanceTimeBy(30_000)
                    runCurrent()

                    manager.cancelTimer()
                    manager.state.value shouldBe SleepTimerState.Inactive

                    // Advance well past the original deadline — a cancelled timer must never fire.
                    advanceTimeBy(60_000)
                    runCurrent()
                    expectNoEvents()

                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("end of chapter fires at the end of THE chapter, not the one after it") {
            runTest {
                val manager = SleepTimerManager(scope = backgroundScope, nowMillis = testScheduler::currentTime)

                manager.sleepEvent.test {
                    // The listener has been in chapter 5 for a while — the consumer feeds this
                    // continuously from `currentChapter`, so the manager already knows where they
                    // are before they reach for the timer.
                    manager.onChapterChanged(4)

                    manager.setTimer(SleepTimerMode.EndOfChapter)

                    // ⛔ Chapter 5 just ended. THIS is the boundary the listener asked to stop at.
                    // Arming must not discard the baseline it already had, or the book plays on
                    // through a whole extra chapter — the one failure this feature cannot have,
                    // because the listener is asleep and cannot see it happen.
                    manager.onChapterChanged(5)
                    runCurrent()

                    awaitItem()
                    manager.state.value shouldBe SleepTimerState.FadingOut

                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a cancelled end-of-chapter timer stays silent when the chapter turns over") {
            runTest {
                val manager = SleepTimerManager(scope = backgroundScope, nowMillis = testScheduler::currentTime)

                manager.sleepEvent.test {
                    manager.onChapterChanged(4)
                    manager.setTimer(SleepTimerMode.EndOfChapter)
                    manager.cancelTimer()

                    manager.onChapterChanged(5)
                    runCurrent()

                    expectNoEvents()
                    manager.state.value shouldBe SleepTimerState.Inactive

                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("an end-of-chapter timer set on one book does not fire on the next book's first boundary") {
            runTest {
                val manager = SleepTimerManager(scope = backgroundScope, nowMillis = testScheduler::currentTime)
                manager.sleepEvent.test {
                    manager.onBookChanged("book-a")
                    manager.onChapterChanged(4)
                    manager.setTimer(SleepTimerMode.EndOfChapter)

                    // The listener starts a different book. The timer belonged to book A.
                    manager.onBookChanged("book-b")
                    manager.onChapterChanged(0)
                    manager.onChapterChanged(1)
                    runCurrent()

                    expectNoEvents()
                    manager.state.value shouldBe SleepTimerState.Inactive
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("re-reporting the same book does not disturb a running timer") {
            runTest {
                val manager = SleepTimerManager(scope = backgroundScope, nowMillis = testScheduler::currentTime)
                manager.sleepEvent.test {
                    manager.onBookChanged("book-a")
                    manager.onChapterChanged(4)
                    manager.setTimer(SleepTimerMode.EndOfChapter)
                    manager.onBookChanged("book-a") // same book, e.g. a re-emit on resubscribe
                    manager.onChapterChanged(5)
                    runCurrent()

                    awaitItem()
                    manager.state.value shouldBe SleepTimerState.FadingOut
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a wall-clock jump forward does not fire the timer early") {
            runTest {
                // The wall clock is a separate, movable seam from elapsed time. An NTP step or a
                // manual clock change must not shorten (or stretch) a sleep timer — the listener is
                // asleep and cannot notice the book stopping an hour early.
                var wallClockMs = 0L
                val manager =
                    SleepTimerManager(
                        scope = backgroundScope,
                        nowMillis = { wallClockMs },
                        elapsedMillis = testScheduler::currentTime,
                    )

                manager.sleepEvent.test {
                    manager.setTimer(SleepTimerMode.Duration(minutes = 30))

                    advanceTimeBy(5_000)
                    runCurrent()

                    // The system clock jumps an hour forward, well past the 30-minute deadline.
                    wallClockMs += 3_600_000

                    advanceTimeBy(2_000)
                    runCurrent()

                    expectNoEvents()
                    manager.state.value.shouldBeInstanceOf<SleepTimerState.Active>()
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a timer is Manual unless told otherwise, and extending keeps its source") {
            runTest {
                val manager =
                    SleepTimerManager(
                        scope = backgroundScope,
                        nowMillis = testScheduler::currentTime,
                        elapsedMillis = testScheduler::currentTime,
                    )

                manager.setTimer(SleepTimerMode.Duration(minutes = 30))
                manager.state.value
                    .shouldBeInstanceOf<SleepTimerState.Active>()
                    .source shouldBe SleepTimerSource.Manual

                manager.setTimer(SleepTimerMode.Duration(minutes = 30), SleepTimerSource.Bedtime)
                manager.extendTimer(10)
                val extended = manager.state.value.shouldBeInstanceOf<SleepTimerState.Active>()
                extended.source shouldBe SleepTimerSource.Bedtime
                extended.totalMs shouldBe 40 * 60_000L

                // The countdown's own ticks keep it too.
                advanceTimeBy(5_000)
                runCurrent()
                manager.state.value
                    .shouldBeInstanceOf<SleepTimerState.Active>()
                    .source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("only a user cancel is announced, carrying the cancelled timer's source") {
            runTest {
                val manager =
                    SleepTimerManager(
                        scope = backgroundScope,
                        nowMillis = testScheduler::currentTime,
                        elapsedMillis = testScheduler::currentTime,
                    )

                manager.userCancellations.test {
                    manager.onBookChanged("book-a")
                    manager.setTimer(SleepTimerMode.Duration(minutes = 30), SleepTimerSource.Bedtime)
                    manager.onBookChanged("book-b") // a book change cancels, silently
                    manager.setTimer(SleepTimerMode.Duration(minutes = 30), SleepTimerSource.Bedtime)
                    manager.cancelTimer() // close: silent too
                    expectNoEvents()

                    manager.setTimer(SleepTimerMode.EndOfChapter, SleepTimerSource.Bedtime)
                    manager.cancelByUser()
                    awaitItem() shouldBe SleepTimerSource.Bedtime
                    manager.state.value shouldBe SleepTimerState.Inactive

                    manager.setTimer(SleepTimerMode.Duration(minutes = 15))
                    manager.cancelByUser()
                    awaitItem() shouldBe SleepTimerSource.Manual
                }
            }
        }

        test("Keep listening during a bedtime fade is a bedtime cancel") {
            runTest {
                val manager =
                    SleepTimerManager(
                        scope = backgroundScope,
                        nowMillis = testScheduler::currentTime,
                        elapsedMillis = testScheduler::currentTime,
                    )

                manager.userCancellations.test {
                    manager.setTimer(SleepTimerMode.Duration(minutes = 1), SleepTimerSource.Bedtime)
                    advanceTimeBy(61_000)
                    runCurrent()
                    manager.state.value shouldBe SleepTimerState.FadingOut

                    manager.cancelByUser()
                    awaitItem() shouldBe SleepTimerSource.Bedtime
                }
            }
        }

        test("a user cancel with nothing running announces nothing, not even after a timer ran out") {
            runTest {
                val manager =
                    SleepTimerManager(
                        scope = backgroundScope,
                        nowMillis = testScheduler::currentTime,
                        elapsedMillis = testScheduler::currentTime,
                    )

                manager.userCancellations.test {
                    manager.cancelByUser()
                    expectNoEvents()

                    manager.setTimer(SleepTimerMode.Duration(minutes = 1), SleepTimerSource.Bedtime)
                    advanceTimeBy(61_000)
                    runCurrent()
                    manager.onFadeCompleted()
                    manager.cancelByUser()

                    manager.setTimer(SleepTimerMode.Duration(minutes = 1), SleepTimerSource.Bedtime)
                    manager.cancelTimer()
                    manager.cancelByUser()
                    expectNoEvents()
                }
            }
        }

        test("a new book is published only once the old book's timer is gone") {
            runTest {
                val manager = SleepTimerManager(scope = backgroundScope, nowMillis = testScheduler::currentTime)
                val seen = mutableListOf<Pair<String?, SleepTimerState>>()
                // Unconfined: the watcher runs inline at the moment the book is published, as on Main.immediate.
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    manager.currentBookId.collect { seen += it to manager.state.value }
                }
                manager.onBookChanged("book-a")
                manager.setTimer(SleepTimerMode.Duration(minutes = 30), SleepTimerSource.Bedtime)
                manager.onBookChanged("book-b")

                seen shouldBe
                    listOf(
                        null to SleepTimerState.Inactive,
                        "book-a" to SleepTimerState.Inactive,
                        "book-b" to SleepTimerState.Inactive,
                    )
            }
        }
    })
