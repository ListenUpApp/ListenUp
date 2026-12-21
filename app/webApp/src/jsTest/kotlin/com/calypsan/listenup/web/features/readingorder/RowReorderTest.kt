package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.press
import com.calypsan.listenup.web.nav.Routes
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.delay
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.pointerevents.PointerEvent
import org.w3c.dom.pointerevents.PointerEventInit

/**
 * Rearranging an order by keyboard, mouse and finger. Nothing is saved until a row is put down, every step is said, and
 * a lift always ends: put down, or put back.
 */
class RowReorderTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        fun OpenEditor.handle(title: String) = named("Move $title")

        // --- keyboard ---

        test("Space lifts, the arrows move, Space drops, and each is said") {
            frames.onEditor {
                handle("The Final Empire").focus()

                press(" ") shouldBe true
                said() shouldBe "The Final Empire, lifted. Position 2 of 5."
                handle("The Final Empire").getAttribute("aria-pressed") shouldBe "true"
                find(".ro-row.is-lifted .ro-s").textContent shouldContain "lifted, use ↑ ↓ then Space"

                press("ArrowDown") shouldBe true
                said() shouldBe "The Final Empire, position 3 of 5"
                press("ArrowUp")
                press("ArrowUp")
                said() shouldBe "The Final Empire, position 1 of 5"

                press(" ")
                said() shouldBe "The Final Empire, dropped. Position 1 of 5."
                editor.calls shouldContainExactly
                    ["lift:e-fe", "moveLifted:2", "moveLifted:1", "moveLifted:0", "drop"]
                editor.titles().first() shouldBe "The Final Empire"
                findAll(".ro-row.is-lifted").shouldBeEmpty()
            }
        }

        test("Escape puts the row back where it was, and says so") {
            frames.onEditor {
                handle("The Final Empire").focus()
                press(" ")
                press("ArrowDown")
                press("Escape") shouldBe true

                said() shouldBe "The Final Empire, back at position 2 of 5."
                editor.calls.last() shouldBe "cancel"
                rowTitles()[1] shouldBe "The Final Empire"
                awaitFocus { handle("The Final Empire") }
            }
        }

        test("focus stays on the handle through every step") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                repeat(3) {
                    press("ArrowDown")
                    awaitFocus { handle("Elantris") }
                }
                press(" ")
                awaitFocus { handle("Elantris") }
                editor.titles()[3] shouldBe "Elantris"
            }
        }

        test("the arrows are the page's own until a row is lifted") {
            frames.onEditor {
                handle("Elantris").focus()
                press("ArrowDown") shouldBe false
                press("Escape") shouldBe false
                editor.calls.shouldBeEmpty()
            }
        }

        test("a lifted row at either end stays there") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                press("ArrowUp")
                editor.calls shouldContainExactly ["lift:e-el"]
                said() shouldBe "Elantris, lifted. Position 1 of 5."
            }
        }

        test("a screen reader's press, which is a click and no key, lifts and drops") {
            frames.onEditor {
                handle("Elantris").click()
                settle()
                handle("Elantris").click()
                settle()
                editor.calls shouldContainExactly ["lift:e-el", "drop"]
            }
        }

        test("moving on from a lifted row puts it down") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                press("ArrowDown")
                nameField().focus()
                settle()
                editor.calls.last() shouldBe "drop"
                focused() shouldBe nameField()
            }
        }

        test("pressing blank page puts a lifted row down") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                val _ =
                    find(".shell-main")
                        .dispatchEvent(PointerEvent("pointerdown", PointerEventInit(bubbles = true)))
                settle()
                editor.calls.last() shouldBe "drop"
            }
        }

        test("leaving the page with a row lifted puts it back") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                press("ArrowDown")
                router.navigate(Routes.library)
                settle()
                editor.calls.last() shouldBe "cancel"
            }
        }

        // --- mouse and finger ---

        ["mouse", "touch"].forEach { pointer ->
            test("a $pointer drag moves the row as it passes the others, and saves on letting go") {
                frames.onEditor(width = if (pointer == "touch") PHONE else WIDE) {
                    val step = frame.rect(findAll(".ro-row")[1]).top - frame.rect(findAll(".ro-row")[0]).top
                    val drag = handle("Elantris").press(pointer)
                    settle()
                    find(".ro-row.is-lifted .ro-t").textContent shouldBe "Elantris"
                    // Just past the middle of the second row down.
                    drag.moveBy(step * 2 + 6, steps = 8)
                    settle()
                    editor.titles()[2] shouldBe "Elantris"
                    editor.calls.last() shouldBe "moveLifted:2"

                    drag.up()
                    settle()
                    editor.calls.last() shouldBe "drop"
                    said() shouldBe "Elantris, dropped. Position 3 of 5."
                }
            }
        }

        test("a dragged row does not offer the keyboard's hint") {
            frames.onEditor {
                val drag = handle("Elantris").press("mouse")
                settle()
                find(".ro-row.is-lifted .ro-s").textContent.orEmpty() shouldNotContain "lifted"
                drag.up()
            }
        }

        test("a drag the browser takes back puts the row back") {
            frames.onEditor(width = PHONE) {
                val drag = handle("Elantris").press("touch")
                drag.moveBy(120.0, steps = 4)
                val _ =
                    handle("Elantris").dispatchEvent(
                        PointerEvent("pointercancel", PointerEventInit(pointerId = 7, bubbles = true)),
                    )
                settle()
                editor.calls.last() shouldBe "cancel"
                editor.titles().first() shouldBe "Elantris"
            }
        }

        test("Escape puts a dragged row back, and letting go then does nothing") {
            frames.onEditor {
                val drag = handle("Elantris").press("mouse")
                drag.moveBy(120.0, steps = 4)
                settle()
                press("Escape")
                drag.up()
                settle()
                editor.calls.last() shouldBe "cancel"
                editor.calls.count { it == "drop" } shouldBe 0
            }
        }

        test("the other mouse buttons do not lift") {
            frames.onEditor {
                val _ =
                    handle("Elantris").dispatchEvent(
                        PointerEvent(
                            "pointerdown",
                            PointerEventInit(pointerType = "mouse", button = 2, bubbles = true),
                        ),
                    )
                settle()
                editor.calls.shouldBeEmpty()

                handle("Elantris").press("mouse").up()
                settle()
                editor.calls.first() shouldBe "lift:e-el"
            }
        }

        test("a drag held at the bottom edge scrolls the page under it") {
            frames.onEditor(width = PHONE, height = 420) {
                val main = find(".shell-main")
                val handle = handle("Elantris")
                handle.scrollIntoView()
                val before = main.scrollTop
                val drag = handle.press("touch")
                drag.moveBy(420.0 - frame.rect(handle).top - 90, steps = 4)
                delay(600)
                main.scrollTop shouldBeGreaterThan before
                drag.up()
            }
        }

        test("a finger on the handle drags rather than scrolls") {
            frames.onEditor(width = PHONE) {
                frame.css(handle("Elantris"), "touch-action") shouldBe "none"
            }
        }

        // --- focus after the buttons and the menu ---

        test("focus goes with the row a button moved, and off a button the move switched off") {
            frames.onEditor {
                click(named("Move The Final Empire up"))
                awaitFocus { named("Move The Final Empire down") }
                click(named("Move The Final Empire down"))
                awaitFocus { named("Move The Final Empire down") }
            }
        }

        test("focus goes with the row its menu moved") {
            frames.onEditor {
                click(named("Options for Elantris"))
                click(findAll("[role=menuitem]").first { it.textContent?.trim() == "Move to bottom" })
                awaitFocus { named("Options for Elantris") }
                editor.titles().last() shouldBe "Elantris"
            }
        }

        test("after a removal focus goes to the same button on the next row, or the one before at the end") {
            frames.onEditor {
                click(named("Remove The Hero of Ages"))
                awaitFocus { named("Remove Warbreaker") }
                click(named("Remove Warbreaker"))
                awaitFocus { named("Remove The Well of Ascension") }
            }
        }

        test("after the last book goes, focus goes to the heading of the books") {
            frames.onEditor(FakeOrderEditor(ultimateEditor(rows = ultimateRows().take(1)))) {
                click(named("Remove Elantris"))
                awaitFocus { find(".ro-books-h") }
            }
        }

        test("after Undo focus goes to the book that came back") {
            frames.onEditor {
                click(named("Remove The Final Empire"))
                (focused() as HTMLElement).blur()
                toasts.messages
                    .single()
                    .action!!
                    .onAction()
                settle()
                awaitFocus { named("Move The Final Empire") }
            }
        }

        test("a change from another device leaves focus where the reader is") {
            frames.onEditor {
                nameField().focus()
                editor.update { copy(rows = rows.reversed()) }
                settle()
                focused() shouldBe nameField()
            }
        }

        // --- a lift always ends ---

        test("the window losing focus puts a lifted row down") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                press("ArrowDown")
                val _ =
                    frame.host.ownerDocument!!
                        .defaultView!!
                        .dispatchEvent(Event("blur"))
                settle()
                editor.calls.last() shouldBe "drop"
            }
        }

        test("a lift ends when its row is taken out on another device, and the arrows are the page's again") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                editor.update { copy(rows = rows.drop(1), liftedEntryId = null) }
                settle()
                named("Move The Final Empire").focus()
                press("ArrowDown") shouldBe false
                editor.calls.none { it.startsWith("moveLifted") } shouldBe true
                press(" ")
                editor.calls.last() shouldBe "lift:e-fe"
            }
        }

        /** Another device adds Secret History at the top and takes The Well of Ascension out. */
        fun FakeOrderEditor.syncMidGesture() =
            update {
                val arrived = rows.last().copy(entryId = "e-sh", book = rows.last().book.copy(title = "Secret History"))
                copy(rows = [arrived] + rows.filterNot { it.entryId == "e-wa" })
            }

        test("a book arriving and another leaving mid-lift: the keys still move the lifted book, from where it is now") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                editor.syncMidGesture()
                settle()

                press("ArrowDown")
                press("ArrowDown")
                press(" ")

                editor.calls.takeLast(3) shouldContainExactly ["moveLifted:2", "moveLifted:3", "drop"]
                rowTitles() shouldContainExactly
                    ["Secret History", "The Final Empire", "The Hero of Ages", "Elantris", "Warbreaker"]
                focused() shouldBe handle("Elantris")
            }
        }

        test("a book arriving and another leaving mid-drag: the dragged book lands where the pointer lets go") {
            frames.onEditor {
                val drag = handle("Elantris").press("mouse")
                drag.moveBy(10.0, steps = 2)
                settle()
                editor.syncMidGesture()
                settle()

                val heroOfAges = frame.rect(findAll(".ro-row").first { it.textContent.orEmpty().contains("Hero of Ages") })
                drag.moveTo(heroOfAges.top + heroOfAges.height / 2 + 6, steps = 4)
                settle()
                drag.up()
                settle()

                editor.calls.last() shouldBe "drop"
                rowTitles() shouldContainExactly
                    ["Secret History", "The Final Empire", "The Hero of Ages", "Elantris", "Warbreaker"]
            }
        }

        test("a step counts from where the row is now, when books came in above it mid-lift") {
            frames.onEditor {
                handle("Elantris").focus()
                press(" ")
                val arrived = ultimateRows().last().copy(entryId = "e-new")
                editor.update { copy(rows = [arrived] + rows) }
                settle()
                press("ArrowDown")
                editor.calls.last() shouldBe "moveLifted:2"
            }
        }
    })
