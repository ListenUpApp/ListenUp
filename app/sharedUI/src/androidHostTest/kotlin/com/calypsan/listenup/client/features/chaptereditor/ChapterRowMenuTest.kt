package com.calypsan.listenup.client.features.chaptereditor

import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.testing.setOptionContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.Haptics
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A chapter row's overflow is an anchored menu, not a dialog of buttons: it opens from a named
 * 48dp overflow button, offers the spec's four actions (§7.4), and Delete leads to the delete path.
 */
@RunWith(RobolectricTestRunner::class)
class ChapterRowMenuTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val chapter = Chapter(id = "c7", title = "The Long Road", duration = 60_000L, startTime = 0L)

    private val calls = mutableListOf<String>()
    private val haptics = CountingHaptics()

    private fun render(
        canPlayFromHere: Boolean = true,
        chapter: Chapter = this.chapter,
        partOpenings: FeatureAvailability = FeatureAvailability.Available,
    ) {
        val playFromHere: (String) -> Unit = { calls += "play:$it" }
        val menu =
            ChapterRowMenuActions(
                onRename = { calls += "rename:$it" },
                onInsertBelow = { calls += "insert:$it" },
                onPlayFromHere = playFromHere.takeIf { canPlayFromHere },
                onDelete = { calls += "delete:$it" },
                onStartPart = { calls += "part:$it" },
                onStartBook = { calls += "book:$it" },
                onTurnTrackBelow = { calls += "turn:$it" },
                partOpenings = partOpenings,
            )
        composeRule.setOptionContent {
            CompositionLocalProvider(LocalHaptics provides haptics) {
                MaterialTheme {
                    ChapterEditRow(
                        chapter = chapter,
                        number = 7,
                        isSelected = false,
                        isPlaying = false,
                        onSelect = {},
                        onNudge = {},
                        onSnapToPlayhead = {},
                        onToggleLock = {},
                        menu = menu,
                        onEditTime = {},
                    )
                }
            }
        }
    }

    @Test
    fun `the overflow is named for its chapter and is a full touch target`() {
        render()

        composeRule
            .onNodeWithContentDescription("More actions for The Long Road")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `opening the overflow lists the four actions, with a press felt`() {
        render()

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()

        composeRule.onNodeWithText("Rename chapter").assertIsDisplayed()
        composeRule.onNodeWithText("Insert chapter below").assertIsDisplayed()
        composeRule.onNodeWithText("Play from here").assertIsDisplayed()
        composeRule.onNodeWithText("Delete chapter").assertIsDisplayed()
        haptics.presses shouldBe 1
    }

    @Test
    fun `Delete takes the delete path for this chapter and closes the menu`() {
        render()

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()
        composeRule.onNodeWithText("Delete chapter").performClick()

        calls shouldBe ["delete:c7"]
        composeRule.onNodeWithText("Delete chapter").assertDoesNotExist()
    }

    @Test
    fun `Play from here is disabled while another book is loaded`() {
        render(canPlayFromHere = false)

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()

        composeRule.onNodeWithText("Play from here").assertIsNotEnabled()
    }

    @Test
    fun `a chapter can start a part or a book`() {
        render()

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()
        composeRule.onNodeWithText("Start a part here").performClick()
        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()
        composeRule.onNodeWithText("Start a book here").performClick()

        calls shouldBe ["part:c7", "book:c7"]
    }

    @Test
    fun `a chapter already opening a tier is not offered that tier again`() {
        render(chapter = chapter.copy(partTitle = "Part One"))

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()

        composeRule.onNodeWithText("Start a part here").assertDoesNotExist()
        composeRule.onNodeWithText("Start a book here").assertIsDisplayed()
    }

    @Test
    fun `a track opening a part can be merged into its header, without opening the sheet`() {
        render(chapter = chapter.copy(partTitle = "Part One"))

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()
        composeRule.onNodeWithText("Merge into part header").performClick()

        calls shouldBe ["turn:c7"]
        composeRule.onNodeWithText("Merge into part header").assertDoesNotExist()
    }

    @Test
    fun `a merged track can be kept as its own chapter`() {
        render(chapter = chapter.copy(partTitle = chapter.title))

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()
        composeRule.onNodeWithText("Keep as its own chapter").performClick()

        calls shouldBe ["turn:c7"]
    }

    @Test
    fun `a chapter that opens no part has nothing to merge into`() {
        render()

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()

        composeRule.onNodeWithText("Merge into part header").assertDoesNotExist()
        composeRule.onNodeWithText("Keep as its own chapter").assertDoesNotExist()
    }

    @Test
    fun `on an older server merging is gray and the line under it explains`() {
        render(
            chapter = chapter.copy(partTitle = "Part One"),
            partOpenings = FeatureAvailability.NeedsNewerServer(null, serverVersion = "0.9.21", isAdmin = false),
        )

        composeRule.onNodeWithContentDescription("More actions for The Long Road").performClick()
        composeRule.onNodeWithText("Merge into part header").assertIsNotEnabled()
        composeRule.onNodeWithText("Needs a newer ListenUp server").performClick()

        composeRule.onNodeWithText("Merging by hand needs a newer server").assertExists()
        calls shouldBe emptyList()
    }

    private class CountingHaptics : Haptics {
        var presses = 0

        override fun selectionTick() = Unit

        override fun press() {
            presses++
        }

        override fun toggle(on: Boolean) = Unit

        override fun longPress() = Unit

        override fun thresholdActivate() = Unit

        override fun commit() = Unit

        override fun reject() = Unit
    }
}
