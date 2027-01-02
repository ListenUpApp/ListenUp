package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.test.fake.preparedPlaybackFor
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.milliseconds

/** The session over the iOS engine: Kotlin prepares, Swift's facts come back tagged with the load they belong to. */
class PlayerSessionNativeEngineTest :
    FunSpec({
        /** A rig whose engine is a real [NativePlayerEngine] that prepares every book successfully, into [prepared]. */
        fun TestScope.nativeRig(
            prepared: MutableList<Pair<BookId, PlaybackStart>> = [],
        ): Pair<PlayerSessionRig, () -> NativePlayerEngine> {
            var engine: NativePlayerEngine? = null
            val rig =
                PlayerSessionRig(this, playerEngine = { scope ->
                    NativePlayerEngine(
                        prepare = { id, start ->
                            prepared += id to start
                            AppResult.Success(preparedPlaybackFor(id.value, durationMs = 300_000))
                        },
                        scope = scope,
                    ).also { engine = it }
                })
            return rig to { engine!! }
        }

        test("a late failure from the book being left does not fail the book being opened") {
            runTest {
                val [rig, engine] = nativeRig()
                try {
                    rig.withBook("a")
                    rig.withBook("b")
                    runCurrent()
                    rig.session.playBook(BookId("a"), null)
                    runCurrent()
                    engine().onPhase(1, EnginePhase.PLAYING)
                    rig.session.playBook(BookId("b"), null)
                    runCurrent()
                    // Swift is still on a's load (generation 1) when a's deleted file fails under it.
                    engine().reportCouldNotStart(1, "a's file is gone")
                    runCurrent()
                    rig.loaded.bookId shouldBe BookId("b")
                    rig.loaded.phase shouldBe PlayerPhase.Buffering
                } finally {
                    rig.close()
                }
            }
        }

        test("a mid-play failure dismissed to Paused plays again through a fresh prepare") {
            runTest {
                val prepared = mutableListOf<Pair<BookId, PlaybackStart>>()
                val [rig, engine] = nativeRig(prepared)
                try {
                    rig.withBook("a")
                    runCurrent()
                    rig.session.playBook(BookId("a"), null)
                    runCurrent()
                    engine().onPhase(1, EnginePhase.PLAYING)
                    engine().reportConnectionLost(1, "NSURLErrorDomain -1005")
                    engine().onPhase(1, EnginePhase.PAUSED)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.ConnectionLost(debugInfo = "NSURLErrorDomain -1005"))
                    rig.session.dismissError()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Paused
                    rig.session.playPause()
                    runCurrent()
                    prepared shouldBe [BookId("a") to PlaybackStart.Resume, BookId("a") to PlaybackStart.Resume]
                    rig.loaded.phase shouldBe PlayerPhase.Buffering
                    engine().onPhase(2, EnginePhase.PLAYING)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                } finally {
                    rig.close()
                }
            }
        }

        test("a failed switch to a never-played book shows and retries from that book's place, never the last book's") {
            runTest {
                val prepared = mutableListOf<Pair<BookId, PlaybackStart>>()
                val [rig, engine] = nativeRig(prepared)
                try {
                    rig.withBook("a")
                    rig.withBook("b")
                    runCurrent()
                    rig.session.playBook(BookId("a"), null)
                    runCurrent()
                    engine().onPhase(1, EnginePhase.PLAYING)
                    engine().onPosition(1, 250_000)
                    rig.session.playBook(BookId("b"), null)
                    runCurrent()
                    // b's stream dies before its first byte; a late tick from a's load is about a book no longer held.
                    engine().onPosition(1, 250_400)
                    engine().reportConnectionLost(2, "NSURLErrorDomain -1004")
                    runCurrent()
                    rig.loaded.bookId shouldBe BookId("b")
                    rig.session.positionMs.value shouldBe 0L
                    rig.session.retry()
                    runCurrent()
                    prepared.last() shouldBe (BookId("b") to PlaybackStart.Resume)
                } finally {
                    rig.close()
                }
            }
        }

        test("an offline drop shows Reconnecting through its grace and then the offline reason, never Couldn't play") {
            runTest {
                var isOffline = false
                val engines = mutableListOf<NativePlayerEngine>()
                val rig =
                    PlayerSessionRig(this, playerEngine = { scope ->
                        NativePlayerEngine(
                            prepare = { id, _ ->
                                if (isOffline) {
                                    AppResult.Failure(PlaybackError.ServerUnreachable())
                                } else {
                                    AppResult.Success(preparedPlaybackFor(id.value, durationMs = 300_000))
                                }
                            },
                            scope = scope,
                        ).also(engines::add)
                    })
                try {
                    rig.withBook("a")
                    runCurrent()
                    rig.session.playBook(BookId("a"), null)
                    runCurrent()
                    engines.single().onPhase(1, EnginePhase.PLAYING)
                    runCurrent()
                    // The device goes fully offline: the stream dies, and every fresh prepare after it fails.
                    isOffline = true
                    rig.network.onlineFlow.value = false
                    rig.availability.stateFlow.value =
                        rig.availability.stateFlow.value
                            .copy(canPlay = false)
                    engines.single().reportConnectionLost(1, "NSURLErrorDomain -1009")
                    engines.single().onPhase(1, EnginePhase.PAUSED)
                    runCurrent()
                    advanceTimeBy(PLAYBACK_DROP_GRACE - 1.milliseconds)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Reconnecting
                    advanceTimeBy(1.milliseconds)
                    runCurrent()
                    val failed = rig.loaded.phase.shouldBeInstanceOf<PlayerPhase.Failed>()
                    failed.error shouldBe PlaybackError.OfflineNotDownloaded()
                } finally {
                    rig.close()
                }
            }
        }

        test("a prepare that throws on iOS stays Failed: the engine never adopted the book") {
            runTest {
                var engine: NativePlayerEngine? = null
                val rig =
                    PlayerSessionRig(this, playerEngine = { scope ->
                        NativePlayerEngine(
                            prepare = { id, _ ->
                                if (id == BookId("b")) error("the stream could not be prepared")
                                AppResult.Success(preparedPlaybackFor(id.value, durationMs = 300_000))
                            },
                            scope = scope,
                        ).also { engine = it }
                    })
                try {
                    rig.withBook("a")
                    rig.withBook("b")
                    runCurrent()
                    rig.session.playBook(BookId("a"), null)
                    runCurrent()
                    engine!!.onPhase(1, EnginePhase.PLAYING)
                    rig.session.playBook(BookId("b"), null)
                    runCurrent()
                    rig.loaded.bookId shouldBe BookId("b")
                    rig.loaded.phase.shouldBeInstanceOf<PlayerPhase.Failed>()
                } finally {
                    rig.close()
                }
            }
        }

        test("Retry after a remote Play could not start a book that has ended starts it over, and not at its end") {
            runTest {
                val starts = mutableListOf<PlaybackStart>()
                val engines = mutableListOf<NativePlayerEngine>()
                val rig =
                    PlayerSessionRig(this, playerEngine = { scope ->
                        NativePlayerEngine(
                            prepare = { id, start ->
                                starts += start
                                if (starts.size == 2) {
                                    AppResult.Failure(PlaybackError.ServerUnreachable())
                                } else {
                                    AppResult.Success(preparedPlaybackFor(id.value, durationMs = 300_000))
                                }
                            },
                            scope = scope,
                        ).also(engines::add)
                    })
                try {
                    rig.withBook("a")
                    runCurrent()
                    rig.session.playBook(BookId("a"), null)
                    runCurrent()
                    engines.single().onPhase(1, EnginePhase.PLAYING)
                    engines.single().onPosition(1, 299_900)
                    engines.single().onPhase(1, EnginePhase.ENDED)
                    runCurrent()
                    engines.single().onPlayRequested(1)
                    runCurrent()
                    rig.loaded.phase.shouldBeInstanceOf<PlayerPhase.Failed>()

                    rig.session.retry()
                    runCurrent()
                    starts shouldBe [PlaybackStart.Resume, PlaybackStart.Resume, PlaybackStart.Resume]
                } finally {
                    rig.close()
                }
            }
        }

        test("Retry on a mid-play failure re-prepares through the session") {
            runTest {
                val prepared = mutableListOf<Pair<BookId, PlaybackStart>>()
                val [rig, engine] = nativeRig(prepared)
                try {
                    rig.withBook("a")
                    runCurrent()
                    rig.session.playBook(BookId("a"), null)
                    runCurrent()
                    engine().reportCouldNotStart(1, null)
                    runCurrent()
                    rig.session.playPause()
                    runCurrent()
                    prepared.size shouldBe 2
                    rig.loaded.phase shouldBe PlayerPhase.Buffering
                } finally {
                    rig.close()
                }
            }
        }
    })
