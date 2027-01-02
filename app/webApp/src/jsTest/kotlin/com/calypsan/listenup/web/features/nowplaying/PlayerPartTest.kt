package com.calypsan.listenup.web.features.nowplaying

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartLeft
import com.calypsan.listenup.client.presentation.player.PartListened
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.design.WebAppSurface
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Routes
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import kotlinx.datetime.TimeZone
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList

private const val WIDE = 1280

/** The player while a reading order plays a part of a book: it goes by the part, and the book is where it is from. */
class PlayerPartTest :
    FunSpec({
        val mounts = MountRegistry()
        val frames = ViewportFrames()
        afterTest {
            mounts.disposeAll()
            frames.disposeAll()
        }

        fun page(
            width: Int = WIDE,
            state: PlayerUiState.Loaded = WinterTales.book(),
            playingPart: PlayingPartUiState = PlayingPartUiState.Playing(WinterTales.part()),
            actions: NowPlayingActions = nowPlayingActions(),
        ): ViewportFrame =
            frames.mount(width = width) {
                NowPlayingPage(
                    state = state,
                    progress = WinterTales.progress(),
                    actions = actions,
                    playingPart = playingPart,
                )
            }

        fun ViewportFrame.shownText(selector: String): List<String> =
            findAll(selector).filter { isShown(it) }.map { it.textContent.orEmpty() }

        fun ViewportFrame.rows(): List<String?> = findAll(".np-row").map { it.getAttribute("data-n") }

        fun HTMLElement.button(label: String): HTMLElement =
            querySelectorAll("button").asList().map { it as HTMLElement }.first { it.textContent == label }

        test("the page goes by the part's name, and says which chapters of which book it is") {
            val page = page()

            page.find(".np-title-t").textContent shouldBe "The Ferry"
            page.find(".np-title a").getAttribute("aria-label") shouldBe "The Ferry. Go to book: Winter Tales"
            page.find(".np-title a").getAttribute("href") shouldBe "/book/winter"
            page.shownText(".np-series [aria-hidden]") shouldBe ["from Winter Tales · Ch\u00A04–6"]
            page.find(".np-series .sr-only").textContent shouldBe "from Winter Tales, chapters 4 to 6"
            page.shownText(".np-part-note").shouldBeEmpty()
        }

        test("a part with the book's name says it is a part of it") {
            val named = WinterTales.part(name = WinterTales.TITLE)
            page(playingPart = PlayingPartUiState.Playing(named)).shownText(".np-series [aria-hidden]") shouldBe
                ["Part of the book · Ch\u00A04–6"]
        }

        test("the card under it counts down the part, not the book") {
            val page = page()

            page.find(".np-ch").textContent shouldBe "Night 5"
            page.shownText(".np-part-left") shouldBe ["15m left in this part"]
            page.find(".np-bookbar").getAttribute("aria-label") shouldBe "Progress in this part 50 percent"
            page.find(".np-bookbar-fill").getAttribute("style").orEmpty() shouldContain "50%"
        }

        test("on a phone the book is under the name, and what is left is between the chapter's times") {
            val page = page(width = PHONE)

            page.shownText(".np-part-note") shouldBe ["from Winter Tales"]
            page.shownText(".np-part-left") shouldBe ["15m left in this part"]
            val note = page.rect(page.find(".np-part-note"))
            (page.rect(page.find(".np-title")).bottom <= note.top) shouldBe true
            (note.bottom <= page.rect(page.find(".np-mob.np-ch-title")).top) shouldBe true
        }

        test("the chapter list keeps to the part, and one button shows the whole book and the part again") {
            val picked = mutableListOf<Int>()
            val page = page(actions = nowPlayingActions(onSeekToChapter = { picked += it }))
            page.rows() shouldBe ["4", "5", "6"]
            page.find(".np-listsum").textContent shouldBe "3 chapters · 30m"
            page.find(".np-row.on").getAttribute("data-n") shouldBe "5"
            page.findAll(".np-row")[2].click()
            picked shouldBe [5]

            val button = page.find(".np-all-ch")
            button.textContent shouldBe "Show all chapters"
            button.click()
            awaitFrame()
            page.rows().size shouldBe 12
            page.find(".np-listsum").textContent shouldBe "12 chapters · 2h 0m"
            page.find(".np-all-ch").textContent shouldBe "Show only this part"
            (page.find(".np-all-ch") === button) shouldBe true

            button.click()
            awaitFrame()
            page.rows() shouldBe ["4", "5", "6"]
        }

        test("the whole book's list says that a chapter outside the part leaves it") {
            [
                true to "This leaves The Ferry. You can go back to it from the player.",
                false to "This leaves The Ferry.",
            ].forEach { [canComeBack, note] ->
                val page = page(playingPart = PlayingPartUiState.Playing(WinterTales.part(), canComeBack = canComeBack))
                page.shownText(".np-leaves").shouldBeEmpty()
                page.find(".np-all-ch").click()
                awaitFrame()
                // Over the chapters before the part and those after it, and the part's own under its name.
                page.shownText(".np-leaves") shouldBe [note, note]
                page.shownText(".np-rows > li:nth-child(1) .np-leaves") shouldBe [note]
                page.shownText(".np-rows > li:nth-child(4) .np-its-chapters") shouldBe ["The Ferry"]
                page.shownText(".np-rows > li:nth-child(7) .np-leaves") shouldBe [note]
                page.findAll(".np-row").map { it.getAttribute("aria-label").orEmpty() }.let { labels ->
                    labels[0] shouldBe "Play from chapter 1: Night 1, 10:00. Leaves The Ferry."
                    labels.count { it.endsWith("Leaves The Ferry.") } shouldBe 9
                    labels[3] shouldBe "Play from chapter 4: Night 4, 10:00"
                }
            }
        }

        test("a part that has ended is not left by choosing a chapter") {
            val page = page(playingPart = PlayingPartUiState.Ended(WinterTales.ended()))
            page.find(".np-all-ch").click()
            awaitFrame()
            page.rows().size shouldBe 12
            page.shownText(".np-leaves").shouldBeEmpty()
            page.findAll(".np-row").none { it.getAttribute("aria-label").orEmpty().contains("Leaves") } shouldBe true
        }

        test("once a part has ended, no chapter in the list plays") {
            val ended = PlayingPartUiState.Ended(WinterTales.ended())
            val page = page(state = WinterTales.book(chapterIndex = 5, phase = PlayerPhase.Finished), playingPart = ended)
            page.rows() shouldBe ["4", "5", "6"]
            page.findAll(".np-row.on, .np-row[aria-current], .np-row-now").shouldBeEmpty()
            page.findAll(".np-row")[2].getAttribute("aria-label") shouldBe "Play from chapter 6: Night 6, 10:00"

            page.shownText(".np-part-left").shouldBeEmpty()

            page.find(".np-phone .np-pills button:last-child").click()
            awaitFrame()
            page.findAll(".chap-row").size shouldBe 3
            page.findAll(".chap-row.on, .chap-row[aria-current], .chap-now").shouldBeEmpty()
        }

        test("the whole book, and a part of another book, change nothing") {
            for (state in [PlayingPartUiState.WholeBook, PlayingPartUiState.Playing(WinterTales.part())]) {
                val page = page(state = WinterTales.book(id = "other"), playingPart = state)
                page.find(".np-title-t").textContent shouldBe "Winter Tales"
                page.rows().size shouldBe 12
                page.findAll(".np-all-ch").shouldBeEmpty()
                page.shownText(".np-part-left").shouldBeEmpty()
            }
        }

        test("the bar goes by the part too, and its chapter list keeps to it") {
            val host =
                mounts.mount {
                    WebAppSurface {
                        testTransportBar(
                            state = WinterTales.book(),
                            progress = WinterTales.progress(),
                            playingPart = PlayingPartUiState.Playing(WinterTales.part()),
                        )
                    }
                }
            host.querySelector(".tport-t")?.textContent shouldBe "The Ferry"
            host.querySelector(".tport-body")?.getAttribute("aria-label").orEmpty() shouldContain
                "Open Now Playing: The Ferry, "

            (host.querySelector(".tport-ch") as HTMLElement).click()
            awaitFrame()
            document.querySelectorAll(".chap-row").length shouldBe 3
            document.querySelectorAll(".np-its-chapters").length shouldBe 0
            document.querySelector(".chap-sum")?.textContent shouldBe "3 chapters · 30m"

            (document.querySelector(".chap-dlg .np-all-ch") as HTMLElement).click()
            awaitFrame()
            document.querySelectorAll(".chap-list .np-leaves").asList().map { it.textContent } shouldBe
                ["This leaves The Ferry.", "This leaves The Ferry."]
            document.querySelectorAll(".chap-dlg .np-leaves").length shouldBe 2
            document.querySelector(".chap-row")?.getAttribute("aria-label").orEmpty() shouldContain "Leaves The Ferry."
        }

        test("the tab says the part's name") {
            playingTitleFor(WinterTales.book(), PlayingPartUiState.Playing(WinterTales.part())) shouldBe
                "Night 5 · The Ferry"
        }

        test("a chapter outside the part has a way back, which says where it leads") {
            var returned = 0
            val left = PartLeft(BookId(WinterTales.BOOK_ID), WinterTales.FERRY, chapterNumber = 5)
            val page =
                page(
                    playingPart = PlayingPartUiState.Left(left),
                    actions = nowPlayingActions(part = partActions(onReturnToPart = { returned++ })),
                )
            page.find(".np-title-t").textContent shouldBe "Winter Tales"
            val back = page.find(".np-back-part")
            back.textContent shouldBe "Back to The Ferry"
            back.getAttribute("aria-label") shouldBe "Back to The Ferry, chapter 5."
            back.click()
            returned shouldBe 1
        }

        test("the end of a part offers the order's next entry, and never the finished book's card") {
            for (width in [WIDE, PHONE]) {
                val calls = mutableListOf<String>()
                val page =
                    page(
                        width = width,
                        state = WinterTales.book(phase = PlayerPhase.Finished),
                        playingPart = PlayingPartUiState.Ended(WinterTales.ended()),
                        actions =
                            nowPlayingActions(
                                part =
                                    partActions(
                                        onPlayNext = { calls += "next" },
                                        onKeepPlayingTheBook = { calls += "book" },
                                    ),
                            ),
                    )
                val card = page.findAll(".np-part-end").single { page.isShown(it) }
                card.querySelector(".np-card-next-k")?.textContent shouldBe "Next in Winter, in order"
                card.querySelector(".np-card-next-t")?.textContent shouldBe "Lucky Tom"
                card.querySelector(".np-card-next-n")?.textContent shouldBe "from Winter Tales · 5 of 7"
                card.button("Play next").click()
                card.button("Keep playing Winter Tales").click()
                calls shouldBe ["next", "book"]
                page.findAll(".np-card").all { "np-part-end" in it.className } shouldBe true
                page.find(".np-page > .sr-only[role=status]").textContent shouldBe
                    "You finished The Ferry. Next in Winter, in order: Lucky Tom, 5 of 7."
            }
        }

        test("until it is known what comes next, the end of a part shows no card at all") {
            page(state = WinterTales.book(phase = PlayerPhase.Finished)).findAll(".np-card").shouldBeEmpty()
        }

        fun card(
            ended: PartEnded,
            actions: PartActions = partActions(),
        ): HTMLElement =
            mounts.mount {
                WebAppSurface {
                    PartEndedCard(
                        ended = ended,
                        bookTitle = WinterTales.TITLE,
                        actions = actions,
                        nowMs = WinterTales.DEC_14,
                        zone = TimeZone.UTC,
                    )
                }
            }

        test("the card says when the part was heard, with its days") {
            val inOneDay = card(WinterTales.ended())
            inOneDay.querySelector(".np-card-t")?.textContent shouldBe "Finished today · 30m"
            inOneDay.querySelector(".np-card-c")?.textContent shouldBe "14 Dec"

            val days = PartListened(WinterTales.DEC_8, WinterTales.DEC_14)
            card(WinterTales.ended(listened = days)).querySelector(".np-card-c")?.textContent shouldBe "8 Dec – 14 Dec"

            card(WinterTales.ended(listened = null)).querySelector(".np-card-t")?.textContent shouldBe "30m"
        }

        test("the last of an order says so, and offers the part again") {
            var again = 0
            val last =
                card(
                    WinterTales.ended(next = null, completedOrder = "Winter, in order", isTimerUp = true),
                    partActions(onListenAgain = { again++ }),
                )
            last.textContent.orEmpty() shouldContain "That was the last one in Winter, in order."
            last.textContent.orEmpty() shouldContain "Your sleep timer stopped here."
            last.button("Listen again").click()
            again shouldBe 1
        }

        test("a part with the book's name keeps playing the book, not itself again") {
            val named = WinterTales.ended(part = WinterTales.part(name = WinterTales.TITLE))
            card(named).button("Keep playing the book")
        }

        test("once every part is heard the card asks about the book, and the answer can be taken back in place") {
            var book by mutableStateOf(PartEndedBook.MarkFinished)
            val host =
                mounts.mount {
                    WebAppSurface {
                        PartEndedCard(
                            ended = WinterTales.ended(book = book),
                            bookTitle = WinterTales.TITLE,
                            actions =
                                partActions(
                                    onMarkBookFinished = { book = PartEndedBook.MarkedFinished },
                                    onUndoMarkBookFinished = { book = PartEndedBook.MarkFinished },
                                ),
                        )
                    }
                }
            val question = host.querySelector(".np-book-q [role=status]") as HTMLElement
            question.textContent shouldBe "You've heard every part of Winter Tales."
            val mark = host.button("Mark the book as finished")
            mark.focus()
            mark.click()
            awaitFrame()

            question.textContent shouldBe "Winter Tales is marked as finished."
            (document.activeElement === host.button("Undo")) shouldBe true
            host.button("Undo").click()
            awaitFrame()
            question.textContent shouldBe "You've heard every part of Winter Tales."
        }

        test("leaving the page answers its question, once") {
            var left = 0
            val [_, router, composition] =
                mountAt(
                    "/playing",
                    openPlayback =
                        fixedPlayback(
                            state = WinterTales.book(phase = PlayerPhase.Finished),
                            part =
                                fixedPartPlayback(
                                    PlayingPartUiState.Ended(WinterTales.ended(book = PartEndedBook.MarkFinished)),
                                    onLeaveEnding = { left++ },
                                ),
                        ),
                )
            try {
                awaitFrame()
                left shouldBe 0
                router.navigate(Routes.home)
                awaitFrame()
                left shouldBe 1
            } finally {
                composition.dispose()
            }
        }

        test("one chapter is one chapter") {
            val one = WinterTales.book().chapters.take(1)
            PlayerSheetWords.chaptersSummary(one, WinterTales.CHAPTER_MS) shouldBe "1 chapter · 10m"
        }
    })
