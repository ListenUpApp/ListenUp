package com.calypsan.listenup.client.playback

import app.cash.turbine.test
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.test.fake.preparedPlaybackFor
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * A device can declare a codec it then fails to decode: iOS 27 betas refuse xHE-AAC outright. When Swift cannot start
 * a book it was streaming as the original file, the engine prepares it once more asking the server to transcode, and
 * plays the converted stream; the listener hears the book rather than an error.
 */
class NativePlayerEngineTranscodeFallbackTest :
    FunSpec({
        /** [bookId] prepared as the server's converted stream: the same file, now carrying an HLS playlist. */
        fun converted(bookId: String) =
            preparedPlaybackFor(bookId).let { prepared ->
                prepared.copy(
                    timeline =
                        prepared.timeline.copy(
                            files = prepared.timeline.files.map { it.copy(hlsUrl = "https://example.test/master.m3u8") },
                        ),
                )
            }

        /** [bookId] with every file on the device. */
        fun downloaded(bookId: String) =
            preparedPlaybackFor(bookId).let { prepared ->
                prepared.copy(
                    timeline = prepared.timeline.copy(files = prepared.timeline.files.map { it.copy(localPath = "/a.m4b") }),
                )
            }

        class Prepares {
            val direct = mutableListOf<PlaybackStart>()
            val transcoded = mutableListOf<PlaybackStart>()
        }

        fun engine(
            scope: CoroutineScope,
            prepares: Prepares,
            directPlayback: (String) -> AppResult<PreparedPlayback> = { AppResult.Success(preparedPlaybackFor(it)) },
            transcodedPlayback: (String) -> AppResult<PreparedPlayback> = { AppResult.Success(converted(it)) },
        ) = NativePlayerEngine(
            prepare = { id, start ->
                prepares.direct += start
                directPlayback(id.value)
            },
            scope = scope,
            prepareTranscoded = { id, start ->
                prepares.transcoded += start
                transcodedPlayback(id.value)
            },
        )

        test("a streamed original Swift could not start is prepared again as a transcode, and plays without an error") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepares = Prepares()
                    val engine = engine(scope, prepares)
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume)
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        engine.reportCouldNotStart(1, "AVFoundationErrorDomain -11800")
                        engine.error.value shouldBe null
                        engine.phase.value shouldBe EnginePhase.BUFFERING
                        runCurrent()
                        val reload = awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        reload.generation shouldBe 2
                        reload.isPlayPressed shouldBe false
                        reload.prepared.timeline.files
                            .single()
                            .hlsUrl shouldBe "https://example.test/master.m3u8"
                        prepares.transcoded shouldBe [PlaybackStart.Resume]
                        engine.error.value shouldBe null
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("an unsupported format falls back the same way") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepares = Prepares()
                    val engine = engine(scope, prepares)
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportUnsupportedFormat(1, "AVFoundationErrorDomain -11821")
                        runCurrent()
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>().generation shouldBe 2
                        prepares.transcoded.size shouldBe 1
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("the converted stream failing too is shown, not tried a third time") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepares = Prepares()
                    val engine = engine(scope, prepares)
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportCouldNotStart(1, "AVFoundationErrorDomain -11800")
                        runCurrent()
                        awaitItem()
                        engine.reportCouldNotStart(2, "AVFoundationErrorDomain -11800")
                        runCurrent()
                        engine.error.value.shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                        prepares.transcoded.size shouldBe 1
                        expectNoEvents()
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("once converted, a Retry prepares the book as a transcode again") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepares = Prepares()
                    val engine = engine(scope, prepares)
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportCouldNotStart(1, null)
                        runCurrent()
                        awaitItem()
                        engine.reportConnectionLost(2, "NSURLErrorDomain -1005")
                        engine.clearError()
                        engine.play()
                        runCurrent()
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>().generation shouldBe 3
                        prepares.direct shouldBe [PlaybackStart.Resume]
                        prepares.transcoded.size shouldBe 2
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a server that cannot convert leaves the original failure showing") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepares = Prepares()
                    val engine =
                        engine(scope, prepares, transcodedPlayback = { AppResult.Success(preparedPlaybackFor(it)) })
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportCouldNotStart(1, "AVFoundationErrorDomain -11800")
                        runCurrent()
                        engine.error.value shouldBe PlaybackError.CouldNotStart(debugInfo = "AVFoundationErrorDomain -11800")
                        engine.phase.value shouldBe EnginePhase.PAUSED
                        expectNoEvents()
                        // Still dropped: Play prepares it afresh.
                        engine.clearError()
                        engine.play()
                        runCurrent()
                        awaitItem().shouldBeInstanceOf<EngineCommand.Load>()
                        prepares.direct.size shouldBe 2
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a downloaded book is not streamed, so its failure is shown as it is") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepares = Prepares()
                    val engine = engine(scope, prepares, directPlayback = { AppResult.Success(downloaded(it)) })
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportUnsupportedFormat(1, "AVFoundationErrorDomain -11800")
                        runCurrent()
                        engine.error.value.shouldBeInstanceOf<PlaybackError.UnsupportedFormat>()
                        prepares.transcoded shouldBe []
                        expectNoEvents()
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a lost connection is the network, not the codec, and never asks for a transcode") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepares = Prepares()
                    val engine = engine(scope, prepares)
                    engine.load(BookId("b1"), start = PlaybackStart.Resume)
                    engine.reportConnectionLost(1, "NSURLErrorDomain -1005")
                    runCurrent()
                    prepares.transcoded shouldBe []
                } finally {
                    scope.cancel()
                }
            }
        }

        test("the next book plays its original again") {
            runTest {
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                try {
                    val prepares = Prepares()
                    val engine = engine(scope, prepares)
                    engine.commands.test {
                        engine.load(BookId("b1"), start = PlaybackStart.Resume)
                        awaitItem()
                        engine.reportCouldNotStart(1, null)
                        runCurrent()
                        awaitItem()
                        engine.load(BookId("b2"), start = PlaybackStart.Resume)
                        awaitItem()
                            .shouldBeInstanceOf<EngineCommand.Load>()
                            .prepared.timeline.files
                            .single()
                            .hlsUrl shouldBe
                            null
                        prepares.direct.size shouldBe 2
                    }
                } finally {
                    scope.cancel()
                }
            }
        }
    })
