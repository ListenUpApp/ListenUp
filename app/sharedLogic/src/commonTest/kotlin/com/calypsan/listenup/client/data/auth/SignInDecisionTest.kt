package com.calypsan.listenup.client.data.auth

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class SignInDecisionTest :
    FunSpec({
        val listener = AuthState.Authenticated(UserId("u1"), SessionId("s1"))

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
    })

private val BOUND = 10.seconds
