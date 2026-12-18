package com.calypsan.listenup.client.appfunctions

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class AssistantAccessTest :
    FunSpec({
        test("with the switch on, every function is turned on") {
            runTest {
                val rig = Rig(this, switchedOn = true)

                rig.switch.calls shouldBe [true]
                rig.stop()
            }
        }

        test("with the switch off, the functions are turned off") {
            runTest {
                val rig = Rig(this, switchedOn = false)

                rig.switch.calls shouldBe [false]
                rig.stop()
            }
        }

        test("the functions follow the switch off and back on") {
            runTest {
                val rig = Rig(this, switchedOn = true)

                rig.switchedOn.value = false
                runCurrent()
                rig.switchedOn.value = true
                runCurrent()

                rig.switch.calls shouldBe [true, false, true]
                rig.stop()
            }
        }

        test("nothing is set while the switch has no answer yet") {
            runTest {
                val rig = Rig(this, switchedOn = null)

                rig.switch.calls shouldBe []
                rig.switchedOn.value = true
                runCurrent()

                rig.switch.calls shouldBe [true]
                rig.stop()
            }
        }

        test("on a device that can't host the functions, nothing is ever set") {
            runTest {
                AssistantAccess(switchedOn = MutableStateFlow(true), functions = null).run()
            }
        }

        test("a change the system refuses is tried again, further apart each time, until it takes") {
            runTest {
                val rig = Rig(this, switchedOn = true, refusals = 2)

                rig.switch.callTimes shouldBe [0L]
                advanceTimeBy(2.seconds)
                runCurrent()
                rig.switch.callTimes shouldBe [0L, 2_000L]
                advanceTimeBy(4.seconds)
                runCurrent()

                rig.switch.callTimes shouldBe [0L, 2_000L, 6_000L]
                rig.switch.calls shouldBe [true, true, true]
                rig.stop()
            }
        }

        test("a change the system keeps refusing is given up after four tries") {
            runTest {
                val rig = Rig(this, switchedOn = true, refusals = Int.MAX_VALUE)

                advanceTimeBy(60.seconds)
                runCurrent()

                rig.switch.callTimes shouldBe [0L, 2_000L, 6_000L, 14_000L]
                rig.stop()
            }
        }

        test("a newer value calls off the retries of an older one") {
            runTest {
                val rig = Rig(this, switchedOn = true, refusals = 1)

                rig.switchedOn.value = false
                runCurrent()
                advanceTimeBy(60.seconds)
                runCurrent()

                rig.switch.calls shouldBe [true, false]
                rig.stop()
            }
        }
    })

/** Records every [setAllEnabled] and when it came; the first [refusals] calls throw after they are recorded. */
private class RecordingSwitch(
    private val testScope: TestScope,
    private var refusals: Int,
) : AssistantFunctionSwitch {
    val calls = mutableListOf<Boolean>()
    val callTimes = mutableListOf<Long>()

    override suspend fun setAllEnabled(enabled: Boolean) {
        calls += enabled
        callTimes += testScope.testScheduler.currentTime
        if (refusals > 0) {
            refusals--
            error("the system refused")
        }
    }
}

/** Runs an [AssistantAccess] over a controllable switch on the test scheduler; null is a switch not yet known. */
private class Rig(
    testScope: TestScope,
    switchedOn: Boolean?,
    refusals: Int = 0,
) {
    val switchedOn = MutableStateFlow(switchedOn)
    val switch = RecordingSwitch(testScope, refusals)
    private val job =
        CoroutineScope(testScope.coroutineContext).launch {
            AssistantAccess(switchedOn = this@Rig.switchedOn.filterNotNull(), functions = switch).run()
        }

    init {
        testScope.runCurrent()
    }

    fun stop() = job.cancel()
}
