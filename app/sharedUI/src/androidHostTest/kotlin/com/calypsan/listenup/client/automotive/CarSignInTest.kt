package com.calypsan.listenup.client.automotive

import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import dev.mokkery.answering.calls
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

/** A car's one wait for the sign-in, and how long the sign-in goes on being tried behind it. */
class CarSignInTest :
    FunSpec({
        // A car asks for its root, a tab and a folder in turn, and must show each within ten seconds of the tap.
        test("every browse of a visit shares one wait, however long storage stays unreadable") {
            runTest {
                val car = Rig(this) { delay(READING) }.car

                repeat(3) { car.await() shouldBe AuthState.Initializing }

                currentTime shouldBe WAIT.inWholeMilliseconds
            }
        }

        test("a signed-out listener is known within the wait") {
            runTest {
                val car =
                    Rig(this) { states ->
                        delay(1.seconds)
                        states.value = AuthState.NeedsLogin()
                    }.car

                car.await() shouldBe AuthState.NeedsLogin()
                currentTime shouldBe 1_000
            }
        }

        test("a sign-in that proves unreadable is answered at once, and tried again behind the browsing until decided") {
            runTest {
                var readable = false
                val rig = Rig(this) { states -> if (readable) states.value = AuthState.NeedsServerUrl }

                rig.car.await() shouldBe AuthState.Initializing
                currentTime shouldBe 0

                readable = true
                advanceTimeBy(1.minutes)
                rig.states.value shouldBe AuthState.NeedsServerUrl
                val reads = rig.reads

                advanceTimeBy(1.hours)
                rig.reads shouldBe reads
            }
        }

        // One browse used to keep storage being read for as long as the process lived: 3,271 reads in eight hours.
        test("once the car has gone nothing is tried for it, and one that comes back waits afresh") {
            runTest {
                val rig = Rig(this) { delay(READING) }
                val _ = rig.car.await()
                advanceTimeBy(1.minutes)

                rig.car.leave()
                advanceTimeBy(1.minutes)
                val reads = rig.reads
                advanceTimeBy(8.hours)
                rig.reads shouldBe reads

                val back = currentTime
                val _ = rig.car.await()
                currentTime - back shouldBe WAIT.inWholeMilliseconds
                advanceTimeBy(1.minutes)
                rig.reads shouldBeGreaterThan reads + 1
            }
        }
    })

private class Rig(
    scope: TestScope,
    read: suspend (MutableStateFlow<AuthState>) -> Unit,
) {
    val states = MutableStateFlow<AuthState>(AuthState.Initializing)
    var reads = 0
        private set

    private val auth =
        mock<AuthSession>().also { auth ->
            every { auth.authState } calls { states }
            everySuspend { auth.initializeAuthState() } calls {
                reads++
                read(states)
            }
        }

    val car = CarSignIn(SignInDecision(auth, scope.backgroundScope), states, scope.backgroundScope, within = WAIT)
}

/** How long the car waits, shorter than [READING]. */
private val WAIT = 3.seconds

/** How long a reading of unreadable storage takes. */
private val READING = 5.seconds
