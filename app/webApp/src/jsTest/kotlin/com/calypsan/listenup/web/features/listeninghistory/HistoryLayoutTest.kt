package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.MIN_TARGET_PX
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.Pointer
import com.calypsan.listenup.web.SMALL_PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.clippedIn
import com.calypsan.listenup.web.contentOverflow
import com.calypsan.listenup.web.features.bookdetail.readyBook
import com.calypsan.listenup.web.features.bookdetail.testBookDetailPage
import com.calypsan.listenup.web.features.home.HomePage
import com.calypsan.listenup.web.features.home.homeActions
import com.calypsan.listenup.web.features.home.readyHome
import com.calypsan.listenup.web.features.home.weekStats
import com.calypsan.listenup.web.pastTheEdge
import com.calypsan.listenup.web.zoomTextTo200
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

private const val DESKTOP = 1280

/** The rows with the most to say: a long title, two devices, a book that has gone, and brief plays. */
private fun crowdedHistory(): FakeHistory {
    val long = book("b-long", "The Extraordinarily Uninterrupted Correspondence of Bartholomew Featherstonehaugh")
    val crowded = sitting("crowded", book = long, speed = 1.25f, devices = ["Living room speaker", "Pixel 9 Pro XL"])
    val gone = sitting("gone", book = HistoryBook.Removed("b-gone"))
    val brief = [brief("b1", long), brief("b2", HistoryBook.Removed("b-gone"))]
    return FakeHistory(readyHistory([day("2025-12-15", [crowded, gone], brief)]))
}

/** The history and the ways to it, at 200% text, on the narrowest phone, and under a finger. */
class HistoryLayoutTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        suspend fun ViewportFrame.shouldFit() {
            repeat(3) { awaitFrame() }
            withClue(pastTheEdge().joinToString("\n")) { contentOverflow() shouldBe 0 }
        }

        val pages: Map<String, @Composable () -> Unit> =
            mapOf(
                "the history" to { TestHistoryPage(crowdedHistory()) },
                "a book's history" to { TestHistoryPage(crowdedHistory(), bookId = "b-long") },
                "Home" to { HomePage(readyHome(), weekStats(), homeActions(), isWide = false) },
                "a book's page" to {
                    testBookDetailPage(readyBook(), listening = ListeningTotals(sittings = 1_400, listenedMs = 999_000_000))
                },
            )

        pages.forEach { [name, content] ->
            test("$name fits the narrowest phone, at normal and at 200% text") {
                val frame = frames.mount(SMALL_PHONE) { InShell(content) }
                frame.findAll(".hl-brief").forEach { it.click() }
                frame.shouldFit()
                frame.zoomTextTo200()
                frame.shouldFit()
            }
        }

        test("the open sheet fits the narrowest phone at 200% text, and clips nothing") {
            val history = crowdedHistory()
            history.openSitting("crowded")
            val frame = frames.mount(SMALL_PHONE) { InShell { TestHistoryPage(history) } }
            frame.zoomTextTo200()
            frame.shouldFit()
            val sheet = frame.find("dialog")

            (sheet.scrollWidth <= sheet.clientWidth) shouldBe true
            frame.clippedIn("dialog").shouldBeEmpty()
        }

        test("the open column fits beside the list at 200% text, and clips nothing") {
            val history = crowdedHistory()
            history.openSitting("crowded")
            val frame = frames.mount(DESKTOP) { InShell { TestHistoryPage(history) } }
            frame.zoomTextTo200()
            frame.shouldFit()
            val column = frame.find(".hl-side")

            (column.scrollWidth <= column.clientWidth) shouldBe true
            frame.clippedIn(".hl-days").shouldBeEmpty()
        }

        test("under a finger every control takes a tap 44px across") {
            val history = FakeHistory()
            history.openSitting("evening")
            val frame = frames.mount(PHONE, height = 844, pointer = Pointer.Touch) { InShell { TestHistoryPage(history) } }
            repeat(3) { awaitFrame() }

            val small =
                frame
                    .findAll("dialog button")
                    .filterNot { frame.takesTapsWithin(it, reach = MIN_TARGET_PX / 2 - 1) }
                    .map { it.getAttribute("aria-label") ?: it.textContent }
            small.shouldBeEmpty()

            history.closeSitting()
            awaitUntil("the sheet to close") { frame.findAll("dialog").isEmpty() }
            frame
                .findAll(".hl-days button, .sd-path a")
                .filterNot { frame.rect(it).height >= MIN_TARGET_PX }
                .map { it.textContent }
                .shouldBeEmpty()
        }
    })
