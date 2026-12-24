package com.calypsan.listenup.web

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.browser.document
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event

/**
 * The keys [pressRealKey] presses are the browser's own. Specs about what typing or Escape does rest on this: a
 * dispatched `KeyboardEvent` would leave the field empty here.
 */
class RealKeysTest :
    FunSpec({
        test("a real key types into the focused field, and its events are trusted") {
            val input = document.createElement("input") as HTMLInputElement
            val trusted = mutableListOf<Pair<String, Boolean>>()
            val record: (Event) -> Unit = { event -> trusted += event.type to event.isTrusted }
            ["keydown", "input", "keyup"].forEach { input.addEventListener(it, record) }
            document.body!!.appendChild(input)

            try {
                input.focus()
                pressRealKey("7")

                input.value shouldBe "7"
                trusted shouldBe ["keydown" to true, "input" to true, "keyup" to true]
            } finally {
                input.remove()
            }
        }
    })
