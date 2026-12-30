package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList

private fun HTMLElement.all(selector: String): List<HTMLElement> = querySelectorAll(selector).asList().filterIsInstance<HTMLElement>()

private fun HTMLElement.texts(selector: String): List<String> = all(selector).map { it.textContent.orEmpty() }

private fun HTMLElement.button(text: String): HTMLElement = all("button").single { it.textContent == text }

/** What a history page says in each of its states, and what each of its controls does. */
class HistoryPageTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        fun page(
            state: ListeningHistoryUiState,
            bookId: String? = null,
        ) = mounts.mount { TestHistoryPage(FakeHistory(state), bookId) }

        test("each day is a card with its total, newest first, and a past month has its name above it") {
            val host = page(readyHistory())

            host.texts("h2") shouldContainExactly
                [
                    "Today, 1 hour 2 minutes listened",
                    "Tuesday, December 15, 47 minutes listened",
                    "November 2026",
                    "Saturday, November 28, 1 hour 16 minutes listened",
                ]
            host.texts(".hl-tot") shouldContainExactly ["1h 2m", "47m", "1h 16m"]
        }

        test("a row says the book, how long, when and how, and from where to where") {
            val row = page(readyHistory([day("2026-12-15", [EVENING])])).all(".hl-row").single()

            row.querySelector(".hl-t")?.textContent shouldBe "The Long Orbit"
            row.querySelector(".hl-dur")?.textContent shouldBe "47m"
            row.querySelector(".hl-l")?.textContent shouldBe "9:41–10:38 PM · 1.5× · on iPad"
            row.querySelector(".hl-pos")?.textContent shouldBe "Ch\u00A012 · 4:02 → Ch\u00A014 · 0:31"
            row.getAttribute("aria-label") shouldBe "The Long Orbit, 9:41–10:38 PM, 47 minutes listened. Open details"
        }

        test("a row's times are told in the zone its day is counted in, not the browser's") {
            val state = readyHistory([day("2026-12-16", [EVENING])], timeZone = "Asia/Tokyo")

            page(state).texts(".hl-l") shouldContainExactly ["6:41–7:38 AM · 1.5× · on iPad"]
        }

        test("an imported sitting has a start and no end") {
            page(readyHistory()).texts(".hl-l").last() shouldBe "12:05 PM · Imported"
        }

        test("a removed book is a plain row: nothing to open, and no place to play from") {
            val gone = sitting("gone", book = HistoryBook.Removed("b-gone"))
            val host = page(readyHistory([day("2026-12-15", [gone])]))

            host.texts(".hl-t") shouldContainExactly ["A book no longer in your library"]
            host.all("button").shouldBeEmpty()
            host.all(".hl-pos").shouldBeEmpty()
        }

        test("brief plays are one line until it is pressed, and then a short row each") {
            val host = page(readyHistory())
            val toggle = host.button("2 brief plays")
            toggle.getAttribute("aria-expanded") shouldBe "false"
            host.all(".hl-small").shouldBeEmpty()

            toggle.click()
            awaitFrame()

            toggle.getAttribute("aria-expanded") shouldBe "true"
            host.texts(".hl-small") shouldContainExactly
                ["The Long Orbit8:58 PM · 14s", "The Glass Orchard5:50 PM · 21s"]
            host.all(".hl-small").first().closest("#${toggle.getAttribute("aria-controls")}") shouldBe
                host.querySelector(".hl-briefs")

            toggle.click()
            awaitFrame()
            host.all(".hl-small").shouldBeEmpty()
        }

        test("one book's page adds it up, and no row repeats the book") {
            val host = page(readyHistory([day("2026-12-15", [EVENING], [brief("b")])]), LONG_ORBIT.bookId)

            host.querySelector("h1")?.textContent shouldBe "Your listening"
            host.querySelector(".page-sub")?.textContent shouldBe "The Long Orbit · 1 sitting · 47m"
            host.texts(".sd-path li") shouldContainExactly ["Library", "The Long Orbit", "Your listening"]
            host.texts(".hl-t") shouldContainExactly ["9:41–10:38 PM"]
            host.texts(".hl-l") shouldContainExactly ["1.5× · on iPad"]
            host.all(".hl-row .cover").shouldBeEmpty()
        }

        test("the trail leads back: Home from the history, the library and the book from a book's") {
            val went = mutableListOf<String>()
            val all = mounts.mount { TestHistoryPage(onOpenHome = { went += "home" }) }
            val one =
                mounts.mount {
                    TestHistoryPage(
                        bookId = LONG_ORBIT.bookId,
                        onOpenLibrary = { went += "library" },
                        onOpenBook = { went += it },
                    )
                }

            all.all(".sd-path a").single().click()
            one.all(".sd-path a").forEach { it.click() }

            went shouldContainExactly ["home", "library", LONG_ORBIT.bookId]
        }

        test("loading says so to a screen reader, and draws the shape of a few days") {
            val host = page(ListeningHistoryUiState.Loading)

            host.querySelector("[role=status] .sr-only")?.textContent shouldBe "Loading your listening history"
            host.all(".hl-skel-h").size shouldBe 3
            host.querySelector("h1")?.textContent shouldBe "Listening history"
        }

        test("an empty history says where listening will show up, and leads to the library") {
            var went = false
            val host = mounts.mount { TestHistoryPage(FakeHistory(ListeningHistoryUiState.Empty), onOpenLibrary = { went = true }) }

            host.texts(".empty h2") shouldContainExactly ["Your listening shows up here, day by day."]
            host.button("Go to Library").click()
            went shouldBe true
        }

        test("a failed history offers to try again") {
            val history = FakeHistory(ListeningHistoryUiState.Error)
            val host = mounts.mount { TestHistoryPage(history) }

            host.texts(".empty h2") shouldContainExactly ["Couldn't load your listening history."]
            host.button("Try again").click()
            history.retries shouldBe 1
        }
    })
