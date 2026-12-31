package com.calypsan.listenup.client.features.rest

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.calypsan.listenup.client.design.components.LocalOpenOverlays
import com.calypsan.listenup.client.design.components.OpenOverlays
import com.calypsan.listenup.client.design.text.ThemedFor
import com.calypsan.listenup.client.features.nowplaying.NO_COVER
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a remote's keys do to a screen that rests. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class RestingScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var woken = 0

    private fun show(book: RestingBook? = null) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { ThemedFor(rtl = false) { RestingScreen(book = book, onWake = { woken++ }, painter = PlainPainter()) } }
        composeRule.mainClock.advanceTimeBy(100)
    }

    @Test
    fun `OK wakes it only once let go, so the screen underneath gets nothing of the press`() {
        show()
        composeRule.onNode(isRoot()).performKeyInput { keyDown(Key.DirectionCenter) }
        woken shouldBe 0
        composeRule.onNode(isRoot()).performKeyInput { keyUp(Key.DirectionCenter) }
        woken shouldBe 1
    }

    @Test
    fun `the volume can be changed without waking it`() {
        show()
        composeRule.onNode(isRoot()).performKeyInput { pressKey(Key.VolumeUp) }
        woken shouldBe 0
    }

    @Test
    fun `a message waits for somebody to wake it`() {
        val overlays = OpenOverlays()
        val rest = ScreenRest()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ThemedFor(rtl = false) {
                CompositionLocalProvider(LocalOpenOverlays provides overlays) { ScreenRestHost(rest, PlainPainter()) }
            }
        }
        composeRule.mainClock.advanceTimeBy(RestsElsewhere.inWholeMilliseconds - 1_000)
        overlays.isAnyOpen shouldBe false

        composeRule.mainClock.advanceTimeBy(2_000)
        overlays.isAnyOpen shouldBe true

        // The window is up once the main thread has had its turn.
        composeRule.waitForIdle()
        rest.wake()
        repeat(4) {
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()
        }
        overlays.isAnyOpen shouldBe false
    }

    @Test
    fun `a story is there by its own name, with its own time`() {
        val story =
            RestingBook(
                id = "low-water",
                title = "Low Water and Other Stories",
                author = "Ines Marlowe",
                coverPath = NO_COVER,
                coverHash = null,
                timeLeft = { 99.minutes },
                part = "The Ferryman's Bell",
            )
        show(story)
        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.onNodeWithText("The Ferryman's Bell", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("1h 39m left", useUnmergedTree = true).assertExists()
    }
}
