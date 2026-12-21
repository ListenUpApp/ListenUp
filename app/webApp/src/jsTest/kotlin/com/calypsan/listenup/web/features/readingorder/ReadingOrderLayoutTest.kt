package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.web.MIN_TARGET_PX
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.SMALL_PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.clippedIn
import com.calypsan.listenup.web.contentOverflow
import com.calypsan.listenup.web.contrast
import com.calypsan.listenup.web.over
import com.calypsan.listenup.web.pastTheEdge
import com.calypsan.listenup.web.rgba
import com.calypsan.listenup.web.zoomTextTo200
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe

/** The editor at every size it is read at: two columns where they fit, one where they don't, and nothing off the edge. */
class ReadingOrderLayoutTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        fun ViewportFrame.shouldFit() = withClue(pastTheEdge().joinToString("\n")) { contentOverflow() shouldBe 0 }

        test("the books to add stand beside the order where there is room, and under it on a phone") {
            frames.onEditor {
                val order = frame.rect(find(".ro-order"))
                val add = frame.rect(find(".ro-add"))
                add.top shouldBe order.top
                add.left shouldBeGreaterThanOrEqual order.right
            }
            frames.onEditor(width = PHONE) {
                frame.rect(find(".ro-add")).top shouldBeGreaterThanOrEqual frame.rect(find(".ro-order")).bottom
            }
        }

        [SMALL_PHONE, PHONE, 768, 1024, WIDE].forEach { width ->
            test("nothing runs off the edge at $width px, at 100% or 200% text") {
                frames.onEditor(
                    FakeOrderEditor(ultimateEditor(isOnline = false), cosmereBooks(isSecretHistoryChosen = true)),
                    width = width,
                ) {
                    frame.shouldFit()
                    frame.zoomTextTo200()
                    settle()
                    frame.shouldFit()
                    frame.clippedIn(".ro").shouldBeEmpty()
                }
            }
        }

        test("a narrow row keeps its handle and its menu, and leaves the buttons to the menu") {
            frames.onEditor(width = SMALL_PHONE) {
                frame.isShown(named("Move Elantris")) shouldBe true
                frame.isShown(named("Options for Elantris")) shouldBe true
                frame.isShown(named("Move Elantris down")) shouldBe false
                frame.isShown(named("Remove Elantris")) shouldBe false
            }
            frames.onEditor {
                frame.isShown(named("Move Elantris down")) shouldBe true
                frame.isShown(named("Remove Elantris")) shouldBe true
            }
        }

        test("on a phone every control takes a fingertip") {
            frames.onEditor(width = PHONE, height = 1600) {
                [named("Move Elantris"), named("Options for Elantris"), find(".ro-book"), find(".ro-add-go")].forEach {
                    withClue(it.outerHTML.take(120)) { frame.takesTapsWithin(it, MIN_TARGET_PX / 2 - 1) shouldBe true }
                }
            }
        }

        test("every line of words reads at AA in both themes") {
            frames.onEditor(
                FakeOrderEditor(ultimateEditor(isOnline = false), cosmereBooks(isSecretHistoryChosen = true)),
            ) {
                ["light", "dark"].forEach { theme ->
                    find(".luw").setAttribute("data-theme", theme)
                    settle()
                    val panel = rgba(frame.css(find(".ro-add > section"), "background-color")).take(3)
                    val words = [".ro-num", ".ro-s", ".ro-hint", ".ro-add-h", ".ro-book.is-in .ro-t", ".ro-book.is-in .ro-s"]
                    words.forEach { selector ->
                        withClue("$theme $selector") {
                            contrast(rgba(frame.css(find(selector), "color")).take(3), panel) shouldBeGreaterThanOrEqual 4.5
                        }
                    }
                    val note = over(rgba(frame.css(find(".ro-offline"), "background-color")), panel)
                    withClue("$theme offline") {
                        contrast(rgba(frame.css(find(".ro-offline"), "color")).take(3), note) shouldBeGreaterThanOrEqual 4.5
                    }
                }
            }
        }

        test("a lifted row stands out by more than colour") {
            frames.onEditor {
                val resting = frame.css(find(".ro-row"), "box-shadow")
                named("Move Elantris").focus()
                press(" ")
                (frame.css(find(".ro-row.is-lifted"), "box-shadow") == resting) shouldBe false
            }
        }

        test("the last control can be brought clear of the player and the tab bar") {
            frames.onEditor(width = PHONE) {
                find(".ro-add-go").scrollIntoView()
                val main = find(".shell-main")
                main.scrollTop = main.scrollHeight.toDouble()
                settle()
                frame.rect(find(".ro-add-go")).bottom shouldBeLessThan frame.height.toDouble()
                frame.takesTapsWithin(find(".ro-add-go"), 10.0) shouldBe true
            }
        }
    })
