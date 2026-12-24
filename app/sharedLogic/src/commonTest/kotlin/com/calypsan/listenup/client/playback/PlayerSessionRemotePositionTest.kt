package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.test.ownDispatcher
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.positionFor
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val HOUR = 3_600_000L
private const val BOOK_MS = 10 * HOUR

/** The stamp this device's own last save carried, before it paused. */
private const val OWN_STAMP = 1_000L

/** A later stamp: another device listened after this one paused. */
private const val LATER_STAMP = 2_000L

/** [rowAt] [positionMs] for "b1", stamped [lastPlayedAtMs]. */
private fun rowAt(
    positionMs: Long,
    lastPlayedAtMs: Long,
    isFinished: Boolean = false,
) = positionFor("b1", positionMs = positionMs, isFinished = isFinished).copy(lastPlayedAtMs = lastPlayedAtMs)

/** Play "b1" from 1 h (this device's own save), then pause it, leaving the engine holding the book at 1 h. */
private fun TestScope.pausedAtOneHour(rig: PlayerSessionRig) {
    rig.withBook("b1", chapters = [], durationMs = BOOK_MS)
    rig.engine.preparedPositionMs = HOUR
    rig.positions.setPosition(rowAt(HOUR, OWN_STAMP))
    runCurrent()
    rig.session.playBook(BookId("b1"), startAtMs = null)
    runCurrent()
    rig.engine.pause()
    runCurrent()
}

/** Play "b1" from 1 h, lose its stream past the grace, and leave the error standing. */
private fun TestScope.haltedAtOneHour(rig: PlayerSessionRig) {
    rig.withBook("b1", chapters = [], durationMs = BOOK_MS)
    rig.engine.preparedPositionMs = HOUR
    rig.positions.setPosition(rowAt(HOUR, OWN_STAMP))
    runCurrent()
    rig.session.playBook(BookId("b1"), startAtMs = null)
    runCurrent()
    rig.engine.phase.value = EnginePhase.BUFFERING
    rig.engine.error.value = PlaybackError.ConnectionLost()
    runCurrent()
    advanceTimeBy(PLAYBACK_DROP_GRACE)
    runCurrent()
    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.ConnectionLost())
}

/** The ways the listener starts a halted book again from the bar. */
private enum class BarRestart(
    val label: String,
) {
    Retry("the bar's Retry"),
    DismissThenPlay("Dismiss, then Play"),
}

private fun TestScope.restart(
    rig: PlayerSessionRig,
    how: BarRestart,
) {
    when (how) {
        BarRestart.Retry -> {
            rig.session.retry()
        }

        BarRestart.DismissThenPlay -> {
            rig.session.dismissError()
            runCurrent()
            (rig.loaded.phase is PlayerPhase.Failed) shouldBe false
            rig.session.playPause()
        }
    }
}

class PlayerSessionRemotePositionTest :
    FunSpec({
        test("a paused engine adopts a newer row from another device: Play seeks to it, then plays") {
            runTest {
                val rig = PlayerSessionRig(this)
                try {
                    pausedAtOneHour(rig)
                    rig.positions.setPosition(rowAt(3 * HOUR, LATER_STAMP))
                    runCurrent()
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    rig.engine.loads.size shouldBe 1
                    rig.engine.calls.takeLast(3) shouldContainExactly ["seekTo:${3 * HOUR}", "clearError", "play"]
                } finally {
                    rig.close()
                }
            }
        }

        test("a row this device already accounts for (same stamp) is not adopted, however far it is") {
            runTest {
                val rig = PlayerSessionRig(this)
                try {
                    pausedAtOneHour(rig)
                    rig.positions.setPosition(rowAt(3 * HOUR, OWN_STAMP))
                    runCurrent()
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    rig.engine.calls.takeLast(2) shouldContainExactly ["clearError", "play"]
                    rig.engine.calls.filter { it.startsWith("seekTo") } shouldBe []
                } finally {
                    rig.close()
                }
            }
        }

        test("a newer row within 5 s of the playhead (this device's own pause save) is not a reason to seek") {
            runTest {
                val rig = PlayerSessionRig(this)
                try {
                    pausedAtOneHour(rig)
                    rig.positions.setPosition(rowAt(HOUR + 4_000, LATER_STAMP))
                    runCurrent()
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    rig.engine.calls.takeLast(2) shouldContainExactly ["clearError", "play"]
                    rig.engine.calls.filter { it.startsWith("seekTo") } shouldBe []
                } finally {
                    rig.close()
                }
            }
        }

        test("the headset's play/pause adopts the newer row the same way") {
            runTest {
                val rig = PlayerSessionRig(this)
                try {
                    pausedAtOneHour(rig)
                    rig.positions.setPosition(rowAt(3 * HOUR, LATER_STAMP))
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Paused
                    rig.session.playPause()
                    rig.engine.loads.size shouldBe 1
                    rig.engine.calls.takeLast(3) shouldContainExactly ["seekTo:${3 * HOUR}", "clearError", "play"]
                } finally {
                    rig.close()
                }
            }
        }

        test("a newer row that finished the book is not resumed from the old place: Play decides from the finish") {
            runTest {
                val rig = PlayerSessionRig(this)
                try {
                    pausedAtOneHour(rig)
                    rig.positions.setPosition(rowAt(BOOK_MS, LATER_STAMP, isFinished = true))
                    runCurrent()
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    runCurrent()
                    rig.engine.calls shouldNotContain "seekTo:$HOUR"
                    rig.engine.loads.map { it.second } shouldContainExactly
                        [PlaybackStart.Resume, PlaybackStart.Resume]
                } finally {
                    rig.close()
                }
            }
        }

        BarRestart.entries.forEach { how ->
            listOf(false, true).forEach { isFinished ->
                test("${how.label} on a halted book starts from a newer row another device ${if (isFinished) "finished at" else "saved"}") {
                    runTest {
                        val rig = PlayerSessionRig(this)
                        try {
                            haltedAtOneHour(rig)
                            rig.positions.setPosition(rowAt(3 * HOUR, LATER_STAMP, isFinished))
                            runCurrent()
                            restart(rig, how)
                            runCurrent()
                            rig.engine.loads.map { it.second } shouldContainExactly
                                [PlaybackStart.Resume, if (how == BarRestart.Retry) PlaybackStart.GoOn else PlaybackStart.Resume]
                        } finally {
                            rig.close()
                        }
                    }
                }
            }

            test("${how.label} on a halted book starts where it stopped when the newer row is this device's own save") {
                runTest {
                    val rig = PlayerSessionRig(this)
                    try {
                        haltedAtOneHour(rig)
                        rig.positions.setPosition(rowAt(HOUR - 4_000, LATER_STAMP))
                        runCurrent()
                        restart(rig, how)
                        runCurrent()
                        rig.engine.loads
                            .last()
                            .second shouldBe PlaybackStart.At(HOUR, isGoingOn = true)
                    } finally {
                        rig.close()
                    }
                }
            }

            test("${how.label} on a halted book starts at a place the listener picked, even over a newer row") {
                runTest {
                    val rig = PlayerSessionRig(this)
                    try {
                        haltedAtOneHour(rig)
                        rig.positions.setPosition(rowAt(3 * HOUR, LATER_STAMP))
                        runCurrent()
                        rig.session.seekTo(2 * HOUR)
                        restart(rig, how)
                        runCurrent()
                        rig.engine.loads
                            .last()
                            .second shouldBe PlaybackStart.At(2 * HOUR, isGoingOn = true)
                    } finally {
                        rig.close()
                    }
                }
            }
        }

        test("a chapter tap that never reached audio wins over a newer row") {
            runTest {
                val rig = PlayerSessionRig(this)
                try {
                    pausedAtOneHour(rig)
                    rig.session.closeBook()
                    runCurrent()
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    rig.session.playBook(BookId("b1"), startAtMs = 2 * HOUR)
                    runCurrent()
                    rig.engine.error.value = PlaybackError.ConnectionLost()
                    rig.engine.phase.value = EnginePhase.PAUSED
                    runCurrent()
                    rig.positions.setPosition(rowAt(3 * HOUR, LATER_STAMP))
                    runCurrent()
                    rig.session.retry()
                    runCurrent()
                    rig.engine.loads
                        .last()
                        .second shouldBe PlaybackStart.At(2 * HOUR)
                } finally {
                    rig.close()
                }
            }
        }

        listOf(PlaybackError.AutoplayBlocked(), PlaybackError.BlockedInBackground()).forEach { blocked ->
            test("Play on a start that was blocked (${blocked.code}) adopts the newer row, then plays") {
                runTest {
                    val rig = PlayerSessionRig(this)
                    try {
                        pausedAtOneHour(rig)
                        rig.engine.error.value = blocked
                        runCurrent()
                        rig.positions.setPosition(rowAt(3 * HOUR, LATER_STAMP))
                        runCurrent()
                        rig.session.playPause()
                        rig.engine.loads.size shouldBe 1
                        rig.engine.calls.takeLast(3) shouldContainExactly ["seekTo:${3 * HOUR}", "clearError", "play"]
                    } finally {
                        rig.close()
                    }
                }
            }
        }

        test("a place the listener picked on a blocked start wins over a newer row, and plays from there") {
            runTest {
                val rig = PlayerSessionRig(this)
                try {
                    pausedAtOneHour(rig)
                    rig.engine.error.value = PlaybackError.BlockedInBackground()
                    runCurrent()
                    rig.positions.setPosition(rowAt(3 * HOUR, LATER_STAMP))
                    runCurrent()
                    rig.session.seekTo(2 * HOUR)
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.calls.takeLast(3) shouldContainExactly ["seekTo:${2 * HOUR}", "clearError", "play"]
                    rig.engine.setPosition(2 * HOUR + 1_000)
                    runCurrent()
                    rig.session.positionMs.value shouldBe 2 * HOUR + 1_000
                } finally {
                    rig.close()
                }
            }
        }

        test("after adopting the newer row, the first save of the listen records the adopted place") {
            runTest {
                val rig = PlayerSessionRig(this)
                val tracker =
                    ProgressTracker(
                        downloadRepository = FakeDownloadRepository(),
                        positionRepository = rig.positions,
                        scope = rig.scope,
                        errorBus = ErrorBus(),
                        saveDispatcher = rig.scope.ownDispatcher,
                    )
                try {
                    pausedAtOneHour(rig)
                    rig.positions.setPosition(rowAt(3 * HOUR, LATER_STAMP))
                    runCurrent()
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    runCurrent()
                    // What every engine's play transition reports: the playhead it starts from.
                    tracker.onPlaybackStarted(
                        bookId = BookId("b1"),
                        positionMs = rig.engine.positionMs.value,
                        speed = 1.0f,
                        durationMs = BOOK_MS,
                    )
                    runCurrent()
                    (rig.positions.get(BookId("b1")) as AppResult.Success).data?.positionMs shouldBe 3 * HOUR
                } finally {
                    rig.close()
                }
            }
        }
    })
