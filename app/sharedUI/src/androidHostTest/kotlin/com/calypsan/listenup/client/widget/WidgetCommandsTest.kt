package com.calypsan.listenup.client.widget

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class WidgetCommandsTest :
    FunSpec({
        test("play starts the widget's own book and then draws") {
            runTest {
                val rig = CommandRig()
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.player.played shouldContainExactly [BookId("orbit")]
                rig.refusals.shouldBeEmpty()
                rig.redraws shouldBe 1
            }
        }

        test("play connects the player before it starts anything, as nothing else has in a process the tap woke") {
            runTest {
                val rig = CommandRig()
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.playedWhenConnected shouldBe []
            }
        }

        test("nothing but a play connects the player") {
            runTest {
                val rig = CommandRig()
                rig.commands.run(WidgetCommand.Refresh)
                rig.commands.run(WidgetCommand.Pause)
                val signedOut = CommandRig(nowListening = flowOf(NowListening.SignedOut))
                signedOut.commands.run(WidgetCommand.Play("orbit"))
                rig.playedWhenConnected shouldBe null
                signedOut.playedWhenConnected shouldBe null
            }
        }

        test("a book that can't start says why, and the widget is drawn again") {
            runTest {
                val error = PlaybackError.CouldNotStart()
                val rig = CommandRig(outcome = AppResult.Failure(error))
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.refusals shouldContainExactly [error]
                rig.redraws shouldBe 1
            }
        }

        test("a widget still showing the last account's book plays nothing after sign-out") {
            runTest {
                val rig = CommandRig(nowListening = flowOf(NowListening.SignedOut))
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.player.played.shouldBeEmpty()
                rig.redraws shouldBe 1
            }
        }

        test("pause pauses, and the system's check only draws") {
            runTest {
                val rig = CommandRig()
                rig.commands.run(WidgetCommand.Refresh)
                rig.player.pauses shouldBe 0
                rig.commands.run(WidgetCommand.Pause)
                rig.player.pauses shouldBe 1
                rig.redraws shouldBe 2
            }
        }

        test("the slowest tap still ends inside the ten seconds a foreground broadcast has") {
            runTest {
                val rig = CommandRig(nowListening = flow { awaitCancellation() }, startTakesAllItsTime = true, drawsNever = true)
                rig.commands.run(WidgetCommand.Play("orbit"))
                currentTime shouldBeLessThan 10.seconds.inWholeMilliseconds
            }
        }
    })

private class CommandRig(
    outcome: AppResult<BookId> = AppResult.Success(BookId("orbit")),
    nowListening: Flow<NowListening> = flowOf(listening()),
    startTakesAllItsTime: Boolean = false,
    drawsNever: Boolean = false,
) {
    val player = FakeWidgetPlayer(outcome, startTakesAllItsTime)
    val refusals = mutableListOf<AppError>()
    var redraws = 0

    /** What had been played by the time the player was connected; null while it is not. */
    var playedWhenConnected: List<BookId>? = null
    val commands =
        WidgetCommands(
            player = player,
            nowListening = nowListening,
            connectPlayer = { playedWhenConnected = player.played.toList() },
            onRefused = { refusals += it },
        ) {
            redraws++
            if (drawsNever) awaitCancellation()
        }
}

private class FakeWidgetPlayer(
    private val outcome: AppResult<BookId>,
    private val takesAllItsTime: Boolean,
) : WidgetPlayer {
    val played = mutableListOf<BookId>()
    var pauses = 0

    override suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<BookId> {
        played += bookId
        if (takesAllItsTime) delay(within)
        return outcome
    }

    override fun pause() {
        pauses++
    }
}
