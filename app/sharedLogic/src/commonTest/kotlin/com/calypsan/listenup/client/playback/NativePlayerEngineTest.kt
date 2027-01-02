package com.calypsan.listenup.client.playback

import kotlinx.coroutines.async
import kotlinx.coroutines.test.currentTime
import app.cash.turbine.test
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.test.fake.preparedPlaybackFor
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext

class NativePlayerEngineTest :
    FunSpec({
        val chapters =
            [
                Chapter(id = "a", title = "A", duration = 100_000, startTime = 0),
                Chapter(id = "b", title = "B", duration = 100_000, startTime = 100_000),
            ]

        test("a load prepares in Kotlin, then hands Swift one Load with the prepared book") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepared = preparedPlaybackFor("b1", durationMs = 200_000, chapters = chapters, resumePositionMs = 150_000)
                    val engine = NativePlayerEngine(prepare = { _, _ -> AppResult.Success(prepared) }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume) shouldBe
                            AppResult.Success(EngineLoad(ServerConversion.COVERED))
                        awaitItem() shouldBe
                            EngineCommand.Load(bookId = "b1", prepared = prepared, generation = 1, isPlayPressed = true)
                    }
                    runCurrent()
                    engine.loadedBookId.value shouldBe BookId("b1")
                    engine.durationMs.value shouldBe 200_000
                    engine.positionMs.value shouldBe 150_000
                    engine.currentChapter.value!!.index shouldBe 1
                    engine.phase.value shouldBe EnginePhase.BUFFERING
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a load passes on that the server can't convert the book, for the session to explain a decode failure") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepared = preparedPlaybackFor("b1").copy(serverConversion = ServerConversion.UNAVAILABLE)
                    val engine = NativePlayerEngine(prepare = { _, _ -> AppResult.Success(prepared) }, scope = scope)
                    engine.load(BookId("b1"), start = PlaybackStart.Resume) shouldBe
                        AppResult.Success(EngineLoad(ServerConversion.UNAVAILABLE))
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a failed prepare sends nothing to Swift") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val engine =
                        NativePlayerEngine(prepare = { _, _ -> AppResult.Failure(PlaybackError.CouldNotStart()) }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume).shouldBeInstanceOf<AppResult.Failure>()
                        expectNoEvents()
                    }
                    engine.loadedBookId.value shouldBe null
                } finally {
                    scope.cancel()
                }
            }
        }

        test("commands arrive in the order they were issued") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepared = preparedPlaybackFor("b1")
                    val engine = NativePlayerEngine(prepare = { _, _ -> AppResult.Success(prepared) }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume)
                        engine.seekTo(30_000)
                        engine.play()
                        engine.setSpeed(1.5f)
                        engine.resetBoost(0f)
                        engine.setVolume(0.2f)
                        engine.pause()
                        engine.stop()
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        awaitItem() shouldBe EngineCommand.SeekTo(30_000)
                        awaitItem() shouldBe EngineCommand.Play
                        awaitItem() shouldBe EngineCommand.SetRate(1.5f, isReset = false)
                        awaitItem() shouldBe EngineCommand.SetBoostDb(0f, isReset = true)
                        awaitItem() shouldBe EngineCommand.SetVolume(0.2f)
                        awaitItem() shouldBe EngineCommand.Pause
                        awaitItem() shouldBe EngineCommand.Stop
                    }
                    engine.loadedBookId.value shouldBe null
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a stop that is waited for ends when Swift has let go of the audio") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val engine = NativePlayerEngine(prepare = { id, _ -> AppResult.Success(preparedPlaybackFor(id.value)) }, scope = scope)
                    engine.load(BookId("a"), start = PlaybackStart.Resume)
                    engine.commands.test {
                        awaitItem()
                        val stopping = async { engine.stopAndWait() }
                        awaitItem() shouldBe EngineCommand.StopAndReport
                        runCurrent()
                        stopping.isActive shouldBe true

                        engine.onUnloaded(generation = 1)
                        runCurrent()
                        stopping.isCompleted shouldBe true
                        engine.loadedBookId.value shouldBe null
                        cancelAndIgnoreRemainingEvents()
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a stop that Swift never answers is waited for three seconds, and one with no book not at all") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val engine = NativePlayerEngine(prepare = { id, _ -> AppResult.Success(preparedPlaybackFor(id.value)) }, scope = scope)
                    engine.stopAndWait()
                    currentTime shouldBe 0L

                    engine.load(BookId("a"), start = PlaybackStart.Resume)
                    engine.stopAndWait()
                    currentTime shouldBe 3_000L
                    engine.loadedBookId.value shouldBe null
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a stop that is waited for lets go of the book on the player's own thread, whoever asks") {
            runTest {
                val player = PlayersThread(StandardTestDispatcher(testScheduler))
                val scope = CoroutineScope(player)
                try {
                    val engine = NativePlayerEngine(prepare = { id, _ -> AppResult.Success(preparedPlaybackFor(id.value)) }, scope = scope)
                    engine.load(BookId("a"), start = PlaybackStart.Resume)
                    val letGoThere = mutableListOf<Boolean>()
                    val watching =
                        launch(Dispatchers.Unconfined) {
                            engine.loadedBookId.collect { if (it == null) letGoThere += player.isRunning }
                        }

                    engine.stopAndWait()

                    letGoThere shouldBe [true]
                    watching.cancel()
                } finally {
                    scope.cancel()
                }
            }
        }

        test("switching books pauses the outgoing one inside the gesture") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val engine = NativePlayerEngine(prepare = { id, _ -> AppResult.Success(preparedPlaybackFor(id.value)) }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.beginLoad(BookId("b"))
                        awaitItem() shouldBe EngineCommand.Pause
                        engine.beginLoad(BookId("a")) // the same book: nothing to silence
                        expectNoEvents()
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("Swift's facts become the engine's state") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val engine =
                        NativePlayerEngine(prepare = {
                            _,
                            _,
                            ->
                            AppResult.Success(preparedPlaybackFor("b1", chapters = chapters, durationMs = 200_000))
                        }, scope = scope)
                    engine.load(BookId("b1"), start = PlaybackStart.Resume)
                    engine.onPhase(1, EnginePhase.PLAYING)
                    engine.onPosition(1, 120_000)
                    engine.onRate(1, 1.25f)
                    engine.onBoost(1, 3f)
                    engine.onRoute("Kitchen HomePod")
                    runCurrent()
                    engine.phase.value shouldBe EnginePhase.PLAYING
                    engine.currentChapter.value!!.index shouldBe 1
                    engine.speed.value shouldBe 1.25f
                    engine.boostDb.value shouldBe 3f
                    engine.outputDeviceName.value shouldBe "Kitchen HomePod"
                    engine.reportConnectionLost(1, "NSURLErrorDomain -1005")
                    engine.error.value shouldBe PlaybackError.ConnectionLost(debugInfo = "NSURLErrorDomain -1005")
                    engine.reportUnsupportedFormat(1, null)
                    engine.error.value shouldBe PlaybackError.UnsupportedFormat()
                    engine.reportCouldNotStart(1, "no audio")
                    engine.error.value shouldBe PlaybackError.CouldNotStart(debugInfo = "no audio")
                    engine.onUnloaded(1)
                    engine.loadedBookId.value shouldBe null
                    engine.phase.value shouldBe EnginePhase.IDLE
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a fact from an earlier load never lands on the book loaded after it") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val engine = NativePlayerEngine(prepare = { id, _ -> AppResult.Success(preparedPlaybackFor(id.value)) }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.Resume)
                        val first = (awaitItem() as EngineCommand.Load).generation
                        engine.onPosition(first, 42_000)
                        engine.positionMs.value shouldBe 42_000
                        engine.load(BookId("b"), start = PlaybackStart.Resume)
                        val second = (awaitItem() as EngineCommand.Load).generation
                        (second == first) shouldBe false
                        // Book a's engine is still winding down while Swift has not yet run b's Load.
                        engine.reportCouldNotStart(first, "the old file is gone")
                        engine.onPhase(first, EnginePhase.PAUSED)
                        engine.onPosition(first, 43_000)
                        engine.onRate(first, 2f)
                        engine.onBoost(first, 6f)
                        engine.onUnloaded(first)
                        engine.error.value shouldBe null
                        engine.phase.value shouldBe EnginePhase.BUFFERING
                        engine.positionMs.value shouldBe 0
                        engine.speed.value shouldBe 1f
                        engine.boostDb.value shouldBe 0f
                        engine.loadedBookId.value shouldBe BookId("b")
                        engine.onPhase(second, EnginePhase.PLAYING)
                        engine.phase.value shouldBe EnginePhase.PLAYING
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("after a stop, the stopped load's late facts are dropped") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val engine = NativePlayerEngine(prepare = { id, _ -> AppResult.Success(preparedPlaybackFor(id.value)) }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.Resume)
                        val generation = (awaitItem() as EngineCommand.Load).generation
                        engine.stop()
                        awaitItem() shouldBe EngineCommand.Stop
                        engine.onPhase(generation, EnginePhase.PAUSED)
                        engine.reportConnectionLost(generation, null)
                        engine.phase.value shouldBe EnginePhase.IDLE
                        engine.error.value shouldBe null
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("audio playing again clears the engine's failure") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val engine = NativePlayerEngine(prepare = { id, _ -> AppResult.Success(preparedPlaybackFor(id.value)) }, scope = scope)
                    engine.load(BookId("a"), start = PlaybackStart.Resume)
                    engine.reportConnectionLost(1, "NSURLErrorDomain -1005")
                    engine.onPhase(1, EnginePhase.BUFFERING)
                    engine.error.value shouldBe PlaybackError.ConnectionLost(debugInfo = "NSURLErrorDomain -1005")
                    engine.onPhase(1, EnginePhase.PLAYING)
                    engine.error.value shouldBe null
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a play after Swift dropped a failed book prepares it afresh instead of replaying the old preparation") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val starts = mutableListOf<PlaybackStart>()
                    val engine =
                        NativePlayerEngine(prepare = { id, start ->
                            starts += start
                            AppResult.Success(preparedPlaybackFor(id.value, resumePositionMs = 61_000))
                        }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.Resume)
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        engine.onPosition(1, 64_000)
                        engine.reportConnectionLost(1, "NSURLErrorDomain -1005")
                        // The listener dismisses the error (the session clears it and pauses), then presses Play.
                        engine.clearError()
                        engine.pause()
                        awaitItem() shouldBe EngineCommand.Pause
                        engine.play()
                        engine.phase.value shouldBe EnginePhase.BUFFERING
                        runCurrent()
                        val reload = awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        reload.bookId shouldBe "a"
                        reload.generation shouldBe 2
                        starts shouldBe [PlaybackStart.Resume, PlaybackStart.Resume]
                        engine.loadedBookId.value shouldBe BookId("a")
                        // Held again: a later play is a plain resume.
                        engine.play()
                        awaitItem() shouldBe EngineCommand.Play
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a seek on a dropped book moves where its fresh prepare starts") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val starts = mutableListOf<PlaybackStart>()
                    val engine =
                        NativePlayerEngine(prepare = { id, start ->
                            starts += start
                            AppResult.Success(preparedPlaybackFor(id.value))
                        }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportCouldNotStart(1, null)
                        engine.seekTo(90_000)
                        engine.positionMs.value shouldBe 90_000
                        engine.play()
                        runCurrent()
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        starts.last() shouldBe PlaybackStart.At(90_000)
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("Swift asking to play a book it dropped (a lock-screen play) prepares it afresh") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    var prepares = 0
                    val engine =
                        NativePlayerEngine(prepare = { id, _ ->
                            prepares++
                            AppResult.Success(preparedPlaybackFor(id.value))
                        }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportConnectionLost(1, null)
                        engine.onPlayRequested(0) // about a load long gone
                        runCurrent()
                        prepares shouldBe 1
                        engine.onPlayRequested(1)
                        engine.error.value shouldBe null
                        runCurrent()
                        prepares shouldBe 2
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>().generation shouldBe 2
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("Swift asking to play a book that has ended prepares it from the start, as the app's own Play does") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val starts = mutableListOf<PlaybackStart>()
                    var isOffline = false
                    val engine =
                        NativePlayerEngine(prepare = { id, start ->
                            starts += start
                            if (isOffline) {
                                AppResult.Failure(PlaybackError.ConnectionLost())
                            } else {
                                AppResult.Success(preparedPlaybackFor(id.value))
                            }
                        }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.GoOn)
                        awaitItem()
                        engine.onPhase(1, EnginePhase.ENDED)

                        isOffline = true
                        engine.onPlayRequested(1)
                        runCurrent()
                        expectNoEvents()
                        engine.error.value.shouldBeInstanceOf<PlaybackError.ConnectionLost>()

                        isOffline = false
                        engine.onPlayRequested(1)
                        runCurrent()
                        val load = awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        load.generation shouldBe 2
                        load.isPlayPressed shouldBe true
                        starts shouldBe [PlaybackStart.GoOn, PlaybackStart.Resume, PlaybackStart.Resume]
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("Swift asking to play a book that has ended does nothing while another is being loaded") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val held = CompletableDeferred<Unit>()
                    val prepares = mutableListOf<String>()
                    var isOffline = true
                    val engine =
                        NativePlayerEngine(prepare = { id, _ ->
                            prepares += id.value
                            if (id.value == "b") held.await()
                            if (id.value == "b" && isOffline) {
                                AppResult.Failure(PlaybackError.ServerUnreachable())
                            } else {
                                AppResult.Success(preparedPlaybackFor(id.value))
                            }
                        }, scope = scope)
                    engine.load(BookId("a"), start = PlaybackStart.Resume)
                    engine.onPhase(1, EnginePhase.ENDED)

                    val loads = List(2) { scope.launch { val _ = engine.load(BookId("b"), start = PlaybackStart.Resume) } }
                    runCurrent()
                    // One that is called off leaves the other in flight.
                    loads.first().cancel()
                    runCurrent()
                    engine.onPlayRequested(1)
                    runCurrent()
                    prepares shouldBe ["a", "b", "b"]

                    // The load came to nothing, so the book that has ended is the one to play again.
                    held.complete(Unit)
                    runCurrent()
                    engine.onPlayRequested(1)
                    runCurrent()
                    prepares shouldBe ["a", "b", "b", "a"]

                    isOffline = false
                    engine.load(BookId("b"), start = PlaybackStart.Resume).shouldBeInstanceOf<AppResult.Success<EngineLoad>>()
                    engine.loadedBookId.value shouldBe BookId("b")
                } finally {
                    scope.cancel()
                }
            }
        }

        test("another book's load supersedes a fresh prepare still in flight") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val held = CompletableDeferred<Unit>()
                    var prepares = 0
                    val engine =
                        NativePlayerEngine(prepare = { id, _ ->
                            prepares++
                            if (id.value == "a" && prepares > 1) held.await()
                            AppResult.Success(preparedPlaybackFor(id.value))
                        }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportConnectionLost(1, null)
                        engine.play()
                        runCurrent()
                        engine.beginLoad(BookId("b"))
                        engine.load(BookId("b"), start = PlaybackStart.Resume)
                        awaitItem() shouldBe EngineCommand.Pause
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>().bookId shouldBe "b"
                        held.complete(Unit)
                        runCurrent()
                        expectNoEvents()
                        engine.loadedBookId.value shouldBe BookId("b")
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a fresh prepare that fails says why and can be tried again") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    var prepares = 0
                    val engine =
                        NativePlayerEngine(prepare = { id, _ ->
                            prepares++
                            if (prepares == 2) {
                                AppResult.Failure(PlaybackError.ServerUnreachable())
                            } else {
                                AppResult.Success(preparedPlaybackFor(id.value))
                            }
                        }, scope = scope)
                    engine.commands.test {
                        engine.load(BookId("a"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportConnectionLost(1, null)
                        engine.play()
                        runCurrent()
                        engine.error.value shouldBe PlaybackError.ServerUnreachable()
                        engine.phase.value shouldBe EnginePhase.PAUSED
                        expectNoEvents()
                        engine.play()
                        runCurrent()
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        prepares shouldBe 3
                    }
                } finally {
                    scope.cancel()
                }
            }
        }
    })

/** Runs like [inner], and says whether what asks is running on it. */
private class PlayersThread(
    private val inner: CoroutineDispatcher,
) : CoroutineDispatcher() {
    var isRunning = false
        private set

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) = inner.dispatch(
        context,
        Runnable {
            isRunning = true
            try {
                block.run()
            } finally {
                isRunning = false
            }
        },
    )
}
