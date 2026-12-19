package com.calypsan.listenup.client.data.auth

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class SignInDecisionTest :
    FunSpec({
        val listener = AuthState.Authenticated(UserId("u1"), SessionId("s1"))
        val fallback = AuthState.NeedsLogin(storedSignInUnreadable = true)

        test("a process that starts with nothing decided decides the sign-in once it is asked to") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = { auth.authState.value = listener }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.start()
                runCurrent()

                auth.authState.value shouldBe listener
                auth.initializeCalls shouldBe 1
            }
        }

        test("waiting for the sign-in answers it once it is decided") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = { auth.authState.value = AuthState.NeedsLogin() }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.awaitDecided() shouldBe AuthState.NeedsLogin()
            }
        }

        test("a sign-in already decided is not decided again") {
            runTest {
                val auth = FakeAuthSession(authState = listener)
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.awaitDecided() shouldBe listener
                auth.initializeCalls shouldBe 0
            }
        }

        // The app, a car and an assistant can each ask in the same moment of a fresh process. The second
        // derivation used to race the first, and could overwrite a sign-in that had just landed.
        test("every start and every wait at once decides the sign-in exactly once") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                val release = CompletableDeferred<Unit>()
                auth.onInitializeAuthState = {
                    release.await()
                    auth.authState.value = listener
                }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.start()
                val first = async(start = CoroutineStart.UNDISPATCHED) { decision.awaitDecided() }
                val second = async(start = CoroutineStart.UNDISPATCHED) { decision.awaitDecided() }
                decision.start()
                runCurrent()
                release.complete(Unit)

                first.await() shouldBe listener
                second.await() shouldBe listener
                auth.initializeCalls shouldBe 1
            }
        }

        // A server that takes longer than the wait to answer used to have its check cancelled with the
        // wait, after it had already moved the sign-in to CheckingServer, where it then stayed for the
        // life of the process: nothing decides a state that is no longer Initializing.
        test("a decision slower than the wait is answered undecided and still runs to its end") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = {
                    auth.authState.value = AuthState.CheckingServer
                    delay(BOUND * 3)
                    auth.authState.value = AuthState.NeedsLogin()
                }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.awaitDecided() shouldBe AuthState.CheckingServer

                advanceTimeBy(BOUND * 3)
                runCurrent()
                auth.authState.value shouldBe AuthState.NeedsLogin()
            }
        }

        // ── A sign-in storage holds but can't read yet: initializeAuthState leaves it Initializing ──

        test("an unreadable sign-in stays undecided with no screen, and the next ask decides it") {
            runTest {
                var readable = false
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = { if (readable) auth.authState.value = listener }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.start()
                runCurrent()
                auth.authState.value shouldBe AuthState.Initializing
                auth.fallbacks shouldBe 0

                readable = true
                decision.awaitDecided() shouldBe listener
                auth.initializeCalls shouldBe 2
            }
        }

        test("a car waits for the reading to end, not for its whole bound, when the sign-in is unreadable") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = { delay(READING) }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.awaitDecided() shouldBe AuthState.Initializing

                currentTime shouldBe READING.inWholeMilliseconds
            }
        }

        test("a screen joins the reading already running and decides from it") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = {
                    delay(READING)
                    auth.authState.value = listener
                }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.start()
                decision.startOnScreen()
                advanceTimeBy(READING)
                runCurrent()

                auth.authState.value shouldBe listener
                auth.initializeCalls shouldBe 1
                auth.fallbacks shouldBe 0
            }
        }

        // Storage that came back just as the reading the screen joined gave up on it: the listener opening the app is
        // owed a reading of their own before being sent to sign in.
        test("a screen that joins a reading about to give up reads once more before it asks the server") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = {
                    val readable = auth.initializeCalls > 1
                    delay(READING)
                    if (readable) auth.authState.value = listener
                }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.start()
                advanceTimeBy(READING - 1.seconds)
                decision.startOnScreen()
                advanceTimeBy(READING * 2)
                runCurrent()

                auth.authState.value shouldBe listener
                auth.initializeCalls shouldBe 2
                auth.fallbacks shouldBe 0
            }
        }

        // A Keystore key that stays broken must not leave the listener on a blank screen for good.
        test("a screen settles a sign-in that still can't be read by asking the server, once") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onFallBackToSignIn = {
                    auth.authState.value = AuthState.CheckingServer
                    delay(READING)
                    auth.authState.value = fallback
                }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.startOnScreen()
                decision.startOnScreen()
                advanceTimeBy(READING * 3)
                runCurrent()

                auth.authState.value shouldBe fallback
                auth.fallbacks shouldBe 1
            }
        }

        test("once decided, no ask from a car, a screen or an unlock decides again") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = { auth.authState.value = AuthState.NeedsLogin() }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.awaitDecided() shouldBe AuthState.NeedsLogin()
                decision.start()
                decision.startOnScreen()
                runCurrent()
                decision.awaitDecided() shouldBe AuthState.NeedsLogin()

                auth.initializeCalls shouldBe 1
                auth.fallbacks shouldBe 0
            }
        }

        // ── The sign-in screen an unreadable store fell back to: not a sign-out, so it gives way ──

        test("a sign-in that can be read again takes the sign-in screen's place, whoever asks next") {
            listOf<Pair<String, suspend (SignInDecision) -> Unit>>(
                "the app coming to the front" to { it.startOnScreen() },
                "the phone being unlocked" to { it.start() },
                "a car" to { it.awaitForCar() },
                "an assistant" to { it.awaitDecided() },
            ).forEach { [who, ask] ->
                withClue(who) {
                    runTest {
                        val auth = FakeAuthSession(authState = fallback)
                        auth.onInitializeAuthState = { auth.authState.value = listener }

                        ask(SignInDecision(auth, backgroundScope, within = BOUND))
                        runCurrent()

                        auth.authState.value shouldBe listener
                        auth.fallbacks shouldBe 0
                    }
                }
            }
        }

        test("the sign-in screen stays up, and is not asked for again, while storage still can't be read") {
            runTest {
                val auth = FakeAuthSession(authState = fallback)
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.startOnScreen()
                runCurrent()

                auth.authState.value shouldBe fallback
                auth.initializeCalls shouldBe 1
                auth.fallbacks shouldBe 0
            }
        }

        test("a listener filling in the sign-in form is not interrupted, and one who empties it is tried for again") {
            runTest {
                val auth = FakeAuthSession(authState = fallback)
                auth.onInitializeAuthState = { auth.authState.value = listener }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                val typing = launch { decision.holdWhileSigningIn() }
                runCurrent()
                decision.startOnScreen()
                runCurrent()
                auth.authState.value shouldBe fallback
                auth.initializeCalls shouldBe 0

                typing.cancelAndJoin()
                decision.startOnScreen()
                runCurrent()
                auth.authState.value shouldBe listener
            }
        }

        test("a listener who starts typing while the sign-in is being read again is not interrupted by it") {
            runTest {
                val auth = FakeAuthSession(authState = fallback)
                auth.onInitializeAuthState = {
                    delay(READING)
                    auth.authState.value = listener
                }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND)

                decision.start()
                advanceTimeBy(1.seconds)
                val typing = launch { decision.holdWhileSigningIn() }
                advanceTimeBy(READING * 2)

                auth.authState.value shouldBe fallback
                typing.cancel()
            }
        }

        // ── A car's wait ──

        // A car asks for its root, a tab and a folder in turn, and must show each within ten seconds of the tap.
        test("every browse a car makes shares one wait, however long storage stays unreadable") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = { delay(READING) }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND, carWithin = CAR_BOUND)

                repeat(3) { decision.awaitForCar() shouldBe AuthState.Initializing }

                currentTime shouldBe CAR_BOUND.inWholeMilliseconds
            }
        }

        test("a car's signed-out listener is known within the wait") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = {
                    delay(1.seconds)
                    auth.authState.value = AuthState.NeedsLogin()
                }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND, carWithin = CAR_BOUND)

                decision.awaitForCar() shouldBe AuthState.NeedsLogin()
                currentTime shouldBe 1_000
            }
        }

        test("behind a car's browsing the sign-in is tried again at intervals until it is decided, then left alone") {
            runTest {
                val auth = FakeAuthSession(authState = AuthState.Initializing)
                auth.onInitializeAuthState = { if (auth.initializeCalls == 3) auth.authState.value = listener }
                val decision = SignInDecision(auth, backgroundScope, within = BOUND, carWithin = CAR_BOUND)

                repeat(5) { decision.awaitForCar() shouldBe AuthState.Initializing }
                auth.initializeCalls shouldBe 1

                advanceTimeBy(CAR_RETRY_INTERVAL * 2 + 1.seconds)
                auth.authState.value shouldBe listener

                advanceTimeBy(CAR_RETRY_INTERVAL * 5)
                auth.initializeCalls shouldBe 3
            }
        }
    })

private val BOUND = 10.seconds

/** How long a car waits, shorter than [READING]. */
private val CAR_BOUND = 3.seconds

/** How long a reading of unreadable storage takes: its retries, well inside [BOUND]. */
private val READING = 5.seconds
