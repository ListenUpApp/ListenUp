package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.fake.FakePlayer
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent

/** A book that is no part of anything: exactly what the player is told, what is saved and what the listener is shown. */
@OptIn(ExperimentalCoroutinesApi::class)
class OrdinaryBookTest :
    FunSpec({
        [false, true].forEach { serviceSaves ->
            val playsFromTheStart =
                if (serviceSaves) {
                    "load, speed, seek 0, play, restarted 0, started 0, shows Playing"
                } else {
                    "load, speed, play, restarted 0, started 0, shows Playing"
                }
            context(if (serviceSaves) "where a service saves, as on Android," else "where the manager saves,") {
                test("played in the app, paused and played again") {
                    ordinarySpec(serviceSaves) {
                        app.playBook(tales, null)
                        happens() shouldBe "load, speed, seek 600000, play, started 600000, shows Playing"
                        rig.heard(5_000)
                        app.playPause()
                        happens() shouldBe
                            if (serviceSaves) {
                                "pause, at 605000, at 605000, shows Paused"
                            } else {
                                "pause, at 605000, shows Paused"
                            }
                        app.playPause()
                        happens() shouldBe "play, started 605000, shows Playing"
                    }
                }

                test("played by a headset once it is paused") {
                    ordinarySpec(serviceSaves) {
                        isPaused()
                        rig.player.play()
                        happens() shouldBe "play, started 605000, shows Playing"
                        rig.player.pause()
                        happens() shouldBe "pause, at 605000, shows Paused"
                    }
                }

                test("opened again while it plays, and moved to a chapter") {
                    ordinarySpec(serviceSaves) {
                        rig.chaptersOfTales()
                        isPlaying()
                        app.playBook(tales, null)
                        happens() shouldBe "play, shows Playing"
                        app.seekToChapter(2)
                        happens() shouldBe
                            if (serviceSaves) {
                                "seek 3600000, shows Playing"
                            } else {
                                "seek 3600000, at 3600000, at 3600000, shows Playing"
                            }
                    }
                }

                test("in place of another book that plays") {
                    ordinarySpec(serviceSaves) {
                        isPlaying()
                        app.playBook(BookId("book-a"), null)
                        happens() shouldBe
                            if (serviceSaves) {
                                "pause, load, speed, seek 0, play, at 605000, started 0, shows Playing"
                            } else {
                                "pause, load, speed, play, at 605000, started 0, shows Playing"
                            }
                    }
                }

                test("whose stream breaks, and is retried") {
                    ordinarySpec(serviceSaves) {
                        isPlaying()
                        rig.player.emitState(PlaybackState.Error(PlaybackError.ConnectionLost()))
                        rig.testScope.testScheduler.advanceTimeBy(2 * MIN)
                        happens() shouldBe
                            if (serviceSaves) {
                                "pause, at 605000, shows Failed"
                            } else {
                                "pause, at 605000, rests 605000, shows Failed"
                            }
                        app.retry()
                        happens() shouldBe "load, speed, seek 605000, play, started 605000, shows Playing"
                    }
                }

                test("that can't be loaded again once it is finished, and is played by a headset instead") {
                    ordinarySpec(serviceSaves) {
                        isPaused()
                        rig.finishTales()
                        happens() shouldBe "finished, shows Finished"
                        rig.server.fails = true
                        app.playBook(tales, null)
                        happens() shouldBe "shows Failed"
                        rig.player.play()
                        happens() shouldBe
                            if (serviceSaves) {
                                "play, restarted 605000, started 605000, shows Failed"
                            } else {
                                "play, shows Failed"
                            }
                        rig.player.pause()
                        happens() shouldBe
                            if (serviceSaves) {
                                "pause, at 605000, shows Failed"
                            } else {
                                "pause, shows Failed"
                            }
                    }
                }

                test("heard to its end, and played again") {
                    ordinarySpec(serviceSaves) {
                        isPlaying()
                        reachesTheEnd()
                        happens() shouldBe if (serviceSaves) "finished, finished, shows Finished" else "finished, shows Finished"
                        app.playPause()
                        happens() shouldBe playsFromTheStart
                    }
                }

                test("paused in its end credits, and played again") {
                    ordinarySpec(serviceSaves) {
                        isPlaying()
                        rig.player.advancePosition(TALES_MS - 30_000)
                        val _ = happens()
                        app.playPause()
                        happens() shouldBe "pause, finished, shows Finished"
                        app.playPause()
                        happens() shouldBe playsFromTheStart
                    }
                }

                test("opened again long after it was finished") {
                    ordinarySpec(serviceSaves) {
                        rig.finishTales()
                        happens() shouldBe "finished, shows nothing"
                        app.playBook(tales, null)
                        happens() shouldBe playsFromTheStart
                    }
                }

                test("closed while it plays, and closed while it is paused") {
                    ordinarySpec(serviceSaves) {
                        isPlaying()
                        app.closeBook()
                        happens() shouldBe
                            if (serviceSaves) {
                                "release, at 605000, shows nothing"
                            } else {
                                "pause, at 605000, rests 605000, shows nothing"
                            }
                        isPaused()
                        app.closeBook()
                        happens() shouldBe
                            if (serviceSaves) {
                                "release, rests 610000, shows nothing"
                            } else {
                                "pause, rests 610000, shows nothing"
                            }
                    }
                }
            }
        }
    })

/** [tales], left ten minutes in. */
@OptIn(ExperimentalCoroutinesApi::class)
private class OrdinaryBook(
    val rig: JumpRig,
) {
    val app = rig.session.session
    private var callsSeen = 0
    private var savesSeen = 0
    private val errors = mutableListOf<String>()

    init {
        val _ = rig.session.scope.launch { rig.errorBus.errors.collect { errors += it.code } }
    }

    fun isPlaying() {
        app.playBook(tales, null)
        rig.testScope.runCurrent()
        rig.heard(5_000)
        val _ = happens()
    }

    fun isPaused() {
        isPlaying()
        app.playPause()
        val _ = happens()
    }

    /** The player runs out of audio where the book ends. */
    fun reachesTheEnd() {
        rig.player.advancePosition(TALES_MS)
        val _ = happens()
        rig.player.emitState(PlaybackState.Ended)
    }

    /** What has happened since this was last asked: the player's commands, the saves, the errors, and what is shown. */
    fun happens(): String {
        rig.testScope.runCurrent()
        val calls =
            rig.player.calls
                .drop(callsSeen)
                .map(::told)
        val saves = rig.saves.drop(savesSeen).map(::saved)
        callsSeen = rig.player.calls.size
        savesSeen = rig.saves.size
        val shown = (app.state.value as? PlayerSessionState.Loaded)?.phase
        val all = calls + saves + errors.map { "error $it" } + "shows ${shown?.let { it::class.simpleName } ?: "nothing"}"
        errors.clear()
        return all.joinToString()
    }

    private fun told(call: FakePlayer.Call): String =
        when (call) {
            is FakePlayer.Call.Load -> "load"
            is FakePlayer.Call.SeekTo -> "seek ${call.positionMs}"
            is FakePlayer.Call.SetSpeed -> "speed"
            FakePlayer.Call.Play -> "play"
            FakePlayer.Call.Pause -> "pause"
            FakePlayer.Call.Release -> "release"
        }

    private fun saved(update: PlaybackUpdate): String =
        when (update) {
            is PlaybackUpdate.PlaybackStarted -> "started ${update.positionMs}"

            is PlaybackUpdate.PeriodicUpdate -> "at ${update.positionMs}"

            is PlaybackUpdate.RestingPlace -> "rests ${update.positionMs}"

            is PlaybackUpdate.Restart -> "restarted ${update.positionMs}"

            is PlaybackUpdate.BookFinished -> "finished"

            is PlaybackUpdate.Position,
            is PlaybackUpdate.Speed,
            is PlaybackUpdate.SpeedReset,
            is PlaybackUpdate.VolumeBoost,
            is PlaybackUpdate.BoostReset,
            is PlaybackUpdate.MeasuredGain,
            is PlaybackUpdate.PlaybackPaused,
            is PlaybackUpdate.MarkComplete,
            is PlaybackUpdate.FinishedByParts,
            PlaybackUpdate.DiscardProgress,
            is PlaybackUpdate.DismissFinishedCard,
            is PlaybackUpdate.SettlePartsQuestion,
            is PlaybackUpdate.PutBack,
            -> update.toString()
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun ordinarySpec(
    serviceSaves: Boolean,
    block: suspend OrdinaryBook.() -> Unit,
) = partSpec(serviceSaves = serviceSaves) {
    if (serviceSaves) startService()
    savePlace(tales, 10 * MIN)
    testScope.runCurrent()
    OrdinaryBook(this).block()
}
