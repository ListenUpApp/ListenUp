package com.calypsan.listenup.web.features.bookdetail

import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.bookdetail.CurrentChapter
import com.calypsan.listenup.client.presentation.bookdetail.FinishedSpan
import com.calypsan.listenup.client.presentation.bookdetail.PrimaryAction
import com.calypsan.listenup.client.presentation.bookdetail.ReadingStage
import com.calypsan.listenup.web.MountRegistry
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/**
 * The top of Book Detail (spec §2.9, §3.2.1): the Resume unit says where you are, the primary says what to do next
 * by reading stage, and Add to shelf is a visible button rather than a menu item.
 */
class BookDetailHeroTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        val inProgress =
            readyBook().copy(
                readingStage = ReadingStage.InProgress,
                primaryAction = PrimaryAction.Resume,
                progress = 0.11f,
                progressPercent = 11,
                currentChapter =
                    CurrentChapter(
                        index = 5,
                        number = 6,
                        title = "Bridge Four",
                        startMs = 0,
                        elapsedInChapterMs = 0,
                        chapterId = "c5",
                    ),
                timeRemainingMs = (40 * 60 + 31) * 60_000L,
            )

        fun rendered(
            state: BookDetailUiState.Ready,
            onAddToShelf: () -> Unit = {},
        ): HTMLElement =
            mounts.mount {
                testBookDetailPage(
                    state = state,
                    pickers = bookPickers(onShowShelfPicker = onAddToShelf),
                )
            }

        fun primary(root: HTMLElement) = root.querySelector(".bd-primary") as HTMLButtonElement

        test("in progress: the unit names the chapter and says percent and time left") {
            val root = rendered(inProgress)
            root.querySelector(".bd-unit-ch")!!.textContent shouldBe "Ch. 6 · Bridge Four"
            root.querySelector(".bd-unit-left")!!.textContent shouldBe "11% · 40h 31m left"
            root.querySelector(".bd-unit [role=progressbar]")!!.getAttribute("aria-valuenow") shouldBe "11"
        }

        test("the unit prints and announces the shared percent, never its own rounding of the fraction") {
            // 0.4%: rounding the fraction here would print 0%.
            val root = rendered(inProgress.copy(progress = 0.004f, progressPercent = 1))
            root.querySelector(".bd-unit-left")!!.textContent shouldBe "1% · 40h 31m left"
            root.querySelector(".bd-unit [role=progressbar]")!!.getAttribute("aria-valuenow") shouldBe "1"
        }

        test("in a book with parts the unit leads with the part") {
            val root =
                rendered(
                    inProgress.copy(currentChapter = inProgress.currentChapter?.copy(partTitle = "Part I")),
                )

            root.querySelector(".bd-unit-ch")!!.textContent shouldBe "Part I · Ch. 6 · Bridge Four"
        }

        test("in a chapter shown as its part's header the unit is its name alone") {
            val name = "Part One: The Harbour"
            val chapter = checkNotNull(inProgress.currentChapter)
            val root = rendered(inProgress.copy(currentChapter = chapter.copy(number = null, title = name)))
            root.querySelector(".bd-unit-ch")!!.textContent shouldBe name
        }

        test("in a track merged by hand the unit is the part and the track's own name") {
            val chapter = checkNotNull(inProgress.currentChapter)
            val merged = chapter.copy(number = null, title = "Dawn", partTitle = "The First Part")
            val root = rendered(inProgress.copy(currentChapter = merged))
            root.querySelector(".bd-unit-ch")!!.textContent shouldBe "The First Part · Dawn"
        }

        test("Resume is a button with no disabled attribute at all (N8)") {
            val root = rendered(inProgress)
            primary(root).textContent!! shouldContain "Resume"
            primary(root).hasAttribute("disabled") shouldBe false
        }

        test("finished says Listen again, still enabled, and shows the finished span instead of a bar") {
            val root =
                rendered(
                    inProgress.copy(
                        readingStage = ReadingStage.Finished,
                        primaryAction = PrimaryAction.ListenAgain,
                        finishedSpan = FinishedSpan(1_770_854_400_000L, 1_772_496_000_000L),
                    ),
                )
            primary(root).textContent!! shouldContain "Listen again"
            primary(root).hasAttribute("disabled") shouldBe false
            root.querySelector(".bd-unit [role=progressbar]") shouldBe null
            root.querySelector(".bd-unit-finished")!!.textContent!! shouldContain "Finished ·"
            root.querySelector(".bd-unit-finished")!!.textContent!! shouldContain " – "
        }

        test("finished with no recorded date still says Finished") {
            val root = rendered(inProgress.copy(readingStage = ReadingStage.Finished, primaryAction = PrimaryAction.ListenAgain))
            root.querySelector(".bd-unit-finished")!!.textContent shouldBe "Finished"
        }

        test("unavailable offline is the only disabled primary, and it says why instead of vanishing") {
            val root = rendered(inProgress.copy(primaryAction = PrimaryAction.UnavailableOffline, canPlay = false))
            primary(root).textContent!! shouldContain "Unavailable offline"
            primary(root).hasAttribute("disabled") shouldBe true
        }

        test("not started: Play, and no unit") {
            val root = rendered(readyBook())
            primary(root).textContent!! shouldContain "Play"
            root.querySelector(".bd-unit") shouldBe null
        }

        test("Add to shelf is a visible button, not a menu item") {
            var asked = false
            val root = rendered(inProgress, onAddToShelf = { asked = true })
            (root.querySelector(".bd-shelf") as HTMLButtonElement).click()
            asked shouldBe true
        }

        test("the subtitle shows under the title (b9)") {
            val root = rendered(inProgress.copy(subtitle = "Book One of the Stormlight Archive"))
            root.querySelector(".bd-subtitle")!!.textContent shouldBe "Book One of the Stormlight Archive"
        }

        test("the stats line reads length, year, abridgement and the chapter count") {
            val root = rendered(readyBook())
            root.querySelector(".bd-stats")!!.textContent!! shouldContain "· 2019 · Unabridged · 33 chapters"
        }

        test("a held book has no unit and no primary") {
            val root = rendered(inProgress.copy(isHeld = true, isAdmin = true, canPlay = false))
            root.querySelector(".bd-unit") shouldBe null
            root.querySelector(".bd-primary") shouldBe null
            root.querySelector(".bd-shelf") shouldBe null
        }
    })
