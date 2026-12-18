package com.calypsan.listenup.client.features.settings

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** When Settings › Account shows "Let assistants use ListenUp", and in which position. */
class AssistantAccessRowValueTest :
    FunSpec({
        test("on a device that can host assistant functions, the row shows the stored switch") {
            assistantAccessRowValue(deviceHostsAssistants = true, stored = true) shouldBe true
            assistantAccessRowValue(deviceHostsAssistants = true, stored = false) shouldBe false
        }

        test("on a device that can't, there is no row, whatever was stored") {
            assistantAccessRowValue(deviceHostsAssistants = false, stored = true) shouldBe null
            assistantAccessRowValue(deviceHostsAssistants = false, stored = false) shouldBe null
        }

        test("until the stored choice is known there is no row, rather than an off that flicks on") {
            assistantAccessRowValue(deviceHostsAssistants = true, stored = null) shouldBe null
        }
    })
