package com.calypsan.listenup.client.features.bookdetail.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.features.discover.WithAvatarDependencies
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReaderFace
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.CurrentChapter
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders Book Detail's collapsed chapter list with your avatar on your chapter to a PNG, so the row can be looked at.
 * Off unless LU_SNAPSHOT_DIR names a directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h640dp-xxhdpi")
@RunWith(RobolectricTestRunner::class)
class ChapterListSnapshotExportTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** The avatar resolves its collaborators through a composition Koin, which registers globally. */
    @Before
    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    @Test
    fun export() {
        val dir = System.getenv("LU_SNAPSHOT_DIR")
        assumeTrue("Set LU_SNAPSHOT_DIR to export the chapter list", !dir.isNullOrBlank())
        val chapters =
            (0 until 12).map { i ->
                ChapterUiModel(
                    id = "c$i",
                    title = "Chapter ${i + 1}",
                    duration = "10:00",
                    imageUrl = null,
                    isCurrent = i == 5,
                    startMs = i * 600_000L,
                    durationMs = 600_000L,
                )
            }
        val current =
            CurrentChapter(
                index = 5,
                number = 6,
                title = "Chapter 6",
                startMs = 3_000_000L,
                elapsedInChapterMs = 1_200_000L,
                chapterId = "c5",
                you = ChapterReaderFace(userId = "simon", displayName = "Simon Hull", isLive = false, isYou = true),
            )
        composeRule.setContent {
            WithAvatarDependencies {
                MaterialTheme {
                    BookChaptersSection(
                        chapters = chapters,
                        preview = chapters.subList(3, 8),
                        currentChapter = current,
                        canPlay = true,
                        onPlayFromChapter = {},
                        modifier = Modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp),
                    )
                }
            }
        }
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "android-chapter-list-you.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
