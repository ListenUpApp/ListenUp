package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Book Detail's Retry ([PlayerSession.retryServerFor]). It always asks the server again. It also plays the page's book
 * when that is the loaded book and a Play the listener asked for is what stopped it: refused because the server could
 * not be reached, or failed. Anything else that merely reads "Can't reach your server" (a restore nobody played, an
 * error the listener dismissed, a pause) stays silent: Retry on a page never starts audio nobody asked for.
 */
class PlayerSessionRetryLoadedBookTest :
    FunSpec({
        val serverAvailable = AppResult.Success(EngineLoad(ServerConversion.COVERED))

        fun PlayerSessionRig.serverOutOfReach() {
            availability.stateFlow.value = availability.stateFlow.value.copy(canPlay = false)
        }

        /** [bookId] loaded, and a Play of it from [startAtMs] refused while the server could not be reached. */
        fun TestScope.rigWithRefusedPlay(
            bookId: String,
            startAtMs: Long? = null,
        ): PlayerSessionRig {
            val rig = PlayerSessionRig(this)
            rig.withBook(bookId)
            rig.serverOutOfReach()
            rig.engine.loadResult = AppResult.Failure(PlaybackError.CouldNotStart())
            runCurrent()
            rig.session.playBook(BookId(bookId), startAtMs)
            runCurrent()
            rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
            return rig
        }

        context("a Play the listener asked for stopped it: the page's Retry plays it") {
            test("a Play refused for lack of a server plays once it loads") {
                runTest {
                    val rig = rigWithRefusedPlay("b1")
                    try {
                        // The server is back; the app has not heard yet, so it still reads as out of reach.
                        rig.engine.loadResult = serverAvailable

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.reachability.retryCalls shouldBe 1
                        rig.engine.loads.last() shouldBe (BookId("b1") to PlaybackStart.Resume)
                        rig.loaded.phase shouldBe PlayerPhase.Playing
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a refused chapter-tap Play retries from that chapter, not the saved place") {
                runTest {
                    val rig = rigWithRefusedPlay("b1", startAtMs = 150_000)
                    try {
                        rig.engine.loadResult = serverAvailable

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads.last() shouldBe (BookId("b1") to PlaybackStart.At(150_000))
                        rig.loaded.phase shouldBe PlayerPhase.Playing
                    } finally {
                        rig.close()
                    }
                }
            }

            test("an engine-bound book halted by a drop that outlasted its grace plays again") {
                runTest {
                    val rig = PlayerSessionRig(this)
                    try {
                        rig.withBook("b1")
                        runCurrent()
                        rig.session.playBook(BookId("b1"), null)
                        runCurrent()
                        rig.engine.phase.value = EnginePhase.BUFFERING
                        rig.engine.error.value = PlaybackError.ConnectionLost()
                        runCurrent()
                        advanceTimeBy(PLAYBACK_DROP_GRACE)
                        runCurrent()
                        rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.ConnectionLost())
                        val loadsBefore = rig.engine.loads.size

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads.size shouldBe loadsBefore + 1
                        rig.loaded.phase shouldBe PlayerPhase.Playing
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a prepare that failed for a reason of its own still asks the server again, then plays") {
                runTest {
                    val rig = PlayerSessionRig(this)
                    try {
                        rig.withBook("b1")
                        rig.engine.loadResult = AppResult.Failure(PlaybackError.CouldNotStart())
                        runCurrent()
                        rig.session.playBook(BookId("b1"), null)
                        runCurrent()
                        rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.CouldNotStart())
                        // Then the server went out of reach: the page's banner is why the listener taps Retry.
                        rig.serverOutOfReach()
                        rig.engine.loadResult = serverAvailable
                        runCurrent()

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.reachability.retryCalls shouldBe 1
                        rig.loaded.phase shouldBe PlayerPhase.Playing
                    } finally {
                        rig.close()
                    }
                }
            }
        }

        context("nothing the listener asked for is stopped: the page's Retry only asks the server again") {
            test("a cold-start restore nobody played, with the server out of reach") {
                runTest {
                    val rig = PlayerSessionRig(this, storedBookId = "b1")
                    try {
                        rig.withBook("b1")
                        rig.serverOutOfReach()
                        rig.engine.loadResult = serverAvailable
                        runCurrent()
                        rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.reachability.retryCalls shouldBe 1
                        rig.engine.loads shouldBe []
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a failed Play the listener dismissed, with the server then out of reach") {
                runTest {
                    val rig = PlayerSessionRig(this)
                    try {
                        rig.withBook("b1")
                        rig.engine.loadResult = AppResult.Failure(PlaybackError.CouldNotStart())
                        runCurrent()
                        rig.session.playBook(BookId("b1"), null)
                        runCurrent()
                        rig.session.dismissError()
                        runCurrent()
                        rig.serverOutOfReach()
                        rig.engine.loadResult = serverAvailable
                        runCurrent()
                        rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
                        val loadsBefore = rig.engine.loads.size

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads.size shouldBe loadsBefore
                        rig.reachability.retryCalls shouldBe 1
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a restore of a book that isn't downloaded, with the device offline") {
                runTest {
                    val rig = PlayerSessionRig(this, storedBookId = "b1")
                    try {
                        rig.withBook("b1")
                        rig.network.onlineFlow.value = false
                        rig.serverOutOfReach()
                        rig.engine.loadResult = serverAvailable
                        runCurrent()
                        rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.OfflineNotDownloaded())

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads shouldBe []
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a book the listener paused, with the server then out of reach") {
                runTest {
                    val rig = PlayerSessionRig(this)
                    try {
                        rig.withBook("b1")
                        rig.engine.loadResult = serverAvailable
                        runCurrent()
                        rig.session.playBook(BookId("b1"), null)
                        runCurrent()
                        rig.session.playPause()
                        runCurrent()
                        rig.serverOutOfReach()
                        runCurrent()
                        rig.loaded.phase shouldBe PlayerPhase.Paused
                        val loadsBefore = rig.engine.loads.size

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads.size shouldBe loadsBefore
                        rig.loaded.phase shouldBe PlayerPhase.Paused
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a refused Play whose book could be reached again since, when the server drops once more") {
                runTest {
                    val rig = rigWithRefusedPlay("b1")
                    try {
                        rig.availability.stateFlow.value =
                            rig.availability.stateFlow.value
                                .copy(canPlay = true)
                        runCurrent()
                        rig.loaded.phase shouldBe PlayerPhase.Restored
                        rig.serverOutOfReach()
                        rig.engine.loadResult = serverAvailable
                        runCurrent()
                        val loadsBefore = rig.engine.loads.size

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads.size shouldBe loadsBefore
                        rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a refused Play the listener then dismissed") {
                runTest {
                    val rig = rigWithRefusedPlay("b1")
                    try {
                        rig.session.dismissError()
                        rig.engine.loadResult = serverAvailable
                        runCurrent()
                        val loadsBefore = rig.engine.loads.size

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads.size shouldBe loadsBefore
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a refused start its caller called off") {
                runTest {
                    val rig = PlayerSessionRig(this)
                    try {
                        rig.withBook("b1")
                        rig.serverOutOfReach()
                        rig.engine.loadResult = AppResult.Failure(PlaybackError.CouldNotStart())
                        runCurrent()
                        val start = CallerStart(BookId("b1"))
                        rig.session.playBookFor(start)
                        runCurrent()
                        rig.session.abandonStart(start)
                        rig.engine.loadResult = serverAvailable
                        runCurrent()
                        val loadsBefore = rig.engine.loads.size

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads.size shouldBe loadsBefore
                    } finally {
                        rig.close()
                    }
                }
            }

            test("another book's page leaves the player's refused book alone") {
                runTest {
                    val rig = rigWithRefusedPlay("b1")
                    try {
                        val loadsBefore = rig.engine.loads.size

                        rig.session.retryServerFor(BookId("b2"))
                        runCurrent()

                        rig.engine.loads.size shouldBe loadsBefore
                        rig.reachability.retryCalls shouldBe 1
                    } finally {
                        rig.close()
                    }
                }
            }

            test("a held book: its way out is the inbox") {
                runTest {
                    val rig = PlayerSessionRig(this, storedBookId = "b1")
                    try {
                        rig.withBook("b1")
                        rig.inbox.hold("b1")
                        runCurrent()
                        rig.loaded.phase shouldBe PlayerPhase.Unavailable(BookError.HeldForReview())

                        rig.session.retryServerFor(BookId("b1"))
                        runCurrent()

                        rig.engine.loads shouldBe []
                    } finally {
                        rig.close()
                    }
                }
            }
        }
    })
