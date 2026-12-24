package com.calypsan.listenup.client.features.bookdetail

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.domain.model.AudioFile
import com.calypsan.listenup.client.features.bookdetail.components.FilesAndAudioSheet
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Files & audio (spec §3.2.1 D32): each file by name, length and size, then the four format rows. */
@RunWith(RobolectricTestRunner::class)
class FilesAndAudioSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the sheet lists each file, then Format, Bitrate, Sample rate and Channels`() {
        composeRule.setContent {
            MaterialTheme {
                FilesAndAudioSheet(
                    audioFiles =
                        [
                            audioFile(index = 0, filename = "CD1/01.m4b", duration = 5_400_000L, size = 43_200_000L),
                            audioFile(index = 1, filename = "CD2/01.m4b", duration = 2_700_000L, size = 21_600_000L),
                        ],
                    onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithText("Files & audio").assertExists()
        composeRule.onNodeWithText("CD1/01.m4b").assertExists()
        composeRule.onNodeWithText("CD2/01.m4b").assertExists()
        composeRule.onNodeWithText("1h 30m").assertExists()
        composeRule.onNodeWithText("41.2 MB").assertExists()
        ["Format", "Bitrate", "Sample rate", "Channels"].forEach { composeRule.onNodeWithText(it).assertExists() }
        composeRule.onNodeWithText("64 kbps").assertExists()
        val lastFile =
            composeRule
                .onNodeWithText("CD2/01.m4b")
                .fetchSemanticsNode()
                .boundsInRoot.top
        val format =
            composeRule
                .onNodeWithText("Format")
                .fetchSemanticsNode()
                .boundsInRoot.top
        (lastFile < format) shouldBe true
    }

    private fun audioFile(
        index: Int,
        filename: String,
        duration: Long,
        size: Long,
    ) = AudioFile(
        id = "a$index",
        index = index,
        filename = filename,
        format = "m4b",
        codec = "aac",
        duration = duration,
        size = size,
        bitrate = 64_000,
        sampleRate = 44_100,
        channels = 2,
    )
}
