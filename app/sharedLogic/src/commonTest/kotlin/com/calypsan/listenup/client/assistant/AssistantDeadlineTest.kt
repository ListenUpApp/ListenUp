package com.calypsan.listenup.client.assistant

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest

class AssistantDeadlineTest :
    FunSpec({
        test("a call has the start bound to wait in, less the answer's way back") {
            runTest {
                AssistantDeadline(testScheduler.timeSource).left shouldBe 13.seconds
            }
        }

        test("time the call spends waiting is time it no longer has, down to none") {
            runTest {
                val deadline = AssistantDeadline(testScheduler.timeSource)

                delay(10.seconds)
                deadline.left shouldBe 3.seconds

                delay(10.seconds)
                deadline.left shouldBe Duration.ZERO
            }
        }
    })
