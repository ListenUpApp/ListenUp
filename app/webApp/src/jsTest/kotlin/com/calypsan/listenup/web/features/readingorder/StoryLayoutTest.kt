package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.presentation.player.FinishedInfo
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartLeft
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.clippedIn
import com.calypsan.listenup.web.contrast
import com.calypsan.listenup.web.features.nowplaying.NowPlayingPage
import com.calypsan.listenup.web.features.nowplaying.WinterTales
import com.calypsan.listenup.web.features.nowplaying.nowPlayingActions
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.web.rgba
import com.calypsan.listenup.web.zoomTextTo200
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import com.calypsan.listenup.web.features.nowplaying.fixedPartPlayback
import com.calypsan.listenup.web.features.nowplaying.fixedPlayback
import com.calypsan.listenup.web.mountAt
import org.w3c.dom.HTMLElement

private const val SMALLEST = 320

/** WCAG AA for body text. */
private const val AA = 4.5

/** The panels of a story, open, and what each is found by. */
internal enum class StoryPanel(
    val selector: String,
) {
    Chapters("dialog.pc-dlg"),
    Stories("dialog.pc-dlg"),
    Story("dialog.part-dlg"),
}

/** Opens [panel] the way a reader does, partway through using it, at [width]. */
internal suspend fun ViewportFrames.onStoryPanel(
    panel: StoryPanel,
    width: Int,
    check: suspend OpenEditor.() -> Unit,
) {
    val series = fixedSeriesDetail(LanternCoast.seriesPage())
    when (panel) {
        StoryPanel.Chapters -> {
            onEditor(storyEditor(LanternCoast.choosing(hasStories = true)), width = width, openSeriesDetail = series) {
                menuItem("Lanterns at Low Tide", "Add part of this book…")
                click(findAll(".pc-dlg [role=option]")[1])
                click(findAll(".pc-dlg [role=option]")[3])
                check()
            }
        }

        StoryPanel.Stories -> {
            val stories = LanternCoast.choosingStories(isChosen = true, bookLeaves = true)
            onEditor(storyEditor(stories), width = width, openSeriesDetail = series) {
                menuItem("Lanterns at Low Tide", "Add part of this book…")
                check()
            }
        }

        StoryPanel.Story -> {
            onEditor(width = width, path = "/series/s-lantern", openSeriesDetail = series) {
                click(findAll("ol.sd-books .sd-book")[1])
                check()
            }
        }
    }
}

/** What Now Playing shows of a story: while it plays, after it was left, and at its end. */
internal val STORY_PLAYER_STATES: Map<String, PlayingPartUiState> =
    mapOf(
        "playing" to PlayingPartUiState.Playing(WinterTales.part()),
        "left" to PlayingPartUiState.Left(PartLeft(BookId(WinterTales.BOOK_ID), WinterTales.FERRY, 5)),
        "ended" to PlayingPartUiState.Ended(WinterTales.ended()),
        "question" to PlayingPartUiState.Ended(WinterTales.ended(book = PartEndedBook.MarkFinished)),
        "marked" to PlayingPartUiState.Ended(WinterTales.ended(book = PartEndedBook.MarkedFinished)),
    )

/** Now Playing at [width] with [state] of a story. */
internal suspend fun ViewportFrames.storyPlayer(
    state: PlayingPartUiState,
    width: Int,
    height: Int = 900,
): ViewportFrame {
    val phase = if (state is PlayingPartUiState.Ended) PlayerPhase.Finished else PlayerPhase.Playing
    val frame =
        mount(width = width, height = height) {
            NowPlayingPage(
                state = WinterTales.book(phase = phase),
                progress = WinterTales.progress(minutes = if (state is PlayingPartUiState.Ended) 30 else 15),
                actions = nowPlayingActions(),
                playingPart = state,
            )
        }
    repeat(2) { awaitFrame() }
    return frame
}

private val springTales =
    NextInSeries(
        bookId = "spring",
        title = "Spring Tales",
        coverPath = null,
        coverHash = null,
        narratorNames = null,
        seriesName = "Tales of the Year",
        sequenceLabel = "2",
        durationMs = WinterTales.CHAPTER_MS,
    )

/** What the player knows of the finished [WinterTales], with [next] to play after it. */
private fun finishedWinter(next: NextInSeries?) =
    FinishedInfo(
        finishedAtMs = WinterTales.DEC_14,
        startedAtMs = WinterTales.DEC_8,
        durationMs = 12 * WinterTales.CHAPTER_MS,
        yourHalfStars = null,
        nextBook = next,
    )

/** The screens of a story at every size they are read at, with text at 100% and 200%, in both themes. */
class StoryLayoutTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        /** Everything drawn in [box] that reaches past its right or left edge. */
        fun ViewportFrame.outside(box: HTMLElement): List<String> {
            val edges = rect(box)
            return findAll("*")
                .filter { it !== box && box.contains(it) && isShown(it) && !it.classList.contains("sr-only") }
                .filter { rect(it).right > edges.right + 0.5 || rect(it).left < edges.left - 0.5 }
                .map { "${it.tagName.lowercase()}.${it.getAttribute("class").orEmpty()}@${rect(it).right}>${edges.right}" }
        }

        StoryPanel.entries.forEach { panel ->
            [SMALLEST, PHONE, 768, WIDE].forEach { width ->
                test("${panel.name}: nothing runs off the edge at $width px, at 100% or 200% text") {
                    frames.onStoryPanel(panel, width) {
                        frame.outside(find(panel.selector)).shouldBeEmpty()
                        frame.zoomTextTo200()
                        settle()
                        frame.outside(find(panel.selector)).shouldBeEmpty()
                        frame.clippedIn(panel.selector).shouldBeEmpty()
                    }
                }
            }
        }

        STORY_PLAYER_STATES.forEach { [name, state] ->
            test("the player with a story, $name: nothing runs off the edge, at 100% or 200% text") {
                [SMALLEST, PHONE, 768, WIDE].forEach { width ->
                    withClue("$width px") {
                        val frame = frames.storyPlayer(state, width)
                        frame.outside(frame.find(".np-page")).shouldBeEmpty()
                        frame.zoomTextTo200()
                        repeat(2) { awaitFrame() }
                        frame.outside(frame.find(".np-page")).shouldBeEmpty()
                    }
                }
            }
        }

        /** Now Playing in the whole shell, with [book] over or, in [part], a part of it. */
        suspend fun atTheEnd(
            width: Int,
            height: Int,
            book: PlayerUiState.Loaded,
            part: PlayingPartUiState,
            check: ViewportFrame.() -> Unit,
        ) {
            val frame = frames.host(width, height)
            val playback =
                fixedPlayback(state = book, progress = WinterTales.progress(minutes = 30), part = fixedPartPlayback(part))
            val [_, router, composition] = mountAt("/playing", into = frame, openPlayback = playback)
            try {
                repeat(6) { awaitFrame() }
                frame.window.document
                    .asDynamic()
                    .compatMode
                    .unsafeCast<String>() shouldBe "CSS1Compat"
                frame.check()
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        /** Every button of [card] is over the player bar, which is at the foot of the window. */
        fun ViewportFrame.offersAreInView(card: String) {
            val bar = rect(find(".tport"))
            bar.bottom shouldBe height.toDouble().plusOrMinus(1.0)
            val offers = findAll(".np-cardslot $card button")
            offers.isEmpty() shouldBe false
            offers.forEach { withClue(it.textContent) { rect(it).bottom shouldBeLessThanOrEqual bar.top } }
        }

        [1280 to 800, 1280 to 900, 1440 to 900, 1920 to 1080].forEach { [width, height] ->
            test("what the end of a story offers is in view at $width × $height, over the player bar") {
                val book = WinterTales.book(chapterIndex = 5, phase = PlayerPhase.Finished)
                STORY_PLAYER_STATES.filterValues { it is PlayingPartUiState.Ended }.forEach { [name, part] ->
                    withClue(name) { atTheEnd(width, height, book, part) { offersAreInView(".np-part-end") } }
                }
            }

            test("what the end of a book offers is in view at $width × $height, and its words beside its cover") {
                val ended = WinterTales.book(chapterIndex = 11, phase = PlayerPhase.Finished)
                [springTales, null].forEach { next ->
                    val book = ended.copy(finished = finishedWinter(next))
                    atTheEnd(width, height, book, PlayingPartUiState.WholeBook) {
                        offersAreInView(".np-card.finished")
                        val cover = rect(find(".np-bookcol.is-over > .np-cover"))
                        cover.width shouldBe 128.0.plusOrMinus(1.0)
                        cover.right shouldBeLessThanOrEqual rect(find(".np-bookcol.is-over > .np-who")).left
                    }
                }
            }
        }

        test("a phone shows the whole name of the first and the last chapter chosen") {
            frames.onStoryPanel(StoryPanel.Chapters, PHONE) {
                findAll(".pc-end-v").map { it.scrollWidth <= it.clientWidth } shouldBe [true, true]
            }
        }

        test("a story's words in the player read at AA in both themes") {
            val frame = frames.storyPlayer(PlayingPartUiState.Playing(WinterTales.part()), WIDE)
            ["light", "dark"].forEach { theme ->
                frame.find(".luw").setAttribute("data-theme", theme)
                repeat(2) { awaitFrame() }
                val page = rgba(frame.css(frame.find(".np-page"), "background-color")).take(3)
                [".np-series", ".np-bookcard .np-part-left", ".np-all-ch"].forEach { selector ->
                    withClue("$theme $selector") {
                        contrast(rgba(frame.css(frame.find(selector), "color")).take(3), page) shouldBeGreaterThanOrEqual AA
                    }
                }
            }
        }
    })
