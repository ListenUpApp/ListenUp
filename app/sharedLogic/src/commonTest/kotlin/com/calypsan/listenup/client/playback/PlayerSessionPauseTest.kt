package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class PlayerSessionPauseTest :
    FunSpec({
        test("pause pauses a playing book") {
            playing { rig ->
                rig.session.pause()
                runCurrent()
                rig.loaded.phase shouldBe PlayerPhase.Paused
            }
        }

        test("a pause that arrives after the book was paused leaves it paused") {
            playing { rig ->
                rig.session.pause()
                runCurrent()
                rig.session.pause()
                runCurrent()
                rig.loaded.phase shouldBe PlayerPhase.Paused
            }
        }

        test("a pause of a restored book, or with nothing loaded, starts nothing") {
            for (stored in [null, "b1"]) {
                runTest {
                    val rig = PlayerSessionRig(this, storedBookId = stored)
                    try {
                        rig.withBook("b1")
                        runCurrent()
                        rig.session.pause()
                        runCurrent()
                        rig.engine.calls shouldBe []
                    } finally {
                        rig.close()
                    }
                }
            }
        }

        test("a pause while the book is still loading calls the load off, and nothing plays later") {
            loading(startAtMs = null) { rig, ready ->
                rig.session.pause()
                runCurrent()
                rig.loaded.phase shouldBe PlayerPhase.Restored

                ready.complete(Unit)
                runCurrent()

                rig.loaded.phase shouldBe PlayerPhase.Restored
                rig.engine.phase.value shouldBe EnginePhase.IDLE
                rig.session.preparingBookId.value shouldBe null
            }
        }

        test("Play after a load was paused starts where that load would have") {
            loading(startAtMs = 120_000) { rig, ready ->
                rig.session.pause()
                runCurrent()
                ready.complete(Unit)

                rig.session.playPause()
                runCurrent()

                rig.loaded.phase shouldBe PlayerPhase.Playing
                rig.engine.positionMs.value shouldBe 120_000
            }
        }

        test("Play after a load was paused starts where the listener moved it meanwhile") {
            loading(startAtMs = 120_000) { rig, ready ->
                rig.session.seekTo(210_000)
                rig.session.pause()
                runCurrent()
                ready.complete(Unit)

                rig.session.playPause()
                runCurrent()

                rig.engine.positionMs.value shouldBe 210_000
            }
        }
    })

/** [body] with b1's load in flight from [startAtMs], held there until its second argument completes. */
private suspend fun loading(
    startAtMs: Long?,
    body: suspend TestScope.(PlayerSessionRig, CompletableDeferred<Unit>) -> Unit,
) = runTest {
    val rig = PlayerSessionRig(this)
    val ready = CompletableDeferred<Unit>()
    try {
        rig.withBook("b1")
        rig.engine.loadSuspension = { ready.await() }
        runCurrent()
        rig.session.playBook(BookId("b1"), startAtMs)
        runCurrent()
        rig.loaded.phase shouldBe PlayerPhase.Preparing
        body(rig, ready)
    } finally {
        rig.close()
    }
}

private suspend fun playing(body: suspend TestScope.(PlayerSessionRig) -> Unit) =
    runTest {
        val rig = PlayerSessionRig(this)
        try {
            rig.withBook("b1")
            runCurrent()
            rig.session.playBook(BookId("b1"), startAtMs = null)
            runCurrent()
            rig.loaded.phase shouldBe PlayerPhase.Playing
            body(rig)
        } finally {
            rig.close()
        }
    }
