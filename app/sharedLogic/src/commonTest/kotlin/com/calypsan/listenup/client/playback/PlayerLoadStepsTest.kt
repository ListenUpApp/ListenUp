package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class PlayerLoadStepsTest :
    FunSpec({
        test("a scrub queued while preparing lands on the engine, clamped to the book, and the start is spent") {
            val engine = FakePlayerEngine().apply { durationMs.value = 300_000L }

            engine.applySeekQueuedWhilePreparing(PlaybackStart.At(400_000L)) shouldBe PlaybackStart.Resume
            engine.calls shouldBe ["seekTo:299999"]
        }

        test("with no scrub queued the engine is left where it is and the start is handed back unchanged") {
            val engine = FakePlayerEngine().apply { durationMs.value = 300_000L }

            engine.applySeekQueuedWhilePreparing(PlaybackStart.Resume) shouldBe PlaybackStart.Resume
            engine.calls shouldBe emptyList()
        }
    })
