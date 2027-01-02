package com.calypsan.listenup.client.features.readingorder

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.features.listeninghistory.placeText
import com.calypsan.listenup.client.features.seriesdetail.components.entryLine
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_playing
import org.jetbrains.compose.resources.stringResource
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** "Ch 11–20" is one thing to read: a line that ends in "Ch" leaves its number on the next. */
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Native graphics: where a line breaks needs real glyph widths.
@RunWith(RobolectricTestRunner::class)
class ChapterNumberWrapTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** The lines that [text] is drawn on, at every width a row or a message may have. */
    private fun linesOf(text: @Composable () -> String): List<String> {
        val layouts = mutableMapOf<Int, TextLayoutResult>()
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (width in WIDTHS) {
                        Text(
                            text = text(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.width(width.dp),
                            onTextLayout = { layouts[width] = it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        return layouts.values.flatMap { layout ->
            (0 until layout.lineCount).map { line ->
                layout.layoutInput.text.text
                    .substring(layout.getLineStart(line), layout.getLineEnd(line))
            }
        }
    }

    private fun assertStaysTogether(text: @Composable () -> String) {
        val lines = linesOf(text)
        lines.filter { "Ch" in it }.shouldNotBeEmpty()
        lines.filter { it.trim().endsWith("Ch") }.shouldBeEmpty()
    }

    @Test
    fun `an entry's chapters`() = assertStaysTogether { entryLine(EntryNote.FromBook("Lanterns Over Marrow Bay"), ShownChapters(11, 20)) }

    @Test
    fun `the place that a story took a listener from`() =
        assertStaysTogether { stringResource(Res.string.part_playing, "The Ferryman's Bell", placeText(PLACE)) }

    private companion object {
        val WIDTHS = 100..400 step 4
        val PLACE =
            HistoryPlace(
                bookId = "low-water",
                chapterNumber = 31,
                chapterTitle = "The Far Bank",
                inChapterMs = 760_000L,
                bookMs = 760_000L,
            )
    }
}
