package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Book Detail's Retry for the book the player holds ([PlayerSession.retryLoadedBook]). The listener pressed Play, the
 * server could not be reached, and they tap Retry on the book's page once it is back: that Retry is the player's own,
 * so the book plays rather than settling into a silent Paused when the reconnect clears the error.
 */
class PlayerSessionRetryLoadedBookTest :
    FunSpec({
        /** [bookId] loaded and stopped by a Play that failed while the server could not be reached. */
        fun TestScope.rigStoppedForLackOfAServer(bookId: String): PlayerSessionRig {
            val rig = PlayerSessionRig(this)
            rig.withBook(bookId)
            rig.availability.stateFlow.value =
                rig.availability.stateFlow.value
                    .copy(canPlay = false)
            rig.engine.loadResult = AppResult.Failure(PlaybackError.CouldNotStart())
            runCurrent()
            rig.session.playBook(BookId(bookId), null)
            runCurrent()
            rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
            return rig
        }

        test("Retry from the book's page after a Play that failed for lack of a server plays once it loads") {
            runTest {
                val rig = rigStoppedForLackOfAServer("b1")
                try {
                    // The server is back; the app has not heard yet, so it still reads as out of reach.
                    rig.engine.loadResult = AppResult.Success(EngineLoad(ServerConversion.COVERED))

                    rig.session.retryLoadedBook(BookId("b1")) shouldBe true
                    runCurrent()

                    rig.reachability.retryCalls shouldBe 1
                    rig.engine.loads.last() shouldBe (BookId("b1") to PlaybackStart.Resume)
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                    // The reconnect lands: the book goes on playing.
                    rig.availability.stateFlow.value =
                        rig.availability.stateFlow.value
                            .copy(canPlay = true)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                } finally {
                    rig.close()
                }
            }
        }

        test("Retry from another book's page leaves the player's book alone") {
            runTest {
                val rig = rigStoppedForLackOfAServer("b1")
                try {
                    val loadsBefore = rig.engine.loads.size

                    rig.session.retryLoadedBook(BookId("b2")) shouldBe false
                    runCurrent()

                    rig.engine.loads.size shouldBe loadsBefore
                    rig.reachability.retryCalls shouldBe 0
                } finally {
                    rig.close()
                }
            }
        }

        test("Retry from the page of a loaded book nothing has stopped does not start it") {
            runTest {
                val rig = PlayerSessionRig(this, storedBookId = "b1")
                try {
                    rig.withBook("b1")
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Restored

                    rig.session.retryLoadedBook(BookId("b1")) shouldBe false
                    runCurrent()

                    rig.engine.loads shouldBe []
                } finally {
                    rig.close()
                }
            }
        }

        test("Retry from the page of a held book does not start it: its way out is the inbox") {
            runTest {
                val rig = PlayerSessionRig(this, storedBookId = "b1")
                try {
                    rig.withBook("b1")
                    rig.inbox.hold("b1")
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Unavailable(BookError.HeldForReview())

                    rig.session.retryLoadedBook(BookId("b1")) shouldBe false
                    runCurrent()

                    rig.engine.loads shouldBe []
                } finally {
                    rig.close()
                }
            }
        }
    })
