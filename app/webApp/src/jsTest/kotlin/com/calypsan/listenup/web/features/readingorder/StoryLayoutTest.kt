package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartLeft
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

        [1280 to 800, 1280 to 900, 1440 to 900, 1920 to 1080].forEach { [width, height] ->
            test("what the end of a story offers is in view at $width × $height, over the player bar") {
                val ends = STORY_PLAYER_STATES.filterValues { it is PlayingPartUiState.Ended }
                ends.forEach { [name, state] ->
                    val frame = frames.host(width, height)
                    val playback =
                        fixedPlayback(
                            state = WinterTales.book(chapterIndex = 5, phase = PlayerPhase.Finished),
                            progress = WinterTales.progress(minutes = 30),
                            part = fixedPartPlayback(state),
                        )
                    val [_, router, composition] = mountAt("/playing", into = frame, openPlayback = playback)
                    try {
                        repeat(6) { awaitFrame() }
                        frame.window.document
                            .asDynamic()
                            .compatMode
                            .unsafeCast<String>() shouldBe "CSS1Compat"
                        val bar = frame.rect(frame.find(".tport"))
                        bar.bottom shouldBe height.toDouble().plusOrMinus(1.0)
                        val offers = frame.findAll(".np-cardslot .np-part-end button")
                        offers.isEmpty() shouldBe false
                        offers.forEach { button ->
                            withClue("$name: ${button.textContent}") { frame.rect(button).bottom shouldBeLessThanOrEqual bar.top }
                        }
                    } finally {
                        composition.dispose()
                        router.dispose()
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
