package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionRig
import com.calypsan.listenup.client.playback.threeChapters
import com.calypsan.listenup.client.test.fake.FakePlaybackController
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class AssistantReadinessTest :
    FunSpec({
        val listener = AuthState.Authenticated(UserId("u1"), SessionId("s1"))

        // ── signedIn ──────────────────────────────────────────────────────────────────────────────────────

        test("in a process just started, the sign-in is decided before the assistant is answered") {
            runTest {
                withReadiness { rig, _, readiness ->
                    rig.auth.authState.value = AuthState.Initializing
                    rig.auth.onInitializeAuthState = { rig.auth.authState.value = listener }

                    readiness.signedIn() shouldBe AppResult.Success(UserId("u1"))
                    rig.auth.initializeCalls shouldBe 1
                }
            }
        }

        test("a sign-in already decided is not decided again") {
            runTest {
                withReadiness { rig, _, readiness ->
                    readiness.signedIn().shouldBeInstanceOf<AppResult.Success<UserId>>()
                    rig.auth.initializeCalls shouldBe 0
                }
            }
        }

        test("a lapsed session is still the listener's, whose library is on this device") {
            runTest {
                withReadiness { rig, _, readiness ->
                    rig.auth.authState.value = AuthState.SessionLapsed(UserId("u1"))

                    readiness.signedIn() shouldBe AppResult.Success(UserId("u1"))
                }
            }
        }

        test("with no one signed in, the assistant is told to sign in") {
            runTest {
                withReadiness { rig, _, readiness ->
                    rig.auth.authState.value = AuthState.Initializing
                    rig.auth.onInitializeAuthState = { rig.auth.authState.value = AuthState.NeedsLogin() }

                    readiness.signedIn().failure().shouldBeInstanceOf<AuthError.SessionNotFound>()
                }
            }
        }

        test("a sign-in still undecided after the bound is a failure worth retrying, never a signed-out listener") {
            runTest {
                withReadiness { rig, _, readiness ->
                    rig.auth.authState.value = AuthState.Initializing
                    rig.auth.onInitializeAuthState = { delay(60.seconds) }

                    val answer = readiness.signedIn().failure()
                    answer.shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
                    answer.isRetryable shouldBe true
                }
            }
        }

        test("two calls at once decide the sign-in once") {
            runTest {
                withReadiness { rig, _, readiness ->
                    rig.auth.authState.value = AuthState.Initializing
                    val decided = CompletableDeferred<Unit>()
                    rig.auth.onInitializeAuthState = {
                        decided.await()
                        rig.auth.authState.value = listener
                    }

                    val first = async(start = CoroutineStart.UNDISPATCHED) { readiness.signedIn() }
                    val second = async(start = CoroutineStart.UNDISPATCHED) { readiness.signedIn() }
                    runCurrent()
                    decided.complete(Unit)

                    first.await() shouldBe AppResult.Success(UserId("u1"))
                    second.await() shouldBe AppResult.Success(UserId("u1"))
                    rig.auth.initializeCalls shouldBe 1
                }
            }
        }

        // ── restoredPlayer ────────────────────────────────────────────────────────────────────────────────

        test("the player is read once the book this device had loaded is restored, not before") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, _, readiness ->
                    rig.withBook("b1")
                    val restored = CompletableDeferred<Unit>()
                    rig.store.readSuspension = { restored.await() }

                    val answer = async(start = CoroutineStart.UNDISPATCHED) { readiness.restoredPlayer() }
                    runCurrent()
                    answer.isCompleted shouldBe false

                    restored.complete(Unit)
                    val player = answer.await()
                    player.loadedBook?.bookId shouldBe BookId("b1")
                    player.loadedBook?.phase shouldBe PlayerPhase.Restored
                }
            }
        }

        test("a restored book not yet prepared answers its chapters from the library") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, _, readiness ->
                    rig.withBook("b1")

                    readiness.restoredPlayer().chapters shouldBe threeChapters
                }
            }
        }

        test("a book the player has just taken up, before its prepared chapters arrive, answers the library's") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, _, readiness ->
                    rig.withBook("b1")
                    runCurrent()
                    // The engine holds the book a tick before it publishes the chapters it prepared.
                    rig.engine.loadedBookId.value = BookId("b1")
                    runCurrent()

                    val player = readiness.restoredPlayer()
                    player.loadedBook?.isEngineBound shouldBe true
                    player.chapters shouldBe threeChapters
                }
            }
        }

        test("with nothing loaded the player answers no book and no chapters") {
            runTest {
                withReadiness { _, _, readiness ->
                    val player = readiness.restoredPlayer()
                    player.loadedBook shouldBe null
                    player.chapters.shouldBeEmpty()
                }
            }
        }

        // ── holdPlayer ────────────────────────────────────────────────────────────────────────────────────

        test("holding the player connects it, and letting go releases exactly that hold") {
            runTest {
                withReadiness { _, controller, readiness ->
                    val hold = readiness.holdPlayer()
                    controller.acquireCount shouldBe 1
                    controller.releaseCount shouldBe 0

                    hold.release()
                    hold.release()
                    controller.releaseCount shouldBe 1
                }
            }
        }

        test("a call cancelled while the player restores lets go of its hold") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, controller, readiness ->
                    rig.withBook("b1")
                    rig.store.readSuspension = { CompletableDeferred<Unit>().await() }

                    val holding = async(start = CoroutineStart.UNDISPATCHED) { readiness.holdPlayer() }
                    runCurrent()
                    controller.acquireCount shouldBe 1
                    holding.cancel()
                    runCurrent()

                    controller.releaseCount shouldBe 1
                }
            }
        }

        test("a restore that never ends still answers once the bound passes, with the hold kept for the caller") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, controller, readiness ->
                    rig.store.readSuspension = { CompletableDeferred<Unit>().await() }

                    val holding = async(start = CoroutineStart.UNDISPATCHED) { readiness.holdPlayer() }
                    advanceTimeBy(BOUND + 1.seconds)
                    holding.isCompleted shouldBe true
                    controller.releaseCount shouldBe 0
                    holding.await().release()
                }
            }
        }
    })

private val BOUND = 10.seconds

private fun <T> AppResult<T>.failure() = (this as AppResult.Failure).error

private suspend fun TestScope.withReadiness(
    storedBookId: String? = null,
    body: suspend TestScope.(PlayerSessionRig, FakePlaybackController, AssistantReadiness) -> Unit,
) {
    val rig = PlayerSessionRig(this, storedBookId = storedBookId)
    try {
        val controller = FakePlaybackController()
        val readiness =
            AssistantReadiness(
                auth = rig.auth,
                session = rig.session,
                controller = controller,
                books = rig.books,
                within = BOUND,
            )
        body(rig, controller, readiness)
    } finally {
        rig.close()
    }
}
