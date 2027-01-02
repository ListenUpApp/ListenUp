package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.MIN_TARGET_PX
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.KeyboardEventInit

private const val DESKTOP = 1280
private const val DESKTOP_HEIGHT = 900

private fun ViewportFrame.texts(selector: String): List<String> = findAll(selector).map { it.textContent.orEmpty() }

private fun ViewportFrame.row(title: String): HTMLElement =
    findAll("button.hl-row").first { it.querySelector(".hl-t")?.textContent == title }

private fun ViewportFrame.button(text: String): HTMLElement = findAll("button").single { it.textContent == text }

private val ViewportFrame.focused get() = host.ownerDocument?.activeElement

private fun HTMLElement.pressEscape() {
    val _ = dispatchEvent(KeyboardEvent("keydown", KeyboardEventInit(key = "Escape", bubbles = true, cancelable = true)))
}

/** An open sitting: what it says and plays, beside the list on a wide screen and over it on a phone. */
class SittingDetailTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        fun desktop(
            history: FakeHistory = FakeHistory(readyHistory()),
            bookId: String? = null,
            onOpenBookHistory: (String) -> Unit = {},
        ) = frames.mount(DESKTOP, DESKTOP_HEIGHT) {
            InShell { TestHistoryPage(history, bookId, onOpenBookHistory = onOpenBookHistory) }
        }

        /** Once it knows it is narrow: a frame's page starts from the runner's own window, which is wide. */
        suspend fun phone(history: FakeHistory): ViewportFrame {
            val frame = frames.mount(PHONE, height = 844) { InShell { TestHistoryPage(history) } }
            awaitUntil("rows that open a sheet") { frame.findAll(".hl-row[aria-haspopup]").isNotEmpty() }
            return frame
        }

        test("a sitting says when and how it was heard, and every place in it") {
            val history = FakeHistory()
            history.openSitting("evening")
            val frame = desktop(history)
            awaitFrame()

            frame.texts(".hl-book h2") shouldContainExactly ["The Long Orbit"]
            frame.texts(".hl-book p") shouldContainExactly ["Jess Moore"]
            frame.texts(".hl-sum p") shouldContainExactly ["Tuesday · 9:41–10:38 PM · 47m listened · 1.5×", "On iPad"]
            frame.texts(".hl-tl-k") shouldContainExactly
                ["Started here", "Paused 6 min", "Skipped to Ch\u00A013 · 0:00", "Stopped here"]
            frame.texts(".hl-tl .hl-pos") shouldContainExactly
                [
                    "Ch\u00A012 · 4:02 · 9:41 PM",
                    "Ch\u00A012 · 31:02 · 9:59 PM",
                    "from Ch\u00A012 · 35:32 · 10:08 PM",
                    "Ch\u00A014 · 0:31 · 10:38 PM",
                ]
        }

        test("every place plays, and so do where you stopped and where you started") {
            val history = FakeHistory()
            history.openSitting("evening")
            val frame = desktop(history)
            awaitFrame()

            frame.findAll(".hl-tl button").forEach { it.click() }
            frame.button("Play from where you stopped").click()
            frame.button("Play from where you started").click()

            history.played.map(HistoryWords::place) shouldContainExactly
                [
                    "Ch\u00A012 · 4:02",
                    "Ch\u00A012 · 31:02",
                    "Ch\u00A013 · 0:00",
                    "Ch\u00A014 · 0:31",
                    "Ch\u00A014 · 0:31",
                    "Ch\u00A012 · 4:02",
                ]
            withClue("on a wide screen the column stays open after a play") { frame.findAll(".hl-side").size shouldBe 1 }
        }

        test("a held book says why it can't be played, and offers no play button") {
            val held = sitting("held", book = book("b-held", "Winter Signal", isHeld = true))
            val history = FakeHistory(readyHistory([day("2026-12-15", [held])]))
            history.openSitting("held")
            val frame = desktop(history)
            awaitFrame()

            frame.texts(".hl-note") shouldContainExactly ["This book is waiting for an admin's review, so it can't be played."]
            frame.findAll(".hl-side .btn").shouldBeEmpty()
            frame.findAll(".hl-tl li").size shouldBe 4
        }

        test("the sitting leads to all listening for its book, except where it already is") {
            val asked = mutableListOf<String>()
            val history = FakeHistory()
            history.openSitting("evening")
            val everything = desktop(history, onOpenBookHistory = { asked += it })
            awaitFrame()
            everything.button("All listening for this book").click()
            asked shouldContainExactly [LONG_ORBIT.bookId]

            val oneBook = desktop(history, bookId = LONG_ORBIT.bookId)
            awaitFrame()
            oneBook.findAll(".hl-actions .lnk").shouldBeEmpty()
        }

        test("wide: a press opens the sitting beside the list, marks its row, and moves focus into it") {
            val frame = desktop()
            awaitFrame()
            val row = frame.row("The Salt Road")
            row.getAttribute("aria-expanded") shouldBe "false"
            row.focus()

            row.click()
            awaitFrame()

            row.getAttribute("aria-expanded") shouldBe "true"
            row.classList.contains("on") shouldBe true
            val column = frame.find("#${row.getAttribute("aria-controls")}")
            column.getAttribute("aria-label") shouldBe "Sitting details"
            frame.focused shouldBe column.querySelector("h2")
            withClue("beside the list, not under it") {
                (frame.rect(column).left > frame.rect(frame.find(".hl-days")).right) shouldBe true
            }
        }

        test("wide: Escape closes the column and gives focus back to the row, and so does the row itself") {
            val frame = desktop()
            awaitFrame()
            val row = frame.row("The Salt Road")
            row.focus()
            row.click()
            awaitFrame()

            frame.find(".hl-side h2").pressEscape()
            awaitFrame()
            frame.findAll(".hl-side").shouldBeEmpty()
            frame.focused shouldBe row

            row.click()
            awaitFrame()
            row.click()
            awaitFrame()
            frame.findAll(".hl-side").shouldBeEmpty()
        }

        test("wide: a sitting that sync redraws takes no focus") {
            val history = FakeHistory()
            val frame = desktop(history)
            awaitFrame()
            val row = frame.row("The Salt Road")
            row.focus()

            history.openSitting("evening")
            awaitFrame()

            frame.focused shouldBe row
        }

        test("phone: a press opens a sheet named for the book, with focus on its heading") {
            val frame = phone(FakeHistory())
            awaitFrame()
            val row = frame.row("The Salt Road")
            row.focus()
            row.click()
            awaitFrame()

            frame.find("dialog.panel-sheet").getAttribute("aria-label") shouldBe "The Salt Road"
            withClue("not the handle, which would say \"Close\" before anything else") {
                frame.focused shouldBe frame.find("dialog h2")
            }
            frame.findAll(".hl-side").shouldBeEmpty()
        }

        test("phone: playing closes the sheet, and focus returns to the row") {
            val history = FakeHistory()
            val frame = phone(history)
            awaitFrame()
            val row = frame.row("The Salt Road")
            row.focus()
            row.click()
            awaitFrame()

            frame.button("Play from where you stopped").click()
            awaitUntil("the sheet to close") { frame.findAll("dialog").isEmpty() }

            history.played.map(HistoryWords::place) shouldContainExactly ["Ch\u00A015 · 14:20"]
            awaitUntil("focus to return to the row") { frame.focused == row }
        }

        test("phone: the sheet's handle closes it, and is big enough for a finger") {
            val history = FakeHistory()
            history.openSitting("evening")
            val frame = phone(history)
            awaitFrame()
            val handle = frame.find(".hl-grab")

            handle.getAttribute("aria-label") shouldBe "Close"
            (frame.rect(handle).height >= MIN_TARGET_PX) shouldBe true
            handle.click()
            awaitUntil("the sheet to close") { frame.findAll("dialog").isEmpty() }
        }
    })
