package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.isInShell
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionRig
import com.calypsan.listenup.client.playback.playingPart
import com.calypsan.listenup.client.playback.threeChapters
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class AssistantReadinessTest :
    FunSpec({
        val listener = AuthState.Authenticated(UserId("u1"), SessionId("s1"))

        // ── signedIn ──────────────────────────────────────────────────────────────────────────────────────

        test("in a process just started, the sign-in is decided before the assistant is answered") {
            runTest {
                withReadiness { rig, readiness ->
                    rig.auth.authState.value = AuthState.Initializing
                    rig.auth.onInitializeAuthState = { rig.auth.authState.value = listener }

                    readiness.signedIn() shouldBe AppResult.Success(UserId("u1"))
                    rig.auth.initializeCalls shouldBe 1
                }
            }
        }

        test("a sign-in already decided is not decided again") {
            runTest {
                withReadiness { rig, readiness ->
                    readiness.signedIn().shouldBeInstanceOf<AppResult.Success<UserId>>()
                    rig.auth.initializeCalls shouldBe 0
                }
            }
        }

        test("a lapsed session is still the listener's, whose library is on this device") {
            runTest {
                withReadiness { rig, readiness ->
                    rig.auth.authState.value = AuthState.SessionLapsed(UserId("u1"))

                    readiness.signedIn() shouldBe AppResult.Success(UserId("u1"))
                }
            }
        }

        test("with no one signed in, the assistant is told to sign in") {
            runTest {
                withReadiness { rig, readiness ->
                    rig.auth.authState.value = AuthState.Initializing
                    rig.auth.onInitializeAuthState = { rig.auth.authState.value = AuthState.NeedsLogin() }

                    readiness.signedIn().failure().shouldBeInstanceOf<AuthError.SessionNotFound>()
                }
            }
        }

        test("a sign-in still undecided after the bound is a failure worth retrying, never a signed-out listener") {
            runTest {
                withReadiness { rig, readiness ->
                    rig.auth.authState.value = AuthState.Initializing
                    rig.auth.onInitializeAuthState = { delay(60.seconds) }

                    val answer = readiness.signedIn().failure()
                    answer.shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
                    answer.isRetryable shouldBe true
                }
            }
        }

        test("a sign-in screen shown only because storage can't be read is not a signed-out listener") {
            runTest {
                withReadiness { rig, readiness ->
                    rig.auth.authState.value = AuthState.NeedsLogin(storedSignInUnreadable = true)

                    readiness.signedIn().failure().shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
                }
            }
        }

        test("two calls at once decide the sign-in once") {
            runTest {
                withReadiness { rig, readiness ->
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

        // The car's sign-in wall (`browseNeedsSignIn`) and this answer both read `isInShell`: a decided sign-in outside
        // the shell is the one a car walls and an assistant is told to sign in to, so the two can never disagree.
        test("every decided sign-in outside the shell, and only those, is answered as no one signed in") {
            val decided =
                listOf(
                    AuthState.NeedsServerUrl,
                    AuthState.NeedsSetup,
                    AuthState.NeedsLogin(),
                    AuthState.PendingApproval(UserId("u1"), "u@example.com"),
                    listener,
                    AuthState.SessionLapsed(UserId("u1")),
                )
            decided.forEach { state ->
                runTest {
                    withReadiness { rig, readiness ->
                        rig.auth.authState.value = state

                        val noOneSignedIn = (readiness.signedIn() as? AppResult.Failure)?.error is AuthError.SessionNotFound
                        noOneSignedIn shouldBe !state.isInShell
                    }
                }
            }
        }

        // ── restoredPlayer ────────────────────────────────────────────────────────────────────────────────

        test("the player is read once the book this device had loaded is restored, not before") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, readiness ->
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
                withReadiness(storedBookId = "b1") { rig, readiness ->
                    rig.withBook("b1")

                    readiness.restoredPlayer().chapters shouldBe threeChapters
                }
            }
        }

        test("the restored book is named by its title, so an answer can say which book it acted on") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, readiness ->
                    rig.withBook("b1")

                    readiness.restoredPlayer().loadedTitle shouldBe "The Great Gatsby"
                }
            }
        }

        test("a restored story is what an answer names, and once the whole book is finished it is the book again") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, readiness ->
                    rig.withBook("b1")
                    val story = playingPart(BookId("b1"), startMs = 100_000, endMs = 200_000, bookDurationMs = 300_000)
                    runCurrent()
                    rig.parts.choose(story)

                    readiness.restoredPlayer().loadedTitle shouldBe story.name

                    val _ = rig.positions.savePlaybackState(BookId("b1"), PlaybackUpdate.BookFinished(300_000))
                    readiness.restoredPlayer().loadedTitle shouldBe "The Great Gatsby"
                }
            }
        }

        test("a book the player has just taken up, before its prepared chapters arrive, answers the library's") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, readiness ->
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

        test("right after a restart, a chapter is counted in the book the listener was in, once their place is read") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, readiness ->
                    rig.withBook("b1", chapters = twoBooksInOne)
                    rig.positions.setPosition(savedAt("b1", positionMs = 250_000))
                    val placeRead = CompletableDeferred<Unit>()
                    rig.positions.observeSuspension = { placeRead.await() }
                    val commands = AssistantPlayerCommands(SessionAssistantPlayer(rig.session, readiness))

                    val answer = async(start = CoroutineStart.UNDISPATCHED) { commands.goToChapter(1) }
                    runCurrent()
                    answer.isCompleted shouldBe false

                    placeRead.complete(Unit)
                    val moved = answer.await().shouldBeInstanceOf<AppResult.Success<ChapterMoved>>().data
                    moved.chapter.chapter.id shouldBe "c3"
                }
            }
        }

        test("a restored book with no saved place answers from its start, without waiting") {
            runTest {
                withReadiness(storedBookId = "b1") { rig, readiness ->
                    rig.withBook("b1")

                    readiness.restoredPlayer().positionMs shouldBe 0L
                    testScheduler.currentTime shouldBe 0L
                }
            }
        }

        test("with nothing loaded the player answers no book and no chapters") {
            runTest {
                withReadiness { _, readiness ->
                    val player = readiness.restoredPlayer()
                    player.loadedBook shouldBe null
                    player.loadedTitle shouldBe null
                    player.chapters.shouldBeEmpty()
                }
            }
        }
    })

private val BOUND = 10.seconds

/** One file of two books: "One" and "Two" in the first, "Three" the first chapter of the second. */
private val twoBooksInOne =
    threeChapters.map { chapter ->
        when (chapter.id) {
            "c1" -> chapter.copy(bookTitle = "The First Book")
            "c3" -> chapter.copy(bookTitle = "The Second Book")
            else -> chapter
        }
    }

private fun savedAt(
    bookId: String,
    positionMs: Long,
) = PlaybackPosition(
    bookId = bookId,
    positionMs = positionMs,
    playbackSpeed = 1.0f,
    hasCustomSpeed = false,
    volumeBoostDb = 0f,
    hasCustomBoost = false,
    measuredGainDb = null,
    updatedAtMs = 0L,
    syncedAtMs = null,
    lastPlayedAtMs = 0L,
)

private fun <T> AppResult<T>.failure() = (this as AppResult.Failure).error

private suspend fun TestScope.withReadiness(
    storedBookId: String? = null,
    body: suspend TestScope.(PlayerSessionRig, AssistantReadiness) -> Unit,
) {
    val rig = PlayerSessionRig(this, storedBookId = storedBookId)
    try {
        val signIn = SignInDecision(rig.auth, backgroundScope, within = BOUND)
        val readiness = AssistantReadiness(signIn, rig.session, rig.books, rig.playedName, within = BOUND)
        body(rig, readiness)
    } finally {
        rig.close()
    }
}
