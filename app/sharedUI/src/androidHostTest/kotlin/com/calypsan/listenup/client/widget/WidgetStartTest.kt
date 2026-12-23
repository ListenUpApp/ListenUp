package com.calypsan.listenup.client.widget

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.appfunctions.book
import com.calypsan.listenup.client.playback.EnginePhase
import com.calypsan.listenup.client.testing.SlowStartRig
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** A tap on the widget's Play, through the app's real starter and session, to what the listener is told. */
@OptIn(ExperimentalCoroutinesApi::class) // runCurrent and testTimeSource
class WidgetStartTest :
    FunSpec({
        test("a book paused from the widget while it loads is not reported as a failure") {
            tapped { rig ->
                rig.commands.run(WidgetCommand.Pause)
                rig.settle()

                rig.refusals.shouldBeEmpty()
            }
        }

        test("a book left for another one is not reported as a failure") {
            tapped { rig ->
                rig.start.session.playBook(BookId("other"), startAtMs = null)
                rig.start.engine.ready
                    .complete(Unit)
                rig.settle()

                rig.start.engine.loadedBookId.value shouldBe BookId("other")
                rig.refusals.shouldBeEmpty()
            }
        }

        test("a book the listener plays as well, and that plays, is not reported as a failure") {
            tapped { rig ->
                rig.start.session.playBook(BookId("orbit"), startAtMs = null)
                rig.start.engine.ready
                    .complete(Unit)
                rig.settle()

                rig.start.engine.phase.value shouldBe EnginePhase.PLAYING
                rig.refusals.shouldBeEmpty()
            }
        }

        test("a book that fails to load says why") {
            tapped { rig ->
                rig.start.engine.result = AppResult.Failure(PlaybackError.UnsupportedFormat())
                rig.start.engine.ready
                    .complete(Unit)
                rig.settle()

                rig.refusals shouldContainExactly [PlaybackError.UnsupportedFormat()]
            }
        }

        test("a book that never gets ready says it couldn't be started") {
            tapped { rig ->
                rig.settle()

                rig.refusals.single().shouldBeInstanceOf<PlaybackError.CouldNotStart>()
            }
        }
    })

/** Runs [body] with "orbit" tapped on the widget and still loading. */
private suspend fun tapped(body: suspend TestScope.(StartRig) -> Unit) =
    runTest {
        val rig = StartRig(this)
        try {
            runCurrent()
            rig.tap()
            runCurrent()
            rig.start.engine.loading shouldBe BookId("orbit")
            body(rig)
        } finally {
            rig.start.close()
        }
    }

private class StartRig(
    test: TestScope,
) {
    val start = SlowStartRig(test)
    val refusals = mutableListOf<AppError>()

    val commands =
        WidgetCommands(
            player =
                SessionWidgetPlayer(
                    session = start.session,
                    starter = start.starter,
                ),
            nowListening = flowOf(listening()),
            connectPlayer = {},
            onRefused = { refusals += it },
            clock = test.testTimeSource,
            redraw = {},
        )
    private val tap = start.scope.launch(start = CoroutineStart.LAZY) { commands.run(WidgetCommand.Play("orbit")) }

    fun tap() {
        tap.start()
    }

    /** Waits until the tap has been carried out, which takes at most its whole budget. */
    suspend fun settle() = tap.join()
}
