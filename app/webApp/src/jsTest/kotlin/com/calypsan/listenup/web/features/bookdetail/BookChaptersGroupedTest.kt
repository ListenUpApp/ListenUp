package com.calypsan.listenup.web.features.bookdetail

import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReaderFace
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReadership
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.CurrentChapter
import com.calypsan.listenup.client.presentation.bookdetail.GroupedChapters
import com.calypsan.listenup.client.presentation.bookdetail.groupedChapters
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.browser.window
import org.w3c.dom.Element
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLTableCellElement
import org.w3c.dom.asList

private const val SPAN_MS = 600_000L

/**
 * A marked book on the web: a part is a heading above its chapters, and plays its opening chapter when that chapter
 * goes by its name. The fixtures
 * run the real outline here, in the browser: sharedLogic has no JS lane, and Kotlin/JS has already disagreed
 * with the JVM once about this feature.
 *
 * Credits, then Part I with its own "Part I" chapter and 1 to 6, then Part II with "Part II" and 7 to 9. The two named
 * chapters are their parts' headings, not rows.
 */
class BookChaptersGroupedTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        val book =
            ["Credits", "Part I", "1", "2", "3", "4", "5", "6", "Part II", "7", "8", "9"].mapIndexed { i, title ->
                Chapter(
                    id = "c$i",
                    title = title,
                    duration = SPAN_MS,
                    startTime = i * SPAN_MS,
                    partTitle = title.takeIf { it.startsWith("Part") },
                )
            }

        fun rowsOf(
            chapters: List<Chapter>,
            currentIndex: Int?,
        ) = chapters.mapIndexed { i, chapter ->
            ChapterUiModel(
                id = chapter.id,
                title = chapter.title,
                duration = "10:00",
                imageUrl = null,
                isCurrent = i == currentIndex,
                startMs = chapter.startTime,
                durationMs = chapter.duration,
            )
        }

        fun mount(
            currentIndex: Int? = 6,
            canPlay: Boolean = true,
            wide: Boolean = false,
            chapters: List<Chapter> = book,
            onPlay: (Long) -> Unit = {},
            you: ChapterReaderFace? = null,
            grouped: GroupedChapters? = chapters.groupedChapters(currentIndex),
        ): HTMLElement =
            mounts.mount {
                val rows = rowsOf(chapters, currentIndex)
                // The page's preview is the same five chapters the outline's window holds.
                val windowIds =
                    grouped
                        ?.previewRows
                        ?.filterIsInstance<ChapterOutlineRow.ChapterRow>()
                        ?.map { it.chapter.id }
                        .orEmpty()
                BookChaptersSection(
                    bookId = "42",
                    chapters = rows,
                    preview = rows.filter { it.id in windowIds },
                    canPlay = canPlay,
                    wide = wide,
                    onPlayFromChapter = onPlay,
                    onOpenChapterMap = {},
                    grouped = grouped,
                    readers =
                        ChapterReadership.None
                            .withYou(
                                currentIndex?.let { i ->
                                    CurrentChapter(
                                        index = i,
                                        number = ChapterNumbers.of(chapters).numberAt(i),
                                        title = chapters[i].title,
                                        startMs = chapters[i].startTime,
                                        elapsedInChapterMs = 0L,
                                        chapterId = chapters[i].id,
                                        you = you,
                                    )
                                },
                            ).asLookup(),
                )
            }

        fun chapterRow(
            root: HTMLElement,
            label: String,
        ) = root.querySelector("button[aria-label='Play from chapter $label']") as HTMLButtonElement?

        fun chapterRows(root: HTMLElement) =
            root.querySelectorAll("button[aria-label^='Play from chapter']").asList().map {
                (it as Element).getAttribute("aria-label").orEmpty().removePrefix("Play from chapter ")
            }

        fun dividers(root: HTMLElement) = root.querySelectorAll(".bd-part").asList().map { it as HTMLElement }

        fun divider(
            root: HTMLElement,
            title: String,
        ) = dividers(root).firstOrNull { it.querySelector(".bd-part-t")?.textContent?.trim() == title }

        suspend fun showAll(root: HTMLElement) {
            (root.querySelector(".bd-ch-all") as HTMLButtonElement).click()
            awaitFrame()
        }

        test("a flat book is not grouped in the browser either") {
            book.map { it.copy(partTitle = null) }.groupedChapters(currentIndex = 2).shouldBeNull()
        }

        test("a chapter named for its part is the heading, not a row, and the rows are numbered without it") {
            val root = mount(currentIndex = 6)
            root.querySelector(".bd-ch-count")?.textContent shouldBe "10"
            root.querySelector(".bd-ch-all")?.textContent shouldBe "Show all 10 chapters"
            showAll(root)

            chapterRows(root) shouldContainExactly
                ["1: Credits", "2: 1", "3: 2", "4: 3", "5: 4", "6: 5", "7: 6", "8: 7", "9: 8", "10: 9"]
        }

        test("a merged part is a heading with one button in it, which plays its own track") {
            for (wide in [false, true]) {
                var started: Long? = null
                val root = mount(currentIndex = 6, wide = wide, onPlay = { started = it })
                showAll(root)

                val part = divider(root, "Part II").shouldNotBeNull()
                part.tagName shouldBe "H3"
                val button = part.children.asList().single() as HTMLButtonElement
                button.getAttribute("aria-label") shouldBe "Play from Part II, 3 chapters, 40 minutes"
                (button.getBoundingClientRect().height >= 44.0) shouldBe true
                button.click()

                started shouldBe 8 * SPAN_MS
                mounts.disposeAll()
            }
        }

        test("a part whose first chapter has a name of its own is a heading and no control") {
            val plain = book.map { if (it.title == "Part II") it.copy(title = "Landfall") else it }
            val root = mount(currentIndex = 9, chapters = plain)
            showAll(root)

            val part = divider(root, "Part II").shouldNotBeNull()
            part.querySelector("button").shouldBeNull()
            part.getAttribute("aria-label") shouldBe "Part II, 4 chapters, 40 minutes"
            part.nextElementSibling?.getAttribute("aria-label") shouldBe "Play from chapter 8: Landfall"
        }

        test("the play mark stays on the line of the name's last word, however long the name") {
            val name = "Part II: Being a True and Particular Account of the Crossing, and of What Was Lost"
            val long = book.map { if (it.title == "Part II") it.copy(title = name, partTitle = name) else it }
            val root = mount(currentIndex = 6, chapters = long)
            root.style.width = "300px"

            val part = divider(root, name).shouldNotBeNull()
            val end = part.querySelector(".bd-part-end") as HTMLElement
            end.textContent shouldBe "Lost\u00A0"
            end.querySelectorAll("svg").length shouldBe 1
            end
                .asDynamic()
                .getClientRects()
                .length
                .unsafeCast<Int>() shouldBe 1
            val title = part.querySelector(".bd-part-t") as HTMLElement
            (title.scrollWidth <= title.clientWidth || title.clientWidth == 0) shouldBe true
        }

        test("a heading says how many chapters the part has and how long it runs, spelled out for a screen reader") {
            val root = mount(currentIndex = 6)
            showAll(root)

            val partOne = divider(root, "Part I").shouldNotBeNull()
            partOne.querySelector(".bd-part-sub")?.textContent shouldBe "6 chapters · 1h 10m"
            partOne.querySelector("button")?.getAttribute("aria-label") shouldBe
                "Play from Part I, 6 chapters, 1 hour 10 minutes"
        }

        test("a part that is only its merged track shows its length, never 0 chapters") {
            val last = book.map { if (it.title == "9") it.copy(title = "Afterword", partTitle = "Afterword") else it }
            val root = mount(currentIndex = 9, chapters = last)
            showAll(root)

            val part = divider(root, "Afterword").shouldNotBeNull()
            part.querySelector(".bd-part-sub")?.textContent shouldBe "10m"
            part.querySelector("button")?.getAttribute("aria-label") shouldBe "Play from Afterword, 10 minutes"
        }

        test("a closed list with one numbered chapter offers all chapters, without a count") {
            val short = book.filter { it.title in ["Credits", "Part I", "Part II"] }
            val rows = short.groupedChapters(currentIndex = null).shouldNotBeNull().rows
            val root =
                mount(currentIndex = null, chapters = short, grouped = GroupedChapters(rows, previewRows = rows.take(2)))

            root.querySelector(".bd-ch-all")?.textContent shouldBe "Show all chapters"
        }

        test("in a merged track your avatar sits on the heading, in the closed list too") {
            val me = ChapterReaderFace("me", "Mara Quill", isLive = false, isYou = true)
            for (wide in [false, true]) {
                val root = mount(currentIndex = 8, wide = wide, you = me)

                val button = divider(root, "Part II").shouldNotBeNull().querySelector("button").shouldNotBeNull()
                button.querySelectorAll(".bd-chr").length shouldBe 1
                root.querySelectorAll(".bd-chr").length shouldBe 1
                val sentence = root.querySelector("#${button.getAttribute("aria-describedby")}").shouldNotBeNull()
                sentence.closest(".bd-part").shouldBeNull()
                mounts.disposeAll()
            }
        }

        test("the collapsed window shows five numbered rows, with a heading wherever it crosses into a part") {
            val root = mount(currentIndex = 7)

            chapterRows(root) shouldContainExactly ["5: 4", "6: 5", "7: 6", "8: 7", "9: 8"]
            dividers(root).map { it.querySelector(".bd-part-t")?.textContent?.trim() } shouldContainExactly
                ["Part I", "Part II"]
        }

        test("a divider reads as a clear break: space above and a rule, except at the top of the card") {
            for (wide in [false, true]) {
                val root = mount(currentIndex = 7, wide = wide)
                val [first, second] = dividers(root)

                window.getComputedStyle(first).borderTopWidth shouldBe "0px"
                window.getComputedStyle(first).marginTop shouldBe "0px"
                window.getComputedStyle(second).borderTopWidth shouldBe "2px"
                window.getComputedStyle(second).marginTop shouldBe "28px"
                // The title is a heading, set apart from the rows' type.
                window.getComputedStyle(second.querySelector(".bd-part-t").shouldNotBeNull()).fontWeight shouldBe
                    "800"
                mounts.disposeAll()
            }
        }

        test("a row plays from its own chapter") {
            var started: Long? = null
            val root = mount(currentIndex = 6, onPlay = { started = it })

            chapterRow(root, "6: 5").shouldNotBeNull().click()

            started shouldBe 6 * SPAN_MS
        }

        test("a book that cannot play still lists every row, each disabled") {
            val root = mount(currentIndex = null, canPlay = false)
            showAll(root)

            chapterRow(root, "8: 7").shouldNotBeNull().hasAttribute("disabled") shouldBe true
            val part = divider(root, "Part II").shouldNotBeNull()
            part.querySelector("button").shouldNotBeNull().hasAttribute("disabled") shouldBe true
        }

        test("an omnibus heads its parts with the book, a level above them, and numbers each book from 1") {
            val omnibus = book.mapIndexed { i, chapter -> if (i == 1) chapter.copy(bookTitle = "Book One") else chapter }
            var started: Long? = null
            val root = mount(currentIndex = 6, chapters = omnibus, onPlay = { started = it })
            showAll(root)

            val header = root.querySelector(".bd-book").shouldNotBeNull()
            header.tagName shouldBe "H3"
            header.textContent shouldBe "Book One"
            header.querySelector("button").shouldBeNull()
            divider(root, "Part I").shouldNotBeNull().tagName shouldBe "H4"
            // Numbering starts again at the book; the row still plays its own chapter, not the number's.
            chapterRow(root, "1: 1").shouldNotBeNull().click()
            started shouldBe 2 * SPAN_MS
        }

        test("a wide page keeps its table, with each divider spanning every column") {
            val root = mount(currentIndex = 6, wide = true)
            showAll(root)

            root.querySelectorAll(".bd-ch-table").length shouldBe 1
            val cell = divider(root, "Part II").shouldNotBeNull().closest("td") as HTMLTableCellElement
            cell.colSpan shouldBe 4
            chapterRow(root, "8: 7").shouldNotBeNull().closest("tr") shouldBe
                cell.closest("tr")?.nextElementSibling
        }

        test("on a wide page the columns line up on both sides of a divider") {
            val root = mount(currentIndex = 6, wide = true)
            showAll(root)

            val starts =
                root
                    .querySelectorAll(".bd-ch-table tbody tr:not(.bd-part-tr) td:nth-child(3)")
                    .asList()
                    .map { (it as HTMLElement).getBoundingClientRect().left }
            starts.size shouldBe book.size - 2
            starts.distinct().size shouldBe 1
        }

        test("the chapter map counts as the list does: a merged track has no number, and is still its own place") {
            val picked = mutableListOf<Set<Int>>()
            val root =
                mounts.mount {
                    ChaptersPane(
                        chapters = rowsOf(book, currentIndex = null).toWebChapters(book.groupedChapters(currentIndex = null)),
                        selection = [],
                        onSelectionChange = { picked += it },
                    )
                }

            val segments = root.querySelectorAll(".chmap button").asList().map { it as HTMLButtonElement }
            segments.take(3).map { it.getAttribute("aria-label") } shouldContainExactly
                ["Chapter 1: Credits · 10:00", "Part I · 10:00", "Chapter 2: 1 · 10:00"]
            segments[1].click()
            picked shouldContainExactly [setOf(2)]
            root.querySelectorAll("input[aria-label='Select Part I']").length shouldBe 1
        }
    })
