package com.calypsan.listenup.client.features.rest

import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import com.calypsan.listenup.client.design.text.ThemedFor
import com.calypsan.listenup.client.presentation.player.ChapterName
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Duration.Companion.minutes

/** What a resting screen shows as the book in the player goes on, is paused, changes or ends. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class RestingStageTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var isPausingSoon = false
    private var book by mutableStateOf<RestingBook?>(saltmarsh())
    private var isWaking by mutableStateOf(false)
    private var gone = 0
    private var taken = 0
    private val clock = RestingClock()

    private fun saltmarsh() =
        RestingBook(
            id = "saltmarsh",
            title = "Low Water and Other Stories",
            author = "Ines Marlowe",
            coverPath = null,
            coverHash = null,
            timeLeft = { 99.minutes },
            isPausingSoon = { isPausingSoon },
            chapter = ChapterName.Titled("The Far Bank"),
        )

    private fun orbit() = saltmarsh().copy(id = "orbit", title = "The Long Orbit", chapter = ChapterName.Untitled(4))

    private fun show(
        painter: RestingPainter = PlainPainter(),
        reducesMotion: Boolean = false,
        rtl: Boolean = false,
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotion provides reducesMotion) {
                ThemedFor(rtl) {
                    RestingScreen(
                        book = book,
                        onWake = {},
                        painter = painter,
                        onTaken = { taken++ },
                        isWaking = isWaking,
                        onGone = { gone++ },
                        clock = clock,
                    )
                }
            }
        }
        wait(seconds = 4)
    }

    private fun wait(seconds: Int) = repeat(seconds * 4) { composeRule.mainClock.advanceTimeBy(250) }

    private fun shows(text: String) = composeRule.onNodeWithText(text, useUnmergedTree = true).assertExists()

    private fun hides(text: String) = composeRule.onNodeWithText(text, useUnmergedTree = true).assertDoesNotExist()

    @Test
    fun `the book is there with its author, its chapter and the time left`() {
        show()
        shows("Low Water and Other Stories")
        shows("Ines Marlowe")
        shows("The Far Bank")
        shows("1h 39m left")
    }

    /** The words that hold [text], as they are laid out, and where they are. */
    private fun laidOut(text: String): Pair<TextLayoutResult, Rect> {
        val node = composeRule.onNodeWithText(text, substring = true, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(layouts) }
        val place = node.fetchSemanticsNode()
        return layouts.single() to Rect(place.positionInRoot, place.size.toSize())
    }

    private fun showsWholeTimeBesideLongChapter(rtl: Boolean = false) {
        val [time, timeAt] = laidOut("1h 39m left")
        time.isLineEllipsized(0) shouldBe false
        time.multiParagraph.maxIntrinsicWidth shouldBeLessThanOrEqual timeAt.width
        val [chapter, chapterAt] = laidOut("Chapter the Fourth")
        chapter.isLineEllipsized(0) shouldBe true
        [time.lineCount, chapter.lineCount] shouldContainExactly [1, 1]
        timeAt.top shouldBe chapterAt.top
        val [first, second] = if (rtl) timeAt to chapterAt else chapterAt to timeAt
        first.right shouldBeLessThan second.left
    }

    private fun longChapter() =
        saltmarsh().copy(chapter = ChapterName.Titled("The Lamplighter's Daughter: Chapter the Fourth, in Which It Rains"))

    @Test
    fun `beside a long chapter name what is left still shows whole, for a book and for a story`() {
        book = longChapter()
        show()
        showsWholeTimeBesideLongChapter()
        book = longChapter().copy(part = "The Ferryman's Bell")
        wait(seconds = 3)
        showsWholeTimeBesideLongChapter()
    }

    @Test
    fun `so it does where words run from right to left`() {
        book = longChapter()
        show(rtl = true)
        showsWholeTimeBesideLongChapter(rtl = true)
    }

    @Test
    fun `a book without chapters says only what is left`() {
        book = saltmarsh().copy(chapter = ChapterName.WholeBook)
        show()
        shows("1h 39m left")
    }

    @Test
    fun `a screen reader has nothing to say about it, so it never speaks over the book`() {
        show()
        composeRule
            .onAllNodes(SemanticsMatcher("anything spoken") { it.isSpoken() })
            .fetchSemanticsNodes()
            .shouldBeEmpty()
    }

    private fun SemanticsNode.isSpoken() =
        config.getOrNull(SemanticsProperties.ContentDescription) != null ||
            config.getOrNull(SemanticsProperties.Text) != null

    @Test
    fun `paused from elsewhere it stays for five minutes and says so`() {
        show()
        book = saltmarsh().copy(isPlaying = false)
        wait(seconds = 2)
        shows("Paused")
        shows("1h 39m left")
        wait(seconds = 5 * 60)
        hides("Low Water and Other Stories")
    }

    @Test
    fun `it goes on where it was when somebody plays it again`() {
        val painter = PlainPainter()
        show(painter)
        book = saltmarsh().copy(isPlaying = false)
        wait(seconds = 60)
        book = saltmarsh()
        wait(seconds = 5 * 60)
        shows("The Far Bank")
        shows("1h 39m left")
        painter.painted shouldContainExactly ["saltmarsh"]
    }

    @Test
    fun `a book that was paused before the screen rested isn't shown`() {
        book = saltmarsh().copy(isPlaying = false)
        val painter = PlainPainter()
        show(painter)
        hides("Low Water and Other Stories")
        painter.painted.shouldBeEmpty()
    }

    @Test
    fun `once the sleep timer has paused it nothing shows until somebody plays again`() {
        show()
        isPausingSoon = true
        wait(seconds = 2)
        shows("Pausing in 1 min")
        wait(seconds = 60)
        book = saltmarsh().copy(isPlaying = false)
        wait(seconds = 2)
        hides("Low Water and Other Stories")
        wait(seconds = 10 * 60)
        hides("Low Water and Other Stories")
        isPausingSoon = false
        book = saltmarsh()
        wait(seconds = 3)
        shows("Low Water and Other Stories")
    }

    @Test
    fun `when the book ends the screen shows what it does when nothing plays`() {
        show()
        book = null
        wait(seconds = 2)
        hides("Low Water and Other Stories")
    }

    @Test
    fun `the next book comes out of the dark, never with the last one's cover`() {
        val painter = PlainPainter()
        show(painter)
        book = orbit()
        composeRule.mainClock.advanceTimeBy(300)
        shows("Low Water and Other Stories")
        hides("The Long Orbit")
        wait(seconds = 2)
        hides("Low Water and Other Stories")
        shows("The Long Orbit")
        shows("Chapter 4")
        shows("1h 39m left")
        painter.painted shouldContainExactly ["saltmarsh", "orbit"]
    }

    @Test
    fun `a story that follows in the same book changes only the words`() {
        val painter = PlainPainter()
        show(painter)
        book = saltmarsh().copy(part = "The Ferryman's Bell")
        wait(seconds = 3)
        shows("The Ferryman's Bell")
        painter.painted shouldContainExactly ["saltmarsh"]
    }

    @Test
    fun `it goes in a quarter of a second, once`() {
        show()
        isWaking = true
        composeRule.mainClock.advanceTimeBy(200)
        gone shouldBe 0
        composeRule.mainClock.advanceTimeBy(150)
        gone shouldBe 1
    }

    @Test
    fun `moving composes nothing`() {
        show()
        wait(seconds = 10)
        val before = compositions()
        composeRule.mainClock.advanceTimeBy(10_000)
        // 625 frames. The words look at the clock every second, and change once a minute.
        compositions() - before shouldBeLessThan 12L
    }

    private fun compositions() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    /** Whether a frame is asked for within the next [seconds]. */
    private fun ticks(seconds: Int): Boolean {
        val before = clock.seconds
        wait(seconds)
        return clock.seconds != before
    }

    @Test
    fun `the dark after the sleep timer asks for no frames, and somebody who plays again finds it moving`() {
        show()
        ticks(seconds = 1) shouldBe true
        isPausingSoon = true
        wait(seconds = 62)
        book = saltmarsh().copy(isPlaying = false)
        wait(seconds = 2)
        ticks(seconds = 60 * 60) shouldBe false
        isPausingSoon = false
        book = saltmarsh()
        wait(seconds = 3)
        shows("Low Water and Other Stories")
        ticks(seconds = 1) shouldBe true
    }

    @Test
    fun `without motion frames are asked for only while one picture melts into the next`() {
        show(reducesMotion = true)
        ticks(seconds = 50) shouldBe false
        wait(seconds = 7)
        ticks(seconds = 1) shouldBe true
        wait(seconds = 6)
        ticks(seconds = 50) shouldBe false
        isWaking = true
        wait(seconds = 1)
        gone shouldBe 1
    }

    @Test
    fun `the pictures it was given may be let go at once`() {
        show()
        taken shouldBe 1
    }

    @Test
    fun `where there is no memory for the pictures the screen shows what it does when nothing plays`() {
        show(painter = { _, _ -> null })
        hides("Low Water and Other Stories")
        // The mark crosses the screen.
        ticks(seconds = 1) shouldBe true
    }

    @Test
    fun `it holds in a right-to-left layout and without motion`() {
        show(reducesMotion = true, rtl = true)
        wait(seconds = 70)
        shows("Low Water and Other Stories")
    }
}
