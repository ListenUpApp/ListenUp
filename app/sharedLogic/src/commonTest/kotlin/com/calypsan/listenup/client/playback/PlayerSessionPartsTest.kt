package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val winterTales = BookId("winter-tales")

/** The second of the three chapters of 100 s, and the last, which runs into the end credits. */
private val secondTale = playingPart(winterTales, startMs = 100_000, endMs = 200_000, bookDurationMs = 300_000)
private val lastTale =
    playingPart(winterTales, startMs = 200_000, endMs = 300_000, bookDurationMs = 300_000, name = "The Little Match Girl")

/** How the player plays one part of a book: it ends once, where the part ends, and only the listener leaves it. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerSessionPartsTest :
    FunSpec({
        context("a part starts") {
            test("in the tap, and a second tap changes nothing") {
                partTest {
                    rig.engine.loadSuspension = { CompletableDeferred<Unit>().await() }
                    rig.session.partPlay.play(secondTale)
                    rig.session.preparingBookId.value shouldBe winterTales
                    rig.session.partPlay.play(secondTale)
                    runCurrent()
                    rig.engine.loads shouldBe [winterTales to PlaybackStart.Part]
                    rig.session.playingPart.value
                        ?.entryId shouldBe secondTale.entryId
                }
            }

            test("goes on when it is only paused") {
                partTest {
                    plays(secondTale, at = 150_000)
                    rig.session.playPause()
                    runCurrent()
                    rig.session.partPlay.play(secondTale)
                    runCurrent()
                    rig.engine.loads.size shouldBe 1
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("in place of another one that is still loading, whose end stops nothing") {
                partTest {
                    val slow = CompletableDeferred<Unit>()
                    rig.engine.loadSuspension = { slow.await() }
                    rig.session.partPlay.play(secondTale)
                    runCurrent()
                    rig.engine.loadSuspension = {}
                    plays(lastTale, at = 210_000)
                    slow.complete(Unit)
                    runCurrent()
                    rig.session.playingPart.value
                        ?.entryId shouldBe lastTale.entryId
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("in place of the book, which falls silent first so that nothing more is heard of it") {
                partTest {
                    rig.session.playBook(winterTales, 250_000)
                    runCurrent()
                    rig.engine.calls.clear()
                    rig.engine.preparedPositionMs = secondTale.startMs
                    rig.session.partPlay.play(secondTale)
                    runCurrent()
                    rig.engine.calls.first() shouldBe "pause"
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        context("an engine that lets go of its book") {
            fun PartTest.letsGo() {
                rig.engine.loadedBookId.value = null
                rig.engine.phase.value = EnginePhase.IDLE
                runCurrent()
            }

            test("leaves a part that has ended over, until it is played again") {
                partTest {
                    plays(secondTale, at = secondTale.stopMs)
                    letsGo()
                    rig.loaded.isEngineBound shouldBe false
                    rig.loaded.phase shouldBe PlayerPhase.Finished

                    rig.engine.preparedPositionMs = secondTale.startMs
                    rig.session.playPause()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("leaves a part over only until it is picked again") {
                partTest {
                    plays(secondTale, at = secondTale.stopMs)
                    letsGo()
                    rig.nowMs = 1
                    plays(secondTale, at = 150_000)
                    letsGo()
                    rig.loaded.phase shouldBe PlayerPhase.Restored
                }
            }

            test("leaves a part that was paused to go on with") {
                partTest {
                    plays(secondTale, at = 150_000)
                    letsGo()
                    rig.loaded.phase shouldBe PlayerPhase.Restored
                }
            }
        }

        context("a part ends once") {
            test("when it plays through, however late the player says so") {
                partTest {
                    plays(secondTale, at = 199_000)
                    rig.engine.setPosition(200_700)
                    runCurrent()
                    endedAt(secondTale)
                    rig.engine.setPosition(200_900)
                    runCurrent()
                    rig.engine.calls.count { it == "pause" } shouldBe 1
                    rig.loaded.phase shouldBe PlayerPhase.Finished
                }
            }

            test("when a seek, a skip or the next chapter would leave it") {
                partTest {
                    val leaving: List<PlayerSession.() -> Unit> =
                        [{ seekTo(290_000) }, { skipForward() }, { nextChapter() }, { seekWithinChapter(1f) }]
                    leaving.forEach { leave ->
                        plays(secondTale, at = 199_500)
                        rig.session.leave()
                        runCurrent()
                        endedAt(secondTale)
                    }
                }
            }

            test("when it was paused a second before, and also by a seek while paused") {
                partTest {
                    plays(secondTale, at = 199_000)
                    rig.session.playPause()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Paused
                    rig.session.playPause()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                    rig.session.playPause()
                    runCurrent()
                    rig.session.seekTo(250_000)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Finished
                    rig.engine.positionMs.value shouldBe secondTale.stopMs
                }
            }

            test("when the audio ends there") {
                partTest {
                    plays(lastTale, at = 299_000)
                    rig.engine.phase.value = EnginePhase.ENDED
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Finished
                }
            }
        }

        test("a move back stays in the part") {
            partTest {
                plays(secondTale, at = 101_000)
                rig.session.previousChapter()
                rig.session.skipBack()
                rig.session.skipBack()
                runCurrent()
                rig.engine.positionMs.value shouldBe 100_000
                rig.session.playingPart.value
                    ?.entryId shouldBe secondTale.entryId
            }
        }

        test("Play after its end starts it over, and Next there does nothing") {
            partTest {
                plays(secondTale, at = 200_000)
                rig.session.nextChapter()
                runCurrent()
                rig.engine.loads.size shouldBe 1
                rig.session.playPause()
                runCurrent()
                rig.engine.loads.last() shouldBe (winterTales to PlaybackStart.At(100_000))
                rig.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        context("in a book that is finished") {
            test("a part paused part of the way is paused, and goes on from there") {
                partTest {
                    finished()
                    plays(secondTale, at = 150_000)
                    rig.session.playPause()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Paused
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.loads.size shouldBe 1
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        context("the listener leaves the part, and nothing stops them after that,") {
            test("by going on at its end") {
                partTest {
                    plays(secondTale, at = 200_000)
                    rig.session.partPlay.keepPlaying()
                    runCurrent()
                    playsOnAsTheBook()
                }
            }

            test("by a chapter outside it") {
                partTest {
                    plays(secondTale, at = 150_000)
                    rig.session.seekToChapter(2)
                    runCurrent()
                    rig.engine.positionMs.value shouldBe 200_000
                    playsOnAsTheBook()
                }
            }

            test("by the whole book in a reading order, which plays on from where it is") {
                partTest {
                    plays(secondTale, at = 150_000)
                    rig.session.playWholeBook(winterTales)
                    runCurrent()
                    rig.engine.loads.size shouldBe 1
                    playsOnAsTheBook()
                }
            }

            test("by the whole book while the part is still loading") {
                partTest {
                    rig.engine.loadSuspension = { CompletableDeferred<Unit>().await() }
                    rig.session.partPlay.play(secondTale)
                    runCurrent()
                    rig.engine.loadSuspension = {}
                    rig.session.playWholeBook(winterTales)
                    runCurrent()
                    rig.engine.loads.last() shouldBe (winterTales to PlaybackStart.Resume)
                    playsOnAsTheBook()
                }
            }
        }

        context("Play on the book the part is in") {
            test("goes on with the part when it is paused") {
                partTest {
                    plays(secondTale, at = 150_000)
                    rig.session.playPause()
                    runCurrent()
                    rig.session.playBook(winterTales, null)
                    runCurrent()
                    rig.engine.loads.size shouldBe 1
                    rig.engine.positionMs.value shouldBe 150_000
                    playsTheSecondTale()
                }
            }

            test("changes nothing while it plays") {
                partTest {
                    plays(secondTale, at = 150_000)
                    rig.session.playBook(winterTales, null)
                    runCurrent()
                    rig.engine.loads.size shouldBe 1
                    playsTheSecondTale()
                }
            }

            test("and a second tap while the part loads is swallowed") {
                partTest {
                    rig.engine.loadSuspension = { CompletableDeferred<Unit>().await() }
                    rig.session.partPlay.play(secondTale)
                    runCurrent()
                    rig.session.playBook(winterTales, null)
                    runCurrent()
                    rig.engine.loads shouldBe [winterTales to PlaybackStart.Part]
                    rig.session.playingPart.value
                        ?.entryId shouldBe secondTale.entryId
                }
            }

            test("starts the part over once it has ended") {
                partTest {
                    plays(secondTale, at = 200_000)
                    rig.session.playBook(winterTales, null)
                    runCurrent()
                    rig.engine.loads.last() shouldBe (winterTales to PlaybackStart.Resume)
                    playsTheSecondTale()
                }
            }

            test("plays the book itself once the whole of it is finished") {
                partTest {
                    plays(secondTale, at = 200_000)
                    finished()
                    rig.session.playBook(winterTales, null)
                    runCurrent()
                    rig.session.playingPart.value
                        .shouldBeNull()
                }
            }

            test("from a widget or an assistant goes on with the paused part") {
                partTest {
                    plays(secondTale, at = 150_000)
                    rig.session.playPause()
                    runCurrent()
                    rig.session.playBookFor(CallerStart(winterTales))
                    runCurrent()
                    rig.engine.positionMs.value shouldBe 150_000
                    playsTheSecondTale()
                }
            }

            test("from a widget or an assistant starts the part over once it has ended") {
                partTest {
                    plays(secondTale, at = 200_000)
                    rig.session.playBookFor(CallerStart(winterTales))
                    runCurrent()
                    rig.engine.loads.last() shouldBe (winterTales to PlaybackStart.Resume)
                    playsTheSecondTale()
                }
            }

            [150_000L, 200_000L].forEach { left ->
                test("from a widget or an assistant plays the book itself once the whole of it is finished, left at $left") {
                    partTest {
                        plays(secondTale, at = left)
                        if (rig.loaded.phase == PlayerPhase.Playing) rig.session.playPause()
                        runCurrent()
                        finished()
                        rig.session.playBookFor(CallerStart(winterTales))
                        runCurrent()
                        rig.session.playingPart.value
                            .shouldBeNull()
                        rig.loaded.phase shouldBe PlayerPhase.Playing
                    }
                }
            }
        }

        test("the book opened from the end credits starts before them, or it would be finished a minute later") {
            partTest {
                plays(lastTale, at = 299_000)
                rig.session.playWholeBook(winterTales)
                runCurrent()
                rig.engine.loads.last() shouldBe (winterTales to PlaybackStart.At(lastTale.placeToSave(299_000)))
                rig.session.playingPart.value
                    .shouldBeNull()
            }
        }

        test("a part that ends the book can't be played past its end") {
            partTest {
                plays(lastTale, at = 300_000)
                rig.engine.calls.clear()
                rig.session.partPlay.keepPlaying()
                runCurrent()
                rig.engine.calls.shouldBeEmpty()
                rig.loaded.phase shouldBe PlayerPhase.Finished
            }
        }

        context("a sleep timer") {
            test("goes with the part that ends") {
                partTest {
                    [SleepTimerMode.EndOfChapter, SleepTimerMode.Duration(30)].forEach { mode ->
                        plays(secondTale, at = 150_000)
                        rig.session.setSleepTimer(mode)
                        runCurrent()
                        rig.engine.setPosition(200_000)
                        runCurrent()
                        rig.session.sleepTimerState.value shouldBe SleepTimerState.Inactive
                        rig.loaded.phase shouldBe PlayerPhase.Finished
                        (rig.engine.calls.lastOrNull { it.startsWith("setVolume") } ?: "setVolume:1.0") shouldBe "setVolume:1.0"
                    }
                }
            }

            test("that is fading out gives full volume back when the part ends") {
                partTest {
                    plays(secondTale, at = 150_000)
                    rig.session.setSleepTimer(SleepTimerMode.Duration(1))
                    testScheduler.advanceTimeBy(60_500)
                    runCurrent()
                    rig.session.sleepTimerState.value shouldBe SleepTimerState.FadingOut
                    rig.engine.setPosition(200_000)
                    runCurrent()
                    rig.engine.calls.last { it.startsWith("setVolume") } shouldBe "setVolume:1.0"
                    rig.session.sleepTimerState.value shouldBe SleepTimerState.Inactive
                    rig.loaded.phase shouldBe PlayerPhase.Finished
                }
            }
        }

        test("a skip to the end of the part while the sound fades out falls silent before the volume is back") {
            // The app's own player scope is immediate: there a cancelled fade puts the volume back at once.
            partTest(isImmediate = true) {
                plays(secondTale, at = 150_000)
                rig.session.setSleepTimer(SleepTimerMode.Duration(1))
                testScheduler.advanceTimeBy(60_500)
                runCurrent()
                rig.session.sleepTimerState.value shouldBe SleepTimerState.FadingOut
                rig.engine.calls.clear()
                rig.session.seekTo(200_000)
                runCurrent()
                rig.engine.calls.first { it == "pause" || it == "setVolume:1.0" } shouldBe "pause"
                rig.engine.calls shouldContain "setVolume:1.0"
                rig.loaded.phase shouldBe PlayerPhase.Finished
            }
        }

        test("closing the player forgets the part") {
            partTest {
                plays(secondTale, at = 150_000)
                rig.session.closeBook()
                runCurrent()
                rig.session.playingPart.value
                    .shouldBeNull()
            }
        }

        context("moves on a part that is not prepared") {
            test("are shown and kept inside it") {
                partTest {
                    plays(secondTale, at = 150_000)
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.CouldNotStart())
                    rig.session.partPlay.play(lastTale)
                    runCurrent()
                    rig.session.dismissError()
                    runCurrent()
                    rig.session.positionMs.value shouldBe 200_000
                    rig.session.seekTo(10_000)
                    runCurrent()
                    rig.session.positionMs.value shouldBe 200_000
                }
            }
        }
    })

private class PartTest(
    val scope: TestScope,
    val rig: PlayerSessionRig,
) {
    val testScheduler get() = scope.testScheduler

    fun runCurrent() = scope.runCurrent()

    fun plays(
        part: PlayingPart,
        at: Long,
    ) {
        rig.engine.preparedPositionMs = part.startMs
        rig.session.partPlay.play(part)
        runCurrent()
        rig.engine.calls.clear()
        rig.engine.setPosition(at)
        runCurrent()
    }

    /** [part] has ended: the player was stopped once, at its last place, and is never told to go anywhere else. */
    fun endedAt(part: PlayingPart) {
        rig.engine.calls.count { it == "pause" } shouldBe 1
        rig.engine.positionMs.value shouldBe part.stopMs
        rig.engine.calls shouldNotContain "play"
        rig.loaded.phase shouldBe PlayerPhase.Finished
        rig.session.playingPart.value
            ?.entryId shouldBe part.entryId
    }

    fun playsTheSecondTale() {
        rig.session.playingPart.value
            ?.entryId shouldBe secondTale.entryId
        rig.loaded.phase shouldBe PlayerPhase.Playing
    }

    fun playsOnAsTheBook() {
        rig.session.playingPart.value
            .shouldBeNull()
        rig.loaded.phase shouldBe PlayerPhase.Playing
        rig.engine.setPosition(230_000)
        runCurrent()
        rig.loaded.phase shouldBe PlayerPhase.Playing
    }

    suspend fun finished() {
        val _ = rig.positions.savePlaybackState(winterTales, PlaybackUpdate.BookFinished(300_000))
        runCurrent()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun partTest(
    isImmediate: Boolean = false,
    block: suspend PartTest.() -> Unit,
) = runTest {
    val rig =
        PlayerSessionRig(
            testScope = this,
            playerContext = if (isImmediate) UnconfinedTestDispatcher(testScheduler) else null,
        )
    try {
        rig.withBook(winterTales.value)
        runCurrent()
        PartTest(this, rig).block()
    } finally {
        rig.close()
    }
}
