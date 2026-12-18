package com.calypsan.listenup.client.appfunctions

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class AssistantFunctionSupportTest :
    FunSpec({
        test("below Android 16 there are no assistant functions, and the service is not even asked for") {
            var asked = false

            hostsAssistantFunctions(sdkInt = 35) { true.also { asked = true } } shouldBe false
            asked shouldBe false
        }

        test("on Android 16 a build without the assistant function service can't host them") {
            hostsAssistantFunctions(sdkInt = 36) { false } shouldBe false
        }

        test("on Android 16 with the service present, they can") {
            hostsAssistantFunctions(sdkInt = 36) { true } shouldBe true
        }
    })
