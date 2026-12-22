package com.calypsan.listenup.web.design

import androidx.compose.runtime.mutableStateOf
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.shouldBeBetween
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import org.jetbrains.compose.web.css.height
import org.jetbrains.compose.web.css.px
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.KeyboardEventInit

private const val FRAME_HEIGHT = 800

private const val ROWS = 40

/** Taller than the frame, so a row it pushes down is out of sight. */
private const val LATE_BLOCK = 900

/** The row most specs land on: far enough down that nothing but a landing brings it up. */
private const val TARGET = "row-25"

/** A link that leads to one row of a page: found, shown, lit once, and never the wrong one. */
class LandingTest :
    FunSpec({
        val frames = ViewportFrames()
        val rowsLoaded = mutableStateOf(true)
        val lateBlock = mutableStateOf(false)
        val landing = mutableStateOf<Landing?>(null)

        afterTest {
            frames.disposeAll()
            rowsLoaded.value = true
            lateBlock.value = false
            landing.value = null
        }

        fun mount() =
            frames.mount(1280, FRAME_HEIGHT) {
                InShell {
                    LandingPage(landing.value) {
                        // Wrapped, as the rows are: the scroller is a flex column and would squash a bare block.
                        if (lateBlock.value) Div { Div(attrs = { style { height(LATE_BLOCK.px) } }) { Text("Late") } }
                        if (rowsLoaded.value) {
                            repeat(ROWS) { i ->
                                LandingRow("row-$i") {
                                    Div(attrs = { style { height(60.px) } }) { Text("Row $i") }
                                }
                            }
                        }
                    }
                }
            }

        test("the row comes up into the upper third, lights, takes focus, and goes out again") {
            landing.value = Landing(TARGET, name = "Bedtime")
            val frame = mount()

            awaitThat("the row to light") { frame.litRow() == TARGET }
            val port = frame.rect(frame.find(".shell-main"))
            val row = frame.find("[data-landing=$TARGET]")
            awaitThat("the row to come up") { frame.rect(row).top < port.top + port.height / 2 }

            (frame.rect(row).top - port.top).shouldBeBetween(0.0, port.height / 3, 0.0)
            frame.host.ownerDocument!!.activeElement shouldBe row
            row.getAttribute("role") shouldBe "group"
            row.getAttribute("aria-label") shouldBe "Bedtime"

            awaitThat("the light to go out") { frame.litRow() == null }
        }

        test("a page without a landing lights nothing and puts none of its rows in focus's way") {
            val frame = mount()
            delay(200)

            frame.litRow() shouldBe null
            frame.findAll(".land[tabindex]").shouldBeEmpty()
        }

        test("a row that loads after the page is still landed on") {
            rowsLoaded.value = false
            landing.value = Landing(TARGET, name = "Bedtime")
            val frame = mount()
            delay(300)
            rowsLoaded.value = true

            awaitThat("the late row to light") { frame.litRow() == TARGET }
            delay(LIT_MS / 2)
            frame.litRow() shouldBe TARGET
        }

        test("a row that comes too late is not lit, and the page stays where it is") {
            rowsLoaded.value = false
            landing.value = Landing(TARGET, name = "Bedtime", rowWaitMs = 100)
            val frame = mount()
            delay(400)
            rowsLoaded.value = true
            delay(200)

            frame.litRow() shouldBe null
            frame.find(".shell-main").scrollTop shouldBe 0.0
        }

        test("a row this page does not have lights no other") {
            landing.value = Landing("row-nowhere", name = "Nowhere")
            val frame = mount()
            delay(300)

            frame.litRow() shouldBe null
        }

        test("a reader who starts scrolling before the row has come is left alone") {
            rowsLoaded.value = false
            landing.value = Landing(TARGET, name = "Bedtime")
            val frame = mount()
            delay(100)
            frame.find(".shell-main").dispatchEvent(Event("wheel"))
            delay(200)
            rowsLoaded.value = true
            delay(200)

            frame.litRow() shouldBe null
            frame.find(".shell-main").scrollTop shouldBe 0.0
        }

        test("a reader who scrolls away while the row is lit is not pulled back") {
            landing.value = Landing(TARGET, name = "Bedtime")
            val frame = mount()
            val main = frame.find(".shell-main")
            awaitThat("the row to come up") { frame.litRow() == TARGET && main.scrollTop > 0.0 }

            main.dispatchEvent(Event("wheel"))
            main.scrollTop = 0.0
            delay(200)

            main.scrollTop shouldBe 0.0
        }

        test("a reader who tabs away before the row has come keeps their focus") {
            rowsLoaded.value = false
            landing.value = Landing(TARGET, name = "Bedtime")
            val frame = mount()
            delay(100)
            // Choosing a result took the button away, so focus, and the key, are on the body: outside the scroller.
            val body = frame.host.ownerDocument!!.body!!
            body.dispatchEvent(KeyboardEvent("keydown", KeyboardEventInit(key = "Tab", bubbles = true)))
            delay(200)
            rowsLoaded.value = true
            delay(200)

            frame.litRow() shouldBe null
            frame.host.ownerDocument!!.activeElement shouldBe body
        }

        test("a lit row keeps its place when something loads above it") {
            landing.value = Landing(TARGET, name = "Bedtime")
            val frame = mount()
            val main = frame.find(".shell-main")
            // Some browsers would hold the row themselves; not all do.
            main.style.setProperty("overflow-anchor", "none")
            awaitThat("the row to come up") { frame.litRow() == TARGET && main.scrollTop > 0.0 }
            val port = frame.rect(main)
            val scrolled = main.scrollTop
            val tall = main.scrollHeight

            lateBlock.value = true
            awaitThat("the block to push the page down") { main.scrollHeight >= tall + LATE_BLOCK }
            awaitThat("the row to be brought back") { main.scrollTop >= scrolled + LATE_BLOCK - 1 }

            frame.litRow() shouldBe TARGET
            (frame.rect(frame.find("[data-landing=$TARGET]")).top - port.top).shouldBeBetween(0.0, port.height / 3, 0.0)
        }

        test("the same landing does not light the row again when the row is drawn afresh") {
            landing.value = Landing(TARGET, name = "Bedtime")
            val frame = mount()
            awaitThat("the row to light") { frame.litRow() == TARGET }
            awaitThat("the light to go out") { frame.litRow() == null }

            rowsLoaded.value = false
            awaitThat("the rows to go") { frame.findAll(".land").isEmpty() }
            rowsLoaded.value = true
            delay(300)

            frame.litRow() shouldBe null
        }

        test("the light takes no room: the row and its neighbours keep their places") {
            val frame = mount()
            val before = frame.rows().map { it.getBoundingClientRect().height }
            landing.value = Landing(TARGET, name = "Bedtime")
            awaitThat("the row to light") { frame.litRow() == TARGET }

            frame.rows().map { it.getBoundingClientRect().height } shouldBe before
        }
    })

private fun ViewportFrame.rows(): List<HTMLElement> = findAll(".land")
