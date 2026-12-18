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
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The row's look, as the approved design has it: the AutoAwesome glyph in a primary-accent tile. A decorative icon
 * leaves no semantics node to assert on, so the row is drawn beside reference rows that differ only in the glyph,
 * and compared pixel for pixel. Native graphics, because legacy mode draws no vectors.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
        row shouldBe pixels(EXPECTED)
        // The control: another glyph changes the pixels, so the match above is the glyph's, not a blank tile's.
        (row == pixels(OTHER_GLYPH)) shouldBe false
    }

    private fun row(tag: String) = Modifier.width(360.dp).testTag(tag)

    private fun pixels(tag: String): List<Int> {
        val image: ImageBitmap = composeRule.onNodeWithTag(tag).captureToImage()
        val map = image.toPixelMap()
        return (0 until map.height).flatMap { y -> (0 until map.width).map { x -> map[x, y].hashCode() } }
    }

    private companion object {
        const val ROW = "assistant-access"
        const val EXPECTED = "expected"
        const val OTHER_GLYPH = "other-glyph"
        const val TITLE = "Let assistants use ListenUp"
        const val DESCRIPTION =
            "Assistants like Gemini can play your books and see your library and progress. " +
                "Their provider may process what they see."
    }
}
