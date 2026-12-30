package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.features.bookdetail.components.BookOrderLines
import com.calypsan.listenup.client.features.home.storyAsNext
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.features.tv.LONG_STORY
import com.calypsan.listenup.client.features.tv.collection
import com.calypsan.listenup.client.features.tv.endedCollection
import com.calypsan.listenup.client.features.tv.story
import com.calypsan.listenup.client.features.tv.storyEnded
import com.calypsan.listenup.client.features.tv.twelveMinutesIn
import com.calypsan.listenup.client.presentation.player.FinishedInfo
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartLeft
import com.calypsan.listenup.client.presentation.player.PartListened
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.testing.LARGEST_FONT_SCALE
import com.calypsan.listenup.core.BookId
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the player on a phone and a tablet while one story of a collection plays, and once it has ended. Off unless
 * LU_SNAPSHOT_DIR names a directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-xhdpi")
@RunWith(ParameterizedRobolectricTestRunner::class)
class PlayerPartSnapshotExportTest(
    private val look: String,
) {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export the player with a story", !dir.isNullOrBlank())
        if (look == LARGEST) RuntimeEnvironment.setFontScale(LARGEST_FONT_SCALE)
    }

    private fun export(
        name: String,
        then: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        composeRule.showForPicture(isDark = look == DARK, content)
        composeRule.waitForIdle()
        then()
        composeRule.savePicture(File(dir, "$name$look.png"))
    }

    private fun player(
        name: String,
        part: PlayingPartUiState = PlayingPartUiState.Playing(story()),
        state: PlayerUiState.Loaded = collection(),
        then: () -> Unit = {},
    ) = export(name, then) { NowPlayingWithPart(part = part, state = state) }

    private fun end(
        name: String,
        ended: PartEnded = storyEnded(),
        state: PlayerUiState.Loaded = endedCollection(),
        scrollTo: String = "Play next",
    ) = player(name, PlayingPartUiState.Ended(ended.copy(listened = lastWeek())), state) {
        val button = composeRule.onNodeWithText(scrollTo)
        if (!button.isDisplayed()) button.performScrollTo()
    }

    private fun lastWeek(): PartListened {
        val now = Clock.System.now()
        return PartListened((now - 6.days).toEpochMilliseconds(), now.toEpochMilliseconds())
    }

    @Test
    fun playing() = player("player-1-phone")

    @Test
    @Config(qualifiers = TABLET)
    fun playingTablet() = player("player-1-tablet")

    @Test
    fun namedLikeTheBook() = player("player-2-named-like-the-book-phone", state = collection(title = "The Ferryman's Bell"))

    @Test
    fun longName() = player("player-3-long-name-phone", PlayingPartUiState.Playing(story(LONG_STORY)))

    @Test
    fun left() =
        player(
            "player-4-left-phone",
            PlayingPartUiState.Left(PartLeft(BookId("low-water"), "The Ferryman's Bell", chapterNumber = 11)),
            collection(current = 2),
        )

    @Test
    fun chapters() =
        export(
            "player-5-chapters-phone",
            then = {
                composeRule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Show all chapters"))
            },
        ) { ChaptersSheet() }

    @Test
    fun allChapters() =
        export(
            "player-5-chapters-all-phone",
            then = {
                val list = composeRule.onAllNodes(hasScrollAction()).onFirst()
                list.performScrollToNode(hasText("Show all chapters"))
                composeRule.onNodeWithText("Show all chapters").performClick()
            },
        ) { ChaptersSheet() }

    @Composable
    private fun ChaptersSheet() =
        ChapterPickerSheet(
            chapters = collection().chapters,
            playingLeft = { 18.minutes },
            onChapterSelected = {},
            onDismiss = {},
            part = PlayingPartUiState.Playing(story(), canComeBack = true),
        )

    @Test
    fun ended() = end("player-6-end-phone")

    @Test
    @Config(qualifiers = TABLET)
    fun endedTablet() = end("player-6-end-tablet")

    @Test
    fun endedNamedLikeTheBook() =
        end(
            "player-7-end-named-like-the-book-phone",
            state = endedCollection().run { copy(book = book.copy(title = "The Ferryman's Bell")) },
        )

    @Test
    fun bookEndedWithAStoryNext() = bookEnded("player-12-book-end-story-next-phone", isScrolled = true)

    @Test
    @Config(qualifiers = TABLET)
    fun bookEndedWithAStoryNextTablet() = bookEnded("player-12-book-end-story-next-tablet")

    private fun bookEnded(
        name: String,
        isScrolled: Boolean = false,
    ) {
        val heard = lastWeek()
        val finished =
            FinishedInfo(
                finishedAtMs = heard.finishedAtMs,
                startedAtMs = heard.startedAtMs,
                durationMs = 46_800_000L,
                yourHalfStars = 8,
                nextBook = storyAsNext(),
            )
        player(name, PlayingPartUiState.WholeBook, endedCollection().copy(finished = finished)) {
            if (isScrolled) composeRule.onNodeWithText("Listen again").performScrollTo()
        }
    }

    @Test
    fun everyPartHeard() =
        end(
            "player-8-every-story-heard-phone",
            storyEnded(book = PartEndedBook.MarkFinished),
            scrollTo = "Mark the book as finished",
        )

    @Test
    fun marked() = end("player-9-marked-finished-phone", storyEnded(book = PartEndedBook.MarkedFinished), scrollTo = "Undo")

    @Test
    fun lastInOrder() =
        end(
            "player-10-last-in-order-phone",
            storyEnded(next = null, completedOrder = "Saltmarsh, in story order", book = PartEndedBook.Over),
            scrollTo = "Listen again",
        )

    @Test
    fun miniPlayerAndBookPage() =
        export("player-11-mini-player-and-book-page-lines-phone") {
            CompositionLocalProvider(
                LocalPlayerPart provides PlayerPart(PlayingPartUiState.Playing(story()), PartLog().actions),
            ) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(32.dp)) {
                    NowPlayingBar(
                        state = collection(),
                        progress = { collection().twelveMinutesIn() },
                        isExpanded = false,
                        onTap = {},
                        onPrimary = {},
                        onSkipBack = {},
                        onKeepListening = {},
                        skipBackwardSec = 10,
                    )
                    Column(Modifier.padding(16.dp)) {
                        BookOrderLines(
                            lines =
                                [
                                    BookOrderLine(
                                        orderId = "saltmarsh",
                                        orderName = "Saltmarsh, in story order",
                                        number = 3,
                                        total = 7,
                                        seriesId = "marsh",
                                        parts = ["The Ferryman's Bell", "The Heron's Alibi", "Two Keys", "Marram"],
                                    ),
                                ],
                            others = [],
                            onSeriesClick = {},
                            onOpenOthers = {},
                            centered = true,
                        )
                    }
                }
            }
        }

    companion object {
        private const val TABLET = "w1280dp-h800dp-land-xhdpi"
        private const val DARK = "-dark"
        private const val LARGEST = "-largest-text"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "look={0}")
        fun looks(): List<Array<Any>> = [arrayOf(""), arrayOf(DARK), arrayOf(LARGEST)]
    }
}
