package com.calypsan.listenup.client.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.SettingToggleRow
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The row's look, as the approved design has it: the AutoAwesome glyph in a primary-accent tile. A decorative icon
 * leaves no semantics node to assert on, so the row is drawn beside reference rows that differ only in the glyph,
 * and compared pixel for pixel. Native graphics, because legacy mode draws no vectors.
 *
 * The same row drawn twice can differ by a handful of antialiased pixels at the tile's edge, so the match allows
 * [EDGE_DRIFT] of them, far fewer than a different glyph changes. That the glyph draws properly at all is
 * [com.calypsan.listenup.client.design.icons.ListenUpIconsTest]'s to check: this compares the row against the same
 * glyph, so it passed while the sparkle drew as an empty tile. The screen is tall enough for all three rows: on
 * Robolectric's default screen the third was cut off, so the control compared captures of different sizes.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp")
@RunWith(RobolectricTestRunner::class)
class AssistantAccessRowLookTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the row carries the AutoAwesome glyph in the primary accent`() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    AssistantAccessRow(checked = false, onCheckedChange = {}, modifier = row(ROW))
                    SettingToggleRow(
                        icon = ListenUpIcons.AutoAwesome,
                        accent = MaterialTheme.colorScheme.primary,
                        title = TITLE,
                        subtitle = DESCRIPTION,
                        checked = false,
                        onCheckedChange = {},
                        modifier = row(EXPECTED),
                    )
                    SettingToggleRow(
                        icon = ListenUpIcons.VibrationFilled,
                        accent = MaterialTheme.colorScheme.primary,
                        title = TITLE,
                        subtitle = DESCRIPTION,
                        checked = false,
                        onCheckedChange = {},
                        modifier = row(OTHER_GLYPH),
                    )
                }
            }
        }

        val row = pixels(ROW)
        differing(row, pixels(EXPECTED)) shouldBeLessThanOrEqual EDGE_DRIFT
        // The control: another glyph changes far more pixels, so the match above is the glyph's, not a blank tile's.
        differing(row, pixels(OTHER_GLYPH)) shouldBeGreaterThan EDGE_DRIFT * GLYPH_MARGIN
    }

    private fun differing(
        one: List<Int>,
        other: List<Int>,
    ): Int {
        one.size shouldBe other.size
        return one.zip(other).count { [a, b] -> a != b }
    }

    private fun row(tag: String) = Modifier.width(360.dp).testTag(tag)

    private fun pixels(tag: String): List<Int> {
        val image: ImageBitmap = composeRule.onNodeWithTag(tag).captureToImage()
        val map = image.toPixelMap()
        return (0 until map.height).flatMap { y -> (0 until map.width).map { x -> map[x, y].hashCode() } }
    }

    private companion object {
        const val EDGE_DRIFT = 16
        const val GLYPH_MARGIN = 10
        const val ROW = "assistant-access"
        const val EXPECTED = "expected"
        const val OTHER_GLYPH = "other-glyph"
        const val TITLE = "Let assistants use ListenUp"
        const val DESCRIPTION =
            "Assistants like Gemini can play your books and see your library and progress. " +
                "Their provider may process what they see."
    }
}
