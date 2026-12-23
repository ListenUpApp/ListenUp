package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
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
    })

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
