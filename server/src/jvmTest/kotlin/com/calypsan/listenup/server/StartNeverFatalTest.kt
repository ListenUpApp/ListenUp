package com.calypsan.listenup.server

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** A background start that throws is logged and swallowed, so the starts after it still happen. */
class StartNeverFatalTest :
    FunSpec({

        test("a start that throws does not stop the next one") {
            val started = mutableListOf<String>()

            startNeverFatal("push worker start failed") { error("boom") }
            startNeverFatal("pull worker start failed") { started += "pull" }

            started shouldBe listOf("pull")
        }
    })
