package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.design.ToastHost
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.features.nowplaying.UndoableJump
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.web.features.seriesdetail.testSeriesDetailPage
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Routes
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import org.jetbrains.compose.web.dom.Div
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList

/** The stories of a reading order as entries of it: in the editor, and on the series page, which plays them. */
class StoryRowsTest :
    FunSpec({
        val frames = ViewportFrames()
        val mounts = MountRegistry()
        afterTest {
            frames.disposeAll()
            mounts.disposeAll()
        }

        fun HTMLElement.all(selector: String): List<HTMLElement> = querySelectorAll(selector).asList().map { it as HTMLElement }

        fun HTMLElement.texts(selector: String) = all(selector).map { it.textContent.orEmpty().trim() }

        fun HTMLElement.bell(): HTMLElement = all("ol.sd-books .sd-book")[1]

        // --- the editor ---

        test("a story in the editor goes by its own name, over its book and chapters") {
            frames.onEditor(storyEditor()) {
                findAll(".ro-row .ro-t").map { it.textContent } shouldContainExactly
                    ["The Harbour Wall", "The Ferryman’s Bell", "Lanterns at Low Tide", "Breakwater"]
                findAll(".ro-row .ro-s")[1].textContent shouldBe "from Lanterns at Low Tide · Ch\u00A01–3"
            }
        }

        test("a story whose chapters changed says so, and choosing again opens its chapters") {
            val lost = LanternCoast.bell.let { it.copy(part = it.part?.copy(hasLostChapters = true)) }
            val editor = FakeOrderEditor(LanternCoast.editor([lost]), LanternCoast.books())
            val asked = mutableListOf<PartChooserEvent>()
            editor.onChooserEvent = { asked += it }
            frames.onEditor(editor) {
                val again = find(".ro-again")
                again.textContent shouldBe "Chapters changed. Choose again"
                click(again)
                asked shouldContainExactly [PartChooserEvent.OpenForRow("e-bell")]
            }
        }

        test("a story whose chapters are still there says nothing of it") {
            frames.onEditor(storyEditor()) { findAll(".ro-again").shouldBeEmpty() }
        }

        // --- its words ---

        test("the line under an entry says where it is from") {
            val bell = LanternCoast.bell

            entryLine(bell) shouldBe "from Lanterns at Low Tide · Ch\u00A01–3"
            entryLine(bell.copy(note = EntryNote.PartOfTheBook)) shouldBe "Part of the book · Ch\u00A01–3"
            entryLine(bell.copy(part = bell.part?.copy(chapters = null))) shouldBe "from Lanterns at Low Tide"
            entryLine(bell.copy(part = null, note = EntryNote.OtherSeries("Tidewrack", "4"))) shouldBe "Tidewrack · Book 4"
            entryLine(bell.copy(part = null, note = EntryNote.OtherSeries("Tidewrack", null))) shouldBe "Tidewrack"
            entryLine(bell.copy(part = null, note = EntryNote.OutsideThisSeries)) shouldBe "Outside this series"
        }

        test("one chapter is read out as one, and a finished story as finished") {
            val single = LanternCoast.bell.let { it.copy(part = it.part?.copy(chapters = ShownChapters(3, 3))) }

            spokenEntry(single, EntryProgressUi.Finished, isNext = true) shouldBe
                "2. The Ferryman’s Bell, from Lanterns at Low Tide, chapter 3. Finished."
            spokenEntry(single, progress = null, isNext = true) shouldBe
                "2. The Ferryman’s Bell, from Lanterns at Low Tide, chapter 3. Up next."
        }

        // --- the series page ---

        test("the series page lists a story with its own progress, not its book's") {
            val root = mounts.mount { testSeriesDetailPage(LanternCoast.seriesPage()) }

            root.bell().texts(".sd-book-t") shouldBe ["The Ferryman’s Bell"]
            root.bell().texts(".sd-book-sub") shouldBe ["from Lanterns at Low Tide · Ch\u00A01–3 · 39%"]
            root.texts("ol.sd-books .sd-book-sub")[2] shouldBe "Lantern Coast · Book 2"
            root.all("ol.sd-books [role=progressbar]").size shouldBe 1
        }

        test("a story's row is read out in whole phrases") {
            val root = mounts.mount { testSeriesDetailPage(LanternCoast.seriesPage()) }

            root.bell().getAttribute("aria-label") shouldBe
                "2. The Ferryman’s Bell, from Lanterns at Low Tide, chapters 1 to 3. 39 percent. Up next."
            root.all("ol.sd-books .sd-book").first().hasAttribute("aria-label") shouldBe false
        }

        test("a story heard to its end is marked finished on its own") {
            val root = mounts.mount { testSeriesDetailPage(LanternCoast.seriesPage(EntryProgressUi.Finished)) }

            root.bell().texts(".sd-done") shouldBe ["Finished"]
            root.all("ol.sd-books .sd-done").size shouldBe 2
        }

        test("Continue plays the story, its row opens it, and a book's row opens the book") {
            val played = mutableListOf<String>()
            val opened = mutableListOf<String>()
            val root =
                mounts.mount {
                    testSeriesDetailPage(
                        LanternCoast.seriesPage(),
                        onPlayBook = { played += "book:$it" },
                        onPlayPart = { played += "part:$it" },
                        onOpenPart = { opened += "part:${it.entryId}" },
                        onOpenBook = { opened += "book:$it" },
                    )
                }

            root.texts(".sd-actions button") shouldBe ["Continue The Ferryman’s Bell"]
            root.texts(".sd-resume-where") shouldBe ["Slowly, by lamplight · 2 of 4"]
            root.all(".sd-actions button").single().click()
            root.bell().click()
            root.all("ol.sd-books .sd-book").last().click()

            played shouldContainExactly ["part:e-bell"]
            opened shouldContainExactly ["part:e-bell", "book:lc3"]
        }

        test("playing a story says which place it left, and Undo still works on another page") {
            val starter = FakePartStarter()
            val queue = ToastQueue()
            var undone = 0
            val [host, router, composition] =
                mountAt(
                    "/series/s-lantern",
                    openSeriesDetail = fixedSeriesDetail(LanternCoast.seriesPage()),
                    openPartStarter = starter.open,
                    onActionToast = queue::showAction,
                )
            val toasts = mounts.mount { Div { ToastHost(queue) } }
            try {
                awaitFrame()
                host.all(".sd-actions button").single().click()
                starter.calls shouldContainExactly ["play:e-bell"]

                val words = "Playing The Ferryman’s Bell. You were at Ch\u00A05 · 12:40"
                val _ =
                    starter.jumps.trySend(
                        UndoableJump(words, { true }, { true }, { awaitCancellation() }, letGo = {}, undo = { undone++ }),
                    )
                repeat(2) { awaitFrame() }
                queue.messages.map { it.text } shouldContainExactly [words]

                router.navigate(Routes.home)
                awaitFrame()
                toasts.all("button").first { it.textContent == "Undo" }.click()
                awaitFrame()

                undone shouldBe 1
                queue.messages.shouldBeEmpty()
            } finally {
                composition.dispose()
                router.dispose()
            }
        }
    })
