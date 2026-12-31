package com.calypsan.listenup.client.presentation.auth

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SignOutTest :
    FunSpec({
        test("with nothing to lose it signs out and asks nothing") {
            runTest {
                val account = Account(this)

                account.signOut.start()
                account.signOut.step.value shouldBe SignOutStep.Working
                runCurrent()

                account.attempts shouldContainExactly [false]
                account.isSignedOut shouldBe true
                account.signOut.step.value shouldBe SignOutStep.Idle
            }
        }

        test("what would be lost is asked about, and nobody is signed out meanwhile") {
            runTest {
                val account = Account(this, hasUnsent = true)

                account.signOut.start()
                runCurrent()

                account.signOut.step.value shouldBe SignOutStep.Asking
                account.isSignedOut shouldBe false
            }
        }

        test("going ahead signs out whatever is lost") {
            runTest {
                val account = Account(this, hasUnsent = true)
                account.signOut.start()
                runCurrent()

                account.signOut.goAhead()
                account.signOut.step.value shouldBe SignOutStep.GoingAhead
                runCurrent()

                account.attempts shouldContainExactly [false, true]
                account.isSignedOut shouldBe true
                account.signOut.step.value shouldBe SignOutStep.Idle
            }
        }

        test("Cancel keeps them signed in, and the next time it tries to send again") {
            runTest {
                val account = Account(this, hasUnsent = true)
                account.signOut.start()
                runCurrent()

                account.signOut.cancel()
                runCurrent()

                account.signOut.step.value shouldBe SignOutStep.Idle
                account.isSignedOut shouldBe false

                account.hasUnsent = false
                account.signOut.start()
                runCurrent()
                account.attempts shouldContainExactly [false, false]
                account.isSignedOut shouldBe true
            }
        }

        test("a second tap doesn't start a second sign-out, and Cancel doesn't end one") {
            runTest {
                val account = Account(this, hasUnsent = true)
                account.gate = CompletableDeferred()

                account.signOut.start()
                account.signOut.start()
                runCurrent()
                account.signOut.start()
                account.signOut.goAhead()
                account.signOut.cancel()
                runCurrent()
                account.signOut.step.value shouldBe SignOutStep.Working
                account.attempts shouldContainExactly [false]

                account.gate?.complete(Unit)
                runCurrent()
                account.signOut.goAhead()
                account.signOut.goAhead()
                runCurrent()
                account.attempts shouldContainExactly [false, true]
            }
        }

        test("a question nobody saw never keeps them from signing out: starting again tries again, and asks again") {
            runTest {
                val account = Account(this, hasUnsent = true)
                account.signOut.start()
                runCurrent()

                account.signOut.start()
                account.signOut.step.value shouldBe SignOutStep.Working
                runCurrent()
                account.signOut.step.value shouldBe SignOutStep.Asking
                account.attempts shouldContainExactly [false, false]

                account.hasUnsent = false
                account.signOut.start()
                runCurrent()
                account.isSignedOut shouldBe true
            }
        }

        test("nothing but its question can be answered") {
            runTest {
                val account = Account(this)

                account.signOut.goAhead()
                account.signOut.cancel()
                runCurrent()

                account.attempts.shouldBeEmpty()
            }
        }

        test("a sign-out that fails can be tried again") {
            runTest {
                val account = Account(this)
                account.failure = IllegalStateException("storage refused")

                account.signOut.start()
                runCurrent()
                shouldThrow<IllegalStateException> { throw account.uncaught.single() }
                account.signOut.step.value shouldBe SignOutStep.Idle

                account.failure = null
                account.signOut.start()
                runCurrent()
                account.isSignedOut shouldBe true
            }
        }
    })

private class Account(
    test: TestScope,
    var hasUnsent: Boolean = false,
) {
    val attempts = mutableListOf<Boolean>()
    val uncaught = mutableListOf<Throwable>()
    var isSignedOut = false
    var failure: Throwable? = null
    var gate: CompletableDeferred<Unit>? = null
    private val scope =
        CoroutineScope(
            SupervisorJob() + StandardTestDispatcher(test.testScheduler) +
                CoroutineExceptionHandler { _, e -> uncaught += e },
        )
    val signOut =
        SignOut(scope) { evenIfUnsent ->
            attempts += evenIfUnsent
            gate?.await()
            failure?.let { throw it }
            isSignedOut = evenIfUnsent || !hasUnsent
            isSignedOut
        }
}
