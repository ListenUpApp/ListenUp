package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// 2026-12-14 is a Monday; London is on UTC in December, so London wall time reads straight off these instants.
private val ORIGIN = Instant.parse("2026-12-14T21:00:00Z")
private val LONDON = TimeZoneContext.System.get("Europe/London")
private val CHICAGO = TimeZoneContext.System.get("America/Chicago")
private val ON =
    BedtimeSettings(
        enabled = true,
        window = BedtimeWindow(startMinute = 22 * 60, endMinute = 7 * 60),
        length = SleepTimerMode.Duration(30),
    )

/**
 * A real [SleepTimerManager] on the test scheduler, flows for the engine and the settings, a device clock that is
 * [startAt] plus the scheduler's virtual time (so `advanceTimeBy` moves the wall clock and the timers together), and
 * an in-memory store behind the dismissal.
 */
private class Rig(
    private val scope: TestScope,
    settings: BedtimeSettings,
    startAt: Instant,
    var zone: TimeZone = LONDON,
) {
    val phase = MutableStateFlow(EnginePhase.PAUSED)
    val bedtime = MutableStateFlow(settings)
    val storage = InMemorySecureStorage()
    val clock =
        object : Clock {
            override fun now(): Instant = startAt + scope.testScheduler.currentTime.milliseconds
        }
    val timer = SleepTimerManager(scope.backgroundScope, { 0L }, { scope.testScheduler.currentTime })

    init {
        newSleep()
        scope.runCurrent()
    }

    /** Another [BedtimeSleep] over the same timer, settings and storage: what a process restart builds. */
    fun newSleep(phase: MutableStateFlow<EnginePhase> = this.phase) =
        BedtimeSleep(
            phase = phase,
            settings = bedtime,
            timer = timer,
            dismissals = BedtimeDismissalStore(storage),
            clock = clock,
            zone = { zone },
            scope = scope.backgroundScope,
        ).apply { start() }

    val active get() = timer.state.value as? SleepTimerState.Active

    suspend fun dismissedUntil(): Instant? = BedtimeDismissalStore(storage).dismissedUntil()

    fun play() {
        phase.value = EnginePhase.PLAYING
        scope.runCurrent()
    }

    fun pause() {
        phase.value = EnginePhase.PAUSED
        scope.runCurrent()
    }

    fun advance(by: kotlin.time.Duration) {
        scope.advanceTimeBy(by)
        scope.runCurrent()
    }
}

class BedtimeSleepTest :
    FunSpec({
        test("pressing play during bedtime starts a bedtime timer of the bedtime length") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes) // 22:30
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
                rig.active?.mode shouldBe SleepTimerMode.Duration(30)
            }
        }

        test("an end-of-chapter bedtime length starts an end-of-chapter timer") {
            runTest {
                val rig = Rig(this, ON.copy(length = SleepTimerMode.EndOfChapter), ORIGIN + 90.minutes)
                rig.play()
                rig.active?.mode shouldBe SleepTimerMode.EndOfChapter
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("outside bedtime, play starts nothing") {
            runTest {
                val rig = Rig(this, ON, ORIGIN) // 21:00
                rig.play()
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("resuming after a pause, through buffering, starts the timer") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes)
                rig.phase.value = EnginePhase.BUFFERING
                runCurrent()
                rig.timer.state.value shouldBe SleepTimerState.Inactive
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("bedtime beginning mid-listen starts the timer at that moment") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 59.minutes + 30.seconds) // 21:59:30
                rig.play()
                rig.timer.state.value shouldBe SleepTimerState.Inactive
                rig.advance(29.seconds) // 21:59:59
                rig.timer.state.value shouldBe SleepTimerState.Inactive
                rig.advance(1.seconds) // 22:00:00
                rig.active?.source shouldBe SleepTimerSource.Bedtime
                rig.active?.mode shouldBe SleepTimerMode.Duration(30)
            }
        }

        test("bedtime beginning while paused starts nothing until play is pressed") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 59.minutes) // 21:59
                rig.play()
                rig.pause() // the re-check stops with playback
                rig.advance(5.minutes)
                rig.timer.state.value shouldBe SleepTimerState.Inactive
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("buffering while paused is not listening: bedtime beginning then starts nothing") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 59.minutes) // 21:59, paused
                rig.phase.value = EnginePhase.BUFFERING // e.g. a seek while paused
                runCurrent()
                rig.advance(5.minutes)
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("bedtime beginning mid-listen after it was turned off starts nothing") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 59.minutes)
                rig.play()
                rig.bedtime.value = ON.copy(enabled = false)
                runCurrent()
                rig.advance(5.minutes)
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("listening on inside bedtime, without a timer, does not start one at every re-check") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes)
                rig.play()
                rig.timer.cancelTimer() // a silent cancel: no dismissal, yet no fresh play either
                rig.advance(3.hours)
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("a timer the listener set is never replaced, at play or when bedtime begins") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 59.minutes)
                rig.timer.setTimer(SleepTimerMode.Duration(120))
                rig.play()
                rig.advance(61.seconds)
                rig.active?.source shouldBe SleepTimerSource.Manual
                rig.active?.mode shouldBe SleepTimerMode.Duration(120)

                rig.pause()
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Manual
            }
        }

        test("a manual timer fading out is not replaced either") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes)
                rig.timer.setTimer(SleepTimerMode.Duration(1))
                rig.advance(61.seconds)
                rig.timer.state.value shouldBe SleepTimerState.FadingOut
                rig.play()
                rig.timer.state.value shouldBe SleepTimerState.FadingOut
            }
        }

        test("bedtime ending leaves a running bedtime timer alone") {
            runTest {
                val rig =
                    Rig(this, ON.copy(length = SleepTimerMode.EndOfChapter), ORIGIN + 9.hours + 59.minutes) // 06:59
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
                rig.advance(5.minutes) // 07:04
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("after the timer pauses playback, playing again in bedtime starts a fresh timer") {
            runTest {
                val rig = Rig(this, ON.copy(length = SleepTimerMode.Duration(1)), ORIGIN + 5.hours) // 02:00
                rig.play()
                rig.advance(61.seconds)
                rig.timer.state.value shouldBe SleepTimerState.FadingOut
                rig.pause() // the fade pauses the engine, then hands the timer back
                rig.timer.onFadeCompleted()
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
                rig.active?.remainingMs shouldBe 60_000L
            }
        }

        test("cancelling a bedtime timer keeps bedtime off until the window ends, then it returns") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes) // 22:30
                rig.play()
                rig.timer.cancelByUser()
                runCurrent()
                rig.dismissedUntil() shouldBe Instant.parse("2026-12-15T07:00:00Z")

                // Pausing and resuming, and switching books, don't bring it back.
                rig.pause()
                rig.play()
                rig.timer.onBookChanged("b2")
                runCurrent()
                rig.advance(2.hours)
                rig.timer.state.value shouldBe SleepTimerState.Inactive

                // The next evening, 22:30.
                rig.pause()
                rig.advance(22.hours)
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("listening right through the next day, bedtime begins again the next evening") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes) // 22:30
                rig.play()
                rig.timer.cancelByUser()
                runCurrent()
                rig.advance(23.hours + 30.minutes) // 22:00 the next evening
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("Keep listening during a bedtime fade means not tonight") {
            runTest {
                val rig = Rig(this, ON.copy(length = SleepTimerMode.Duration(1)), ORIGIN + 90.minutes)
                rig.play()
                rig.advance(61.seconds)
                rig.timer.state.value shouldBe SleepTimerState.FadingOut
                rig.timer.cancelByUser()
                runCurrent()
                rig.pause()
                rig.play()
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("cancelling a manual timer in bedtime is not a dismissal") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes)
                rig.timer.setTimer(SleepTimerMode.Duration(120))
                rig.play()
                rig.timer.cancelByUser()
                runCurrent()
                rig.dismissedUntil() shouldBe null
                rig.pause()
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("cancelling a bedtime timer after the window ended is not a dismissal") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 9.hours + 59.minutes) // 06:59
                rig.play()
                rig.advance(5.minutes) // 07:04, the timer playing out
                rig.timer.cancelByUser()
                runCurrent()
                rig.dismissedUntil() shouldBe null
            }
        }

        test("the dismissal survives a restart") {
            runTest {
                val first = Rig(this, ON, ORIGIN + 90.minutes)
                first.play()
                first.timer.cancelByUser()
                runCurrent()

                // A new process: the engine comes up already playing.
                first.newSleep(phase = MutableStateFlow(EnginePhase.PLAYING))
                runCurrent()
                first.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("a new instance that comes up during play arms when nothing is dismissed") {
            runTest {
                val rig = Rig(this, ON.copy(enabled = false), ORIGIN + 90.minutes)
                rig.bedtime.value = ON
                rig.newSleep(phase = MutableStateFlow(EnginePhase.PLAYING))
                runCurrent()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("a book change during bedtime is not a cancel: the new book gets a bedtime timer") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes)
                rig.timer.onBookChanged("b1")
                rig.play()
                rig.timer.onBookChanged("b2") // the session names the new book: the timer is cancelled, silently
                rig.pause()
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
                rig.dismissedUntil() shouldBe null
            }
        }

        test("switching books mid-play, with no pause between, gives the new book a bedtime timer") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes)
                rig.timer.onBookChanged("b1")
                rig.play()
                // What the iOS engine reports on a switch: buffering, the new book, then playing again.
                rig.timer.onBookChanged("b2")
                rig.phase.value = EnginePhase.BUFFERING
                runCurrent()
                rig.play()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("an engine that switches book on its own, before the timer hears of it, still leaves a bedtime timer") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes)
                rig.timer.onBookChanged("b1")
                rig.play()
                // Android Auto picks another book: the engine plays it first, the session tells the timer after.
                rig.phase.value = EnginePhase.BUFFERING
                runCurrent()
                rig.play()
                rig.timer.onBookChanged("b2")
                runCurrent()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("a buffering blip is not a fresh play") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 90.minutes)
                rig.play()
                rig.timer.cancelTimer() // a silent cancel: nothing dismissed
                rig.phase.value = EnginePhase.BUFFERING
                runCurrent()
                rig.play()
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("a buffering blip just before bedtime keeps the re-check going") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 59.minutes) // 21:59
                rig.play()
                rig.advance(30.seconds)
                rig.phase.value = EnginePhase.BUFFERING
                runCurrent()
                rig.advance(31.seconds) // 22:00:01, still buffering mid-listen
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("disabled bedtime never starts a timer") {
            runTest {
                val rig = Rig(this, ON.copy(enabled = false), ORIGIN + 59.minutes)
                rig.play()
                rig.advance(2.minutes)
                rig.pause()
                rig.play()
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("turning bedtime on mid-listen inside the window starts the timer") {
            runTest {
                val rig = Rig(this, ON.copy(enabled = false), ORIGIN + 90.minutes)
                rig.play()
                rig.timer.state.value shouldBe SleepTimerState.Inactive
                rig.bedtime.value = ON
                runCurrent()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("moving the window to cover now, mid-listen, starts the timer") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 30.minutes) // 21:30
                rig.play()
                rig.bedtime.value = ON.copy(window = BedtimeWindow(startMinute = 21 * 60, endMinute = 7 * 60))
                runCurrent()
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("bedtime follows the device's zone: travelling into bedtime mid-listen starts the timer") {
            runTest {
                val rig = Rig(this, ON, ORIGIN + 30.minutes) // 21:30 in London
                rig.play()
                rig.zone = TimeZoneContext.System.get("Europe/Paris") // 22:30 there
                rig.advance(60.seconds)
                rig.active?.source shouldBe SleepTimerSource.Bedtime
            }
        }

        test("on a fall-back night, not tonight still holds when the clocks go back into the window") {
            runTest {
                // 1 November 2026: America/Chicago goes back 02:00 CDT → 01:00 CST, re-entering a window that ends at
                // 01:30. The first 01:30 must not end the dismissal.
                val lateNight = ON.copy(window = BedtimeWindow(startMinute = 22 * 60, endMinute = 1 * 60 + 30))
                val rig = Rig(this, lateNight, Instant.parse("2026-11-01T03:30:00Z"), zone = CHICAGO) // 22:30 CDT
                rig.play()
                rig.timer.cancelByUser()
                runCurrent()
                rig.dismissedUntil() shouldBe Instant.parse("2026-11-01T07:30:00Z") // the second 01:30
                rig.advance(3.hours + 40.minutes) // 01:10 CST, inside the window again
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("on a fall-back night, the repeated hour is not bedtime beginning a second time") {
            runTest {
                val lateNight = ON.copy(window = BedtimeWindow(startMinute = 22 * 60, endMinute = 1 * 60 + 30))
                val rig = Rig(this, lateNight, Instant.parse("2026-11-01T03:30:00Z"), zone = CHICAGO) // 22:30 CDT
                rig.play()
                rig.timer.cancelTimer() // a silent cancel: nothing dismissed
                rig.advance(3.hours + 40.minutes) // 01:10 CST
                rig.timer.state.value shouldBe SleepTimerState.Inactive
            }
        }

        test("the re-check waits until bedtime begins, at most a minute, and never less than a second") {
            val window = ON.window
            val beforeStart = Instant.parse("2026-12-14T21:59:20Z")
            BedtimeSleep.untilNextCheck(window, beforeStart, LONDON) shouldBe 40.seconds
            BedtimeSleep.untilNextCheck(window, ORIGIN, LONDON) shouldBe 60.seconds
            BedtimeSleep.untilNextCheck(window, Instant.parse("2026-12-14T23:00:00Z"), LONDON) shouldBe 60.seconds
            BedtimeSleep.untilNextCheck(window, Instant.parse("2026-12-14T21:59:59.999Z"), LONDON) shouldBe 1.seconds
        }
    })
