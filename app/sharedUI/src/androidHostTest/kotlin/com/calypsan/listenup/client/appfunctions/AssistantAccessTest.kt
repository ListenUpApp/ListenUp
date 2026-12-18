package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.domain.model.AuthState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class AssistantAccessTest :
    FunSpec({
        test("signed in with the switch on, every function is turned on") {
            runTest {
                val rig = Rig(this, auth = signedIn(), switchedOn = true)

                rig.switch.calls shouldBe [true]
                rig.stop()
            }
        }

        test("signed in with the switch off, the functions are turned off") {
            runTest {
                val rig = Rig(this, auth = signedIn(), switchedOn = false)

                rig.switch.calls shouldBe [false]
                rig.stop()
            }
        }

        test("turning the switch off turns the functions off") {
            runTest {
                val rig = Rig(this, auth = signedIn(), switchedOn = true)

                rig.switchedOn.value = false
                runCurrent()

                rig.switch.calls shouldBe [true, false]
                rig.stop()
            }
        }

        test("signing out turns the functions off, and signing back in with the switch on turns them on") {
            runTest {
                val rig = Rig(this, auth = signedIn(), switchedOn = true)

                rig.auth.value = AuthState.NeedsLogin()
                runCurrent()
                rig.auth.value = signedIn()
                runCurrent()

                rig.switch.calls shouldBe [true, false, true]
                rig.stop()
            }
        }

        test("a lapsed session keeps its listener, so the functions stay on") {
            runTest {
                val rig = Rig(this, auth = signedIn(), switchedOn = true)

                rig.auth.value = AuthState.SessionLapsed(UserId("u1"))
                runCurrent()

                rig.switch.calls shouldBe [true]
                rig.stop()
            }
        }

        test("nothing is decided while startup has not settled who is signed in") {
            runTest {
                val rig = Rig(this, auth = AuthState.Initializing, switchedOn = true)

                rig.switch.calls shouldBe []
                rig.auth.value = signedIn()
                runCurrent()

                rig.switch.calls shouldBe [true]
                rig.stop()
            }
        }

        test("on a device that can't host the functions, nothing is ever set") {
            runTest {
                val switchedOn = MutableStateFlow(true)
                AssistantAccess(MutableStateFlow(signedIn()), switchedOn, functions = null).run()
            }
        }

        test("a switch the system refuses does not end the following") {
            runTest {
                val rig = Rig(this, auth = signedIn(), switchedOn = true, failFirst = true)

                rig.switchedOn.value = false
                runCurrent()

                rig.switch.calls shouldBe [true, false]
                rig.stop()
            }
        }
    })

private fun signedIn() = AuthState.Authenticated(userId = UserId("u1"), sessionId = SessionId("s1"))

/** Records every [setAllEnabled]; with [failFirst], the first call throws after it is recorded. */
private class RecordingSwitch(
    private var failFirst: Boolean,
) : AssistantFunctionSwitch {
    val calls = mutableListOf<Boolean>()

    override suspend fun setAllEnabled(enabled: Boolean) {
        calls += enabled
        if (failFirst) {
            failFirst = false
            error("the system refused")
        }
    }
}

/** Runs an [AssistantAccess] over controllable inputs on the test scheduler. */
private class Rig(
    testScope: TestScope,
    auth: AuthState,
    switchedOn: Boolean,
    failFirst: Boolean = false,
) {
    val auth = MutableStateFlow(auth)
    val switchedOn = MutableStateFlow(switchedOn)
    val switch = RecordingSwitch(failFirst)
    private val job =
        CoroutineScope(testScope.coroutineContext).launch {
            AssistantAccess(authStates = this@Rig.auth, switchedOn = this@Rig.switchedOn, functions = switch).run()
        }

    init {
        testScope.runCurrent()
    }

    fun stop() = job.cancel()
}
