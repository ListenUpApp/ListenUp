package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/** Four lines of `bodyMedium`, 20sp each, less a rounding pixel. */
private val FOUR_LINES = 79.dp

/**
 * The synopsis clamps by measured lines, and offers Read more only when the clamp hides something. Native
 * graphics, so text wraps at real glyph widths and the measurement means something.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AboutClampTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** One line of `bodyMedium` at the text size shown. */
    private var line = 0.dp
    private val long = List(40) { "A sentence that keeps the synopsis going." }.joinToString(" ")

    private fun set(
        description: String,
        collapsedLines: Int?,
        fontScale: Float = 1f,
    ) {
        composeRule.setContent {
            MaterialTheme {
                val density = Density(LocalDensity.current.density, fontScale)
                line = with(density) { 20.sp.toDp() }
                CompositionLocalProvider(LocalDensity provides density) {
                    AboutSection(
                        description = description,
                        genres = [],
                        tags = [],
                        moods = [],
                        isLoadingTags = false,
                        isCard = true,
                        collapsedLines = collapsedLines,
                        isDescriptionExpanded = false,
                        onToggleDescriptionExpanded = {},
                        onGenreClick = null,
                        onTagClick = {},
                        onMoodClick = {},
                    )
                }
            }
        }
        // The Markdown renderer parses off the main thread: wait until the text itself is drawn.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(description.take(12), substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `a long description collapses and offers Read more as a button`() {
        set(long, collapsedLines = 2)
        composeRule.onNodeWithText("Read more").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun `the clamp shows every line it promises, below the renderer's leading spacer`() {
        set(long, collapsedLines = 4)
        val clamp = composeRule.onNodeWithTag(ABOUT_CLAMP_TAG).getUnclippedBoundsInRoot()
        val text = composeRule.onNodeWithText(long.take(12), substring = true).getUnclippedBoundsInRoot()
        assertTrue(clamp.bottom - text.top >= FOUR_LINES, "only ${clamp.bottom - text.top} of text shows")
    }

    @Test
    fun `larger text doesn't cost it a line`() {
        // Android enlarges large sizes less than small ones: twice a line is more than a line of twice the size.
        set(long, collapsedLines = 4, fontScale = 1.5f)
        val clamp = composeRule.onNodeWithTag(ABOUT_CLAMP_TAG).getUnclippedBoundsInRoot()
        val text = composeRule.onNodeWithText(long.take(12), substring = true).getUnclippedBoundsInRoot()
        assertTrue(clamp.bottom - text.top >= line * 4 - 1.dp, "only ${clamp.bottom - text.top} of text shows")
    }

    @Test
    fun `a short description that fits shows no Read more`() {
        set("Short.", collapsedLines = 2)
        composeRule.onNodeWithText("Read more").assertDoesNotExist()
    }

    @Test
    fun `no clamp shows the whole text and no toggle (wide layouts)`() {
        set(long, collapsedLines = null)
        composeRule.onNodeWithText("Read more").assertDoesNotExist()
    }
}
