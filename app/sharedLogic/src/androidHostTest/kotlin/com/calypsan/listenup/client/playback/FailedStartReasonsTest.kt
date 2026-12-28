package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.test.fake.BusyDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeBookAvailability
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.client.test.fake.FakeNetworkMonitor
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

/** Why a start with no screen failed, in the words of what stands in the book's way, and never late. */
@OptIn(ExperimentalCoroutinesApi::class)
class FailedStartReasonsTest :
    FunSpec({
        val book = BookId("b1")
        val ownError = PlaybackError.CouldNotStart(debugInfo = "the prepare's own")

        class Rig {
            val availability = FakeBookAvailability()
            val inbox = FakeInboxRepository()
            val network = FakeNetworkMonitor()
            val auth = FakeAuthSession()
            val reasons = FailedStartReasons(availability, inbox, network, auth, offlineCopiesSupported = true)

            fun loseServer() = availability.stateFlow.update { it.copy(canPlay = false) }
        }

        test("offline without the book is that, not a book that couldn't be started") {
            runTest {
                val rig = Rig().apply { loseServer() }
                rig.network.onlineFlow.value = false

                rig.reasons.reasonFor(book, ownError) shouldBe PlaybackError.OfflineNotDownloaded()
            }
        }

        test("a server that can't be reached is that") {
            runTest {
                val rig = Rig().apply { loseServer() }

                rig.reasons.reasonFor(book, ownError) shouldBe PlaybackError.ServerUnreachable()
            }
        }

        test("a lapsed session is that") {
            runTest {
                val rig = Rig()
                rig.auth.authState.value = AuthState.SessionLapsed(UserId("u1"))

                rig.reasons.reasonFor(book, ownError) shouldBe AuthError.SessionExpired()
            }
        }

        test("a book held for review is that") {
            runTest {
                val rig = Rig().apply { inbox.hold(book.value) }

                rig.reasons.reasonFor(book, ownError) shouldBe BookError.HeldForReview()
            }
        }

        test("with nothing in the book's way, the failure keeps its own error") {
            runTest { Rig().reasons.reasonFor(book, ownError) shouldBe ownError }
        }

        test("a reason that never comes leaves the failure its own error, within the second") {
            runTest {
                val rig = Rig().apply { inbox.heldSource = flow { awaitCancellation() } }

                rig.reasons.reasonFor(book, ownError) shouldBe ownError
                currentTime shouldBeInRange 0L..1_000L
            }
        }

        test("a reason that waits for a busy database leaves the failure its own error, within the second") {
            runTest {
                val database = BusyDatabase()
                val rig = Rig().apply { inbox.heldSource = database.observe() }

                rig.reasons.reasonFor(book, ownError) shouldBe ownError

                database.heardTimeout shouldBe false
                currentTime shouldBeInRange 0L..1_000L
            }
        }

        test("a reason that can't be read leaves the failure its own error") {
            runTest {
                val rig = Rig().apply { inbox.heldSource = flow { error("no database") } }

                rig.reasons.reasonFor(book, ownError) shouldBe ownError
            }
        }
    })
