package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.nowplaying.chapteredState
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the television's two chapter panels, the book page's and the player's, for a book whose parts' opening tracks
 * are the parts' headings. Off unless LU_SNAPSHOT_DIR names a directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
@RunWith(ParameterizedRobolectricTestRunner::class)
class TvPartFoldingSnapshotExportTest(
    private val look: String,
) {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    private val tracks =
        listOf(
            track("t0", "Opening Credits", durationMs = 42_000L),
            track("t1", "Prologue", durationMs = 668_000L),
            track("t2", "Part One: The Harbour", partTitle = "Part One: The Harbour", durationMs = 942_000L),
            track("t3", "A Borrowed Boat", durationMs = 3_850_000L),
            track("t4", "Lamplight", durationMs = 3_500_000L),
            track("t5", "Part Two: The Crossing", partTitle = "Part Two: The Crossing", durationMs = 98_000L),
            track("t6", "Salt and Iron", durationMs = 3_731_000L),
            track("t7", "What the Tide Kept", durationMs = 3_400_000L),
            track("t8", "Slack Water", durationMs = 2_940_000L),
        )

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export part folding on a television", !dir.isNullOrBlank())
        if (look == LARGEST) RuntimeEnvironment.setFontScale(1.3f)
    }

    @Test
    fun bookPageOnAHeading() = bookPanel("01-book-on-a-heading", tracks, currentIndex = 2)

    @Test
    fun bookPageOnAChapter() = bookPanel("02-book-on-a-chapter", tracks, currentIndex = 6)

    @Test
    fun bookPageHeadingWithoutATrack() =
        bookPanel("03-book-heading-passed-over", tracks.map { if (it.id == "t5") it.copy(title = "Dawn") else it }, currentIndex = 5)

    @Test
    fun bookPageOfSeveralBooks() =
        bookPanel(
            "04-several-books",
            tracks.map { if (it.id == "t2") it.copy(bookTitle = "The Harbour Year") else it },
            currentIndex = 2,
        )

    @Test
    fun playerOnAHeading() = playerPanel("05-player-on-a-heading", currentIndex = 2)

    @Test
    fun playerOnAChapter() = playerPanel("06-player-on-a-chapter", currentIndex = 3)

    private fun bookPanel(
        name: String,
        tracks: List<Chapter>,
        currentIndex: Int,
    ) = picture(name) {
        BookChaptersPanel(isOpen = true, chapters = televisionChapters(tracks, currentIndex), onPlay = {}, onClose = {})
    }

    private fun playerPanel(
        name: String,
        currentIndex: Int,
    ) {
        val numbers = ChapterNumbers.of(tracks)
        val playing = chapteredState()
        val state =
            playing.copy(
                chapter =
                    playing.chapter.copy(
                        index = currentIndex,
                        number = numbers.numberAt(currentIndex),
                        total = numbers.countAt(currentIndex),
                        title = tracks[currentIndex].title,
                    ),
                chapters =
                    tracks.mapIndexed { index, each ->
                        PlayerChapterRow(
                            index = index,
                            number = numbers.numberAt(index),
                            title = each.title,
                            startMs = each.startTime,
                            durationMs = each.duration,
                            isCurrent = index == currentIndex,
                        )
                    },
            )
        val at = PlayerProgress(0L, tracks[currentIndex].duration, 0L, tracks.sumOf { it.duration })
        picture(name) {
            ChaptersPanel(
                isOpen = true,
                state = state,
                part = PlayingPartUiState.WholeBook,
                progress = { at },
                onChapter = {},
                onClose = {},
            )
        }
    }

    private fun picture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) { RoomTheme(content = content) }
        }
        composeRule.savePicture(File(dir, "$name$look.png"))
    }

    companion object {
        private const val LARGEST = "-largest-text"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "look={0}")
        fun looks(): List<Array<Any>> = [arrayOf(""), arrayOf(LARGEST)]
    }
}
