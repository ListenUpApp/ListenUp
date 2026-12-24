package com.calypsan.listenup.web

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLElement

/** The finger specs drag with: its speed is the one the spec drew, however busy the machine is. */
class PointerDragsTest :
    FunSpec({
        test("a page that is slow to answer each move doesn't slow the finger down") {
            val target = document.createElement("div") as HTMLElement
            document.body!!.appendChild(target)
            val stamps = mutableListOf<Double>()
            target.addEventListener("pointermove", { event ->
                stamps += event.timeStamp.toDouble()
                val until = window.performance.now() + SLOW_ANSWER_MS
                do {
                    val now = window.performance.now()
                } while (now < until)
            })
            try {
                target.press("touch").moveBy(-30.0, steps = 3, stepMs = 10)
                stamps.zipWithNext { earlier, later -> later - earlier }.forEach { it shouldBe (10.0 plusOrMinus 0.001) }
                stamps.size shouldBe 3
            } finally {
                target.remove()
            }
        }
    })

private const val SLOW_ANSWER_MS = 40.0
