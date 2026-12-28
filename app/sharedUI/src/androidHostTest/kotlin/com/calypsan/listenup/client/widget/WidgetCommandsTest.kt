package com.calypsan.listenup.client.widget

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.playback.StartEnding
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.testing.BusyDatabase
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class) // currentTime and testTimeSource
class WidgetCommandsTest :
    FunSpec({
        test("play starts the widget's own book and then draws") {
            runTest {
                val rig = CommandRig(testTimeSource)
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.player.played shouldContainExactly [BookId("orbit")]
                rig.refusals.shouldBeEmpty()
                rig.redraws shouldBe 1
            }
        }

        test("play connects the player before it starts anything, as nothing else has in a process the tap woke") {
            runTest {
                val rig = CommandRig(testTimeSource)
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.playedWhenConnected shouldBe []
            }
        }

        test("nothing but a play connects the player") {
            runTest {
                val rig = CommandRig(testTimeSource)
                rig.commands.run(WidgetCommand.Refresh)
                rig.commands.run(WidgetCommand.Pause)
                val signedOut = CommandRig(testTimeSource, nowListening = flowOf(NowListening.SignedOut))
                signedOut.commands.run(WidgetCommand.Play("orbit"))
                rig.playedWhenConnected shouldBe null
                signedOut.playedWhenConnected shouldBe null
            }
        }

        test("a book that can't start says why, and the widget is drawn again") {
            runTest {
                val error = PlaybackError.CouldNotStart()
                val rig = CommandRig(testTimeSource, outcome = AppResult.Failure(error))
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.refusals shouldContainExactly [error]
                rig.redraws shouldBe 1
            }
        }

        test("a widget still showing the last account's book plays nothing after sign-out") {
            runTest {
                val rig = CommandRig(testTimeSource, nowListening = flowOf(NowListening.SignedOut))
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.player.played.shouldBeEmpty()
                rig.redraws shouldBe 1
            }
        }

        test("pause pauses, and the system's check only draws") {
            runTest {
                val rig = CommandRig(testTimeSource)
                rig.commands.run(WidgetCommand.Refresh)
                rig.player.pauses shouldBe 0
                rig.commands.run(WidgetCommand.Pause)
                rig.player.pauses shouldBe 1
                rig.redraws shouldBe 2
            }
        }

        test("a tap whose every step hangs still says why and ends inside eight seconds") {
            runTest {
                val rig = CommandRig(testTimeSource, nowListening = flow { awaitCancellation() }, everythingHangs = true)
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.refusals.single().shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                rig.redraws shouldBe 1
                currentTime shouldBeLessThanOrEqualTo 8.seconds.inWholeMilliseconds
            }
        }

        test("a tap that waits for a busy database still says why and ends inside eight seconds") {
            runTest {
                val lookup = BusyDatabase()
                val start = BusyDatabase()
                val rig = CommandRig(testTimeSource, nowListening = lookup.observe(), startWaitsFor = start)
                rig.commands.run(WidgetCommand.Play("orbit"))
                rig.player.played shouldContainExactly [BookId("orbit")]
                rig.refusals.single().shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                rig.redraws shouldBe 1
                currentTime shouldBeLessThanOrEqualTo 8.seconds.inWholeMilliseconds
            }
        }

        test("the time the tap took to start ListenUp counts against the book's start, not against saying why") {
            runTest {
                val rig =
                    CommandRig(testTimeSource, startTakesAllItsTime = true, outcome = AppResult.Failure(PlaybackError.CouldNotStart()))
                rig.commands.run(WidgetCommand.Play("orbit"), alreadySpent = 3.seconds)
                rig.refusals.size shouldBe 1
                currentTime shouldBeLessThanOrEqualTo 5.seconds.inWholeMilliseconds
            }
        }

        test("a phone too slow to start anything in time still says so") {
            runTest {
                val rig = CommandRig(testTimeSource)
                rig.commands.run(WidgetCommand.Play("orbit"), alreadySpent = 9.seconds)
                rig.player.played.shouldBeEmpty()
                rig.refusals.size shouldBe 1
            }
        }
    })

private class CommandRig(
    clock: TimeSource,
    outcome: AppResult<StartEnding> = AppResult.Success(StartEnding.Playing(BookId("orbit"))),
    nowListening: Flow<NowListening> = flowOf(listening()),
    startTakesAllItsTime: Boolean = false,
    everythingHangs: Boolean = false,
    startWaitsFor: BusyDatabase? = null,
) {
    val player = FakeWidgetPlayer(outcome, startTakesAllItsTime, startWaitsFor)
    val refusals = mutableListOf<AppError>()
    var redraws = 0

    /** What had been played by the time the player was connected; null while it is not. */
    var playedWhenConnected: List<BookId>? = null
    val commands: WidgetCommands =
        WidgetCommands(
            player = player,
            nowListening = nowListening,
            connectPlayer = {
                playedWhenConnected = player.played.toList()
                if (everythingHangs) awaitCancellation()
            },
            onRefused = { refusal ->
                refusals += refusal
                if (everythingHangs) awaitCancellation()
            },
            clock = clock,
        ) {
            redraws++
            if (everythingHangs) awaitCancellation()
        }
}

private class FakeWidgetPlayer(
    private val outcome: AppResult<StartEnding>,
    private val takesAllItsTime: Boolean,
    private val waitsFor: BusyDatabase?,
) : WidgetPlayer {
    val played = mutableListOf<BookId>()
    var pauses = 0

    override suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<StartEnding> {
        played += bookId
        if (takesAllItsTime) delay(within)
        waitsFor?.read()
        return outcome
    }

    override fun pause() {
        pauses++
    }
}
