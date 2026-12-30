package com.calypsan.listenup.client.features.home

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.testing.AtFontScale
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders Continue listening with a story among the books to PNGs, so it can be looked at. Off unless LU_SNAPSHOT_DIR
 * names a directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h340dp-xhdpi")
@RunWith(RobolectricTestRunner::class)
class HomeStorySnapshotExportTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export Home's story cards", !dir.isNullOrBlank())
    }

    @Test
    fun phone() = export("android-phone", HomeWidth.Compact)

    @Test
    fun phoneDark() = export("android-phone-dark", HomeWidth.Compact, isDark = true)

    @Test
    @Config(qualifiers = "w390dp-h480dp-xhdpi")
    fun phoneLargeText() = export("android-phone-large-text", HomeWidth.Compact, fontScale = 2f)

    @Test
    @Config(qualifiers = "w1000dp-h340dp-xhdpi")
    fun tablet() = export("android-tablet", HomeWidth.Expanded)

    @Test
    fun upNextPhone() = export("android-up-next-phone", HomeWidth.Compact, upNext = nextStory)

    @Test
    fun upNextPhoneDark() = export("android-up-next-phone-dark", HomeWidth.Compact, isDark = true, upNext = nextStory)

    @Test
    @Config(qualifiers = "w390dp-h560dp-xhdpi")
    fun upNextPhoneLargeText() = export("android-up-next-phone-large-text", HomeWidth.Compact, fontScale = 2f, upNext = nextStory)

    @Test
    @Config(qualifiers = "w1000dp-h380dp-xhdpi")
    fun upNextTablet() = export("android-up-next-tablet", HomeWidth.Expanded, upNext = nextStory)

    private val nextStory =
        [upNextCard(title = "Winter Tales", number = 1, story = "The Lamplighter's Daughter")]

    private fun item(
        id: String,
        title: String,
        author: String,
        story: String? = null,
    ): ContinueListeningItem.Ready {
        val item = readyItem(id, title)
        val part = story?.let { BookPartInProgress(BookPart(id, it), percent = 39, remainingMs = 13_800_000L) }
        return item.copy(book = item.book.copy(authorNames = author, part = part))
    }

    private fun export(
        name: String,
        width: HomeWidth,
        isDark: Boolean = false,
        fontScale: Float = 1f,
        upNext: List<UpNextCard> = [],
    ) {
        composeRule.setContent {
            AtFontScale(fontScale) {
                ListenUpTheme(darkTheme = isDark, dynamicColor = false) {
                    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                        Box(Modifier.padding(vertical = 16.dp)) {
                            ContinueListeningSection(
                                items =
                                    [
                                        item("low-water", "Low Water", "Ines Calloway", story = "The Ferryman's Bell"),
                                        item("moby-dick", "Moby-Dick", "Herman Melville"),
                                        item("saltmarsh", "Saltmarsh", "Odile Fenwick", story = "Saltmarsh"),
                                    ],
                                upNext = upNext,
                                width = width,
                                selection = HomeSelection.None,
                                onOpenBook = {},
                                onOpenInProgress = {},
                            )
                        }
                    }
                }
            }
        }
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
