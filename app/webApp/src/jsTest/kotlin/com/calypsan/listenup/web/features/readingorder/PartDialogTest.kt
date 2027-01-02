package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.presentation.readingorder.PartPlayOffer
import com.calypsan.listenup.client.presentation.readingorder.PartSheetUiState
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.web.mountAt
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList

/** A story opened from its row on the series page: what it says, plays and marks. */
class PartDialogTest :
    FunSpec({
        fun HTMLElement.all(selector: String): List<HTMLElement> = querySelectorAll(selector).asList().map { it as HTMLElement }

        /** The series page with the ferryman's story opened from its row. */
        suspend fun opened(
            part: FakePartDialog = FakePartDialog(),
            starter: FakePartStarter = FakePartStarter(),
            check: suspend OpenedPart.() -> Unit,
        ) {
            val [host, router, composition] =
                mountAt(
                    "/series/s-lantern",
                    openSeriesDetail = fixedSeriesDetail(LanternCoast.seriesPage()),
                    openPartStarter = starter.open,
                    openPartDialog = part.open,
                )
            try {
                awaitFrame()
                val row = host.all("ol.sd-books .sd-book")[1]
                row.focus()
                row.click()
                repeat(2) { awaitFrame() }
                OpenedPart(host, row, part, starter).check()
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("a story's row opens it, saying what it is and how far it was heard") {
            opened {
                part.calls shouldContainExactly ["open:e-bell"]
                dialog().querySelector("h2")?.textContent shouldBe "Part of a book"
                dialog().querySelector(".part-t")?.textContent shouldBe "The Ferryman’s Bell"
                dialog().querySelector(".part-m [aria-hidden]")?.textContent shouldBe "from Lanterns at Low Tide · Ch\u00A01–3"
                dialog().querySelector(".part-m .sr-only")?.textContent shouldBe "from Lanterns at Low Tide, chapters 1 to 3"
                status() shouldBe "39% · 1h 2m left"
                buttons() shouldContainExactly ["Continue", "Open Lanterns at Low Tide", "Mark as finished"]
                document.activeElement shouldBe button("Continue")
            }
        }

        test("Continue plays the story and gives focus back to its row") {
            opened {
                button("Continue").click()
                awaitFrame()

                starter.calls shouldContainExactly ["play:e-bell"]
                document.querySelector("dialog.part-dlg") shouldBe null
                document.activeElement shouldBe row
                part.calls.last() shouldBe "close"
            }
        }

        test("a finished story that was begun again can also start over") {
            val again =
                LanternCoast.part().copy(play = PartPlayOffer.ContinueOrStartOver, finishedAtMs = FINISHED_LONG_AGO)
            opened(FakePartDialog(again)) {
                buttons().take(2) shouldContainExactly ["Continue", "Start over"]
                button("Start over").click()
                awaitFrame()
                starter.calls shouldContainExactly ["startOver:e-bell"]
            }
        }

        test("one press marks it as finished in place, and Undo puts back where it was") {
            opened {
                val mark = button("Mark as finished")
                mark.focus()
                mark.click()
                repeat(2) { awaitFrame() }

                status() shouldStartWith "Finished · "
                buttons() shouldContainExactly
                    ["Listen again", "Open Lanterns at Low Tide", "Mark as not finished", "Undo"]
                document.activeElement shouldBe mark

                button("Undo").click()
                repeat(2) { awaitFrame() }
                status() shouldBe "39% · 1h 2m left"
                buttons() shouldNotContain "Undo"
                document.activeElement shouldBe button("Mark as finished")
                part.calls shouldContainExactly ["open:e-bell", "mark:true"]
            }
        }

        test("a story not begun says how long it is, and one finished with its book isn't marked here") {
            opened(FakePartDialog(LanternCoast.part().copy(progress = null, play = PartPlayOffer.Play))) {
                status() shouldBe "Not started · 1h 41m"
                buttons().first() shouldBe "Play"
            }
            val withBook =
                LanternCoast.part().copy(
                    progress = EntryProgressUi.Finished,
                    finishedAtMs = FINISHED_LONG_AGO,
                    isFinishedWithBook = true,
                    play = PartPlayOffer.ListenAgain,
                )
            opened(FakePartDialog(withBook)) {
                status() shouldBe "Finished with Lanterns at Low Tide"
                buttons() shouldContainExactly ["Listen again", "Open Lanterns at Low Tide"]
            }
        }

        test("the way to the whole book is its page") {
            opened {
                buttons() shouldContain "Open Lanterns at Low Tide"
                button("Open Lanterns at Low Tide").click()
                awaitFrame()
                window.location.pathname shouldBe "/book/lc2"
            }
        }

        test("it closes when the story leaves its order") {
            opened {
                part.state.value = PartSheetUiState.Gone
                repeat(2) { awaitFrame() }
                document.querySelectorAll("dialog.part-dlg").asList().shouldBeEmpty()
            }
        }
    })

private class OpenedPart(
    val host: HTMLElement,
    val row: HTMLElement,
    val part: FakePartDialog,
    val starter: FakePartStarter,
) {
    fun dialog(): HTMLElement = host.querySelector("dialog.part-dlg") as HTMLElement

    fun status(): String = dialog().querySelector("[role=status]")?.textContent.orEmpty()

    fun buttons(): List<String> = acts().map { it.textContent.orEmpty() }

    fun button(text: String): HTMLElement = acts().first { it.textContent == text }

    private fun acts() = dialog().querySelectorAll(".part-acts button").asList().map { it as HTMLElement }
}

/** 2 March 2020. */
private const val FINISHED_LONG_AGO = 1_583_150_400_000L
