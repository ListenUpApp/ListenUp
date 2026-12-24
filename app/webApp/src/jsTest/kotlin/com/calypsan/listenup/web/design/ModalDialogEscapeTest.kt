package com.calypsan.listenup.web.design

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.features.ratings.RateBookDialog
import com.calypsan.listenup.web.pressRealKey
import com.calypsan.listenup.web.pressRealKeys
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.browser.document
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLDialogElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLTextAreaElement
import org.w3c.dom.asList

/**
 * Escape on a dialog that may refuse to close, with the browser's real key. A page may refuse one Escape per press of
 * something else; the browser closes the dialog on the next one whatever the page says.
 */
class ModalDialogEscapeTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest {
            mounts.disposeAll()
            (document.activeElement as? HTMLElement)?.blur()
        }

        fun HTMLElement.dialog() = querySelector("dialog") as HTMLDialogElement

        fun HTMLElement.buttonSaying(words: String): HTMLElement =
            querySelectorAll("button").asList().first { it.textContent == words } as HTMLElement

        test("a changed rating still asks before it goes after a second Escape, and keeps the draft") {
            var dismissals = 0
            val host =
                mounts.mount {
                    RateBookDialog(open = true, current = null, onSave = { _, _ -> }, onClear = {}, onDismiss = { dismissals++ })
                }
            awaitFrame()
            (host.querySelector("textarea") as HTMLElement).focus()
            pressRealKey("a")

            pressRealKeys("Escape", "Escape")

            host.dialog().open shouldBe true
            host.dialog().matches(":modal") shouldBe true
            host.textContent.orEmpty() shouldContain "Discard your changes?"
            dismissals shouldBe 0
            host.buttonSaying("Cancel").click()
            awaitFrame()
            (host.querySelector("textarea") as HTMLTextAreaElement).value shouldBe "a"
        }

        test("a busy confirm stays on screen however often Escape is pressed") {
            var dismissals = 0
            val host =
                mounts.mount {
                    ConfirmDialog(
                        open = true,
                        title = "Delete?",
                        body = "It goes.",
                        confirmLabel = "Delete",
                        onConfirm = {},
                        onDismiss = { dismissals++ },
                        busy = true,
                    )
                }
            awaitFrame()
            val delete = host.buttonSaying("Delete")
            delete.focus()

            pressRealKeys("Escape", "Escape", "Escape")

            host.dialog().open shouldBe true
            document.activeElement shouldBe delete
            dismissals shouldBe 0
        }

        test("a dialog put back on screen keeps its field, the words in it, and focus") {
            var words by mutableStateOf("")
            val host =
                mounts.mount {
                    ModalDialog(open = true, title = "Rename", onDismiss = {}) {
                        Button(kind = ButtonKind.Secondary) { Text("Cancel") }
                        Field(label = "Name", value = words, onInput = { words = it })
                    }
                }
            awaitFrame()
            val field = host.querySelector("input") as HTMLInputElement
            field.focus()
            pressRealKeys("h", "i")

            pressRealKeys("Escape", "Escape")

            host.dialog().open shouldBe true
            document.activeElement shouldBe field
            field.value shouldBe "hi"
        }

        test("the caller is asked once for each Escape") {
            var asked = 0
            val host =
                mounts.mount {
                    ModalDialog(open = true, title = "Rename", onDismiss = { asked++ }) {
                        Field(label = "Name", value = "", onInput = {})
                    }
                }
            awaitFrame()
            (host.querySelector("input") as HTMLElement).focus()
            pressRealKey("a")

            pressRealKey("Escape")
            asked shouldBe 1
            pressRealKey("Escape")
            asked shouldBe 2
        }

        test("one Escape closes a dialog with nothing to lose, and focus returns to what opened it") {
            var open by mutableStateOf(false)
            val host =
                mounts.mount {
                    Button(kind = ButtonKind.Secondary, onClick = { open = true }) { Text("Open") }
                    ModalDialog(open = open, title = "Rename", onDismiss = { open = false }) {
                        Button(kind = ButtonKind.Secondary) { Text("Cancel") }
                    }
                }
            val opener = host.buttonSaying("Open")
            opener.focus()
            opener.click()
            awaitFrame()

            pressRealKey("Escape")

            host.querySelector("dialog").shouldBeNull()
            document.activeElement shouldBe opener
        }
    })
