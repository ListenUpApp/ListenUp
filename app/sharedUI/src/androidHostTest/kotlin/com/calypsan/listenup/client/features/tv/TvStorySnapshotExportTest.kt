package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.home.finishedSlot
import com.calypsan.listenup.client.features.home.homeReady
import com.calypsan.listenup.client.features.home.readyItem
import com.calypsan.listenup.client.features.home.storyAsNext
import com.calypsan.listenup.client.features.nowplaying.NO_COVER
import com.calypsan.listenup.client.features.rest.RestingBook
import com.calypsan.listenup.client.features.rest.RestingScreen
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.presentation.bookdetail.PrimaryAction
import com.calypsan.listenup.client.presentation.discover.RecentlyAddedUiState
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.client.presentation.player.FinishedInfo
import com.calypsan.listenup.client.presentation.player.PartEdge
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartLeft
import com.calypsan.listenup.client.presentation.player.PickedPart
import com.calypsan.listenup.client.presentation.player.PlayerOverlay
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.core.BookId
import java.io.File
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

private const val ORDER = "Saltmarsh, in story order"
private const val DESCRIPTION = "Seven stories from one stretch of coast, told over a single winter."

/** How bright a dot of the page is where words stand on it. */
private const val WORDS = 0.5f

/**
 * Renders a television's pages while one story of a collection plays on its own. Off unless LU_SNAPSHOT_DIR names a
 * directory, so it never runs in CI.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
@RunWith(ParameterizedRobolectricTestRunner::class)
class TvStorySnapshotExportTest(
    private val look: String,
) {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export a story on a television", !dir.isNullOrBlank())
        if (look == LARGEST) RuntimeEnvironment.setFontScale(1.3f)
    }

    @Test
    fun player() = player("01-player", PlayingPartUiState.Playing(story()))

    @Test
    fun playerLongName() = player("02-player-long-name", PlayingPartUiState.Playing(story(LONG_STORY)))

    @Test
    fun playerNamedLikeTheBook() =
        player(
            "03-player-named-like-the-book",
            PlayingPartUiState.Playing(story()),
            collection(title = "The Ferryman's Bell"),
        )

    @Test
    fun playerLastChapter() =
        player(
            "04-player-end-of-this-part",
            PlayingPartUiState.Playing(story()),
            collection(current = 13),
            keys = ["Down", "Left"],
        )

    @Test
    fun endWithNext() = end("05-end-next", storyEnded())

    @Test
    fun endWithABookNext() = end("06-end-next-is-a-book", storyEnded(next = nextStory(partName = null, title = "Maps of the Interior")))

    @Test
    fun endLongName() = end("07-end-long-name", storyEnded(name = LONG_STORY))

    @Test
    fun endOfTheOrder() = end("08-end-last-in-order", storyEnded(next = null, completedOrder = ORDER))

    @Test
    fun endNotFollowed() = end("09-end-order-not-followed", storyEnded(next = null))

    @Test
    fun endOfTheBook() =
        end("10-end-only-the-books-end-follows", storyEnded(next = null, completedOrder = ORDER, book = PartEndedBook.Over))

    @Test
    fun everyPartHeard() = end("11-end-every-part-heard", storyEnded(book = PartEndedBook.MarkFinished))

    @Test
    fun everyPartHeardNothingNext() =
        end(
            "12-end-every-part-heard-nothing-next",
            storyEnded(next = null, completedOrder = ORDER, book = PartEndedBook.MarkFinished),
        )

    @Test
    fun markedAsFinished() = end("13-end-marked-as-finished", storyEnded(book = PartEndedBook.MarkedFinished), keys = ["Right"])

    @Test
    fun sleepTimer() = end("14-end-sleep-timer", storyEnded(isTimerUp = true))

    @Test
    fun chapters() = player("15-chapters", PlayingPartUiState.Playing(story(), canComeBack = true), overlay = PlayerOverlay.ChapterPicker)

    @Test
    fun chaptersHeading() =
        player(
            "16-chapters-heading",
            PlayingPartUiState.Playing(story(), canComeBack = true),
            overlay = PlayerOverlay.ChapterPicker,
            keys = ["Up", "Up", "Up"],
        )

    @Test
    fun chaptersOutside() =
        player(
            "17-chapters-leaving",
            PlayingPartUiState.Playing(story(), canComeBack = true),
            overlay = PlayerOverlay.ChapterPicker,
            keys = ["Down", "Down", "Down", "Down"],
        )

    @Test
    fun chaptersLongName() =
        player(
            "18-chapters-long-name",
            PlayingPartUiState.Playing(story(LONG_STORY), canComeBack = true),
            collection(current = 8),
            overlay = PlayerOverlay.ChapterPicker,
            keys = ["Up"],
        )

    @Test
    fun wayBack() = player("19-way-back", left("The Ferryman's Bell"), collection(current = 15), keys = ["Down"])

    @Test
    fun wayBackLongName() = player("20-way-back-long-name", left(LONG_STORY), collection(current = 15), keys = ["Down"])

    @Test
    fun home() = home("21-home", "The Ferryman's Bell")

    @Test
    fun homeLongName() = home("22-home-long-name", LONG_STORY)

    @Test
    fun homeAfterABook() =
        picture("28-home-story-next-after-a-book") {
            HomePage(homeReady(finishedSlot(next = storyAsNext()), [readyItem("low-water"), readyItem("b")]))
        }

    @Test
    fun endOfABook() {
        val finished = FinishedInfo(null, null, 46_800_000L, yourHalfStars = 8, nextBook = storyAsNext())
        player("29-end-of-a-book-story-next", PlayingPartUiState.WholeBook, endedCollection().copy(finished = finished))
    }

    @Test
    fun placeThatWouldBeLost() =
        picture("30-place-that-would-be-lost") {
            Player(PlayingPartUiState.Ended(storyEnded()), endedCollection(), PlayerOverlay.None, isCovered = true)
            TvLostPlacePanel(askingAbout("The Heron's Alibi"))
        }

    @Test
    fun placeThatWouldBeLostLongName() =
        picture("31-place-that-would-be-lost-long-name") {
            Player(PlayingPartUiState.Ended(storyEnded()), endedCollection(), PlayerOverlay.None, isCovered = true)
            TvLostPlacePanel(askingAbout(LONG_STORY))
        }

    private fun askingAbout(story: String) =
        TvStoryStarter { _, _ -> }.apply {
            start("alibi", bookTitle = "Low Water and Other Stories")
            ask(lostPlace("alibi", story))
        }

    @Test
    fun bookPage() =
        picture("23-book-page", then = ::waitForTheDescription) {
            TvBookScreen(
                content =
                    TvBookContent(
                        book = collection().book.onTelevision(),
                        narrators = "Tomas Verrin",
                        narratedByAi = false,
                        durationMs = 43_200_000L,
                        series = null,
                        description = DESCRIPTION,
                        year = 1911,
                        people = [],
                        progress = 0.42f,
                        leftMs = 24_000_000L,
                        picked = PickedPart("The Ferryman's Bell", leftMs = 5_940_000L),
                        isFinished = false,
                        action = PrimaryAction.Resume,
                        chapters = [],
                    ),
                shelves = [],
                actions =
                    TvBookActions(
                        play = {},
                        playFrom = {},
                        tryAgain = {},
                        openBook = {},
                        openPerson = {},
                        shelves = TvShelfActions(put = {}, takeOff = {}, hasFailed = false, seen = {}),
                    ),
                frame = TvPageFrame(playing = null, isCovered = false, leave = {}),
            )
        }

    @Test
    fun skipToTheEnd() =
        picture("24-skip-to-the-end", then = {
            composeRule.mainClock.autoAdvance = false
            composeRule.onNode(isRoot()).performKeyInput { pressKey(Key.MediaFastForward) }
            composeRule.mainClock.advanceTimeBy(500)
        }) {
            TvMediaKeys(
                book = collection(),
                onSkip = {},
                endReached = { TvEndReached("The Ferryman's Bell", PartEdge.End, isOnScreen = false) },
            ) { HomePage("The Ferryman's Bell") }
        }

    @Test
    fun steppedBack() =
        picture("25-player-stepped-back", then = {
            composeRule.mainClock.advanceTimeBy(12_000)
        }) { Player(PlayingPartUiState.Playing(story()), collection(), PlayerOverlay.None) }

    @Test
    fun screensaver() {
        composeRule.mainClock.autoAdvance = false
        picture("26-screensaver", then = { composeRule.mainClock.advanceTimeBy(5_000) }) {
            RestingScreen(
                book =
                    RestingBook(
                        id = "low-water",
                        title = "Low Water and Other Stories",
                        coverPath = NO_COVER,
                        coverHash = null,
                        timeLeft = { 99.minutes },
                        part = "The Ferryman's Bell",
                    ),
                onWake = {},
            )
        }
    }

    /** It is parsed in the background, which the rule doesn't wait for, and only its pixels say that it is there. */
    private fun waitForTheDescription() {
        val row = composeRule.onNodeWithContentDescription(DESCRIPTION, substring = true)
        composeRule.waitUntil(timeoutMillis = 20_000) {
            val picture = row.captureToImage().toPixelMap()
            // "More" stands at the far end.
            (0 until picture.width / 2).any { x ->
                (0 until picture.height).any { y -> picture[x, y].luminance() > WORDS }
            }
        }
    }

    private fun left(name: String) = PlayingPartUiState.Left(PartLeft(BookId("low-water"), name, chapterNumber = 11))

    private fun end(
        name: String,
        ended: PartEnded,
        keys: List<String> = [],
    ) = player(name, PlayingPartUiState.Ended(ended), endedCollection(), keys = keys)

    private fun player(
        name: String,
        part: PlayingPartUiState,
        state: PlayerUiState.Loaded = collection(),
        overlay: PlayerOverlay = PlayerOverlay.None,
        keys: List<String> = [],
    ) = picture(name, then = { if (keys.isNotEmpty()) composeRule.press(*keys.toTypedArray()) }) {
        Player(part, state, overlay)
    }

    private fun home(
        name: String,
        story: String,
    ) = picture(name) { HomePage(story) }

    private fun picture(
        name: String,
        then: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                RoomTheme {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) { content() }
                }
            }
        }
        if (composeRule.mainClock.autoAdvance) composeRule.waitForIdle()
        then()
        composeRule.savePicture(File(dir, "$name$look.png"))
    }

    companion object {
        private const val LARGEST = "-largest-text"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "look={0}")
        fun looks(): List<Array<Any>> = [arrayOf(""), arrayOf(LARGEST)]
    }
}

@Composable
private fun Player(
    part: PlayingPartUiState,
    state: PlayerUiState.Loaded,
    overlay: PlayerOverlay,
    isCovered: Boolean = false,
) {
    TvPlayerScreen(state, part, { state.twelveMinutesIn() }, null, overlay, noTvActions, isCovered)
}

@Composable
private fun HomePage(story: String) {
    val item =
        readyItem("a").run {
            val part = BookPartInProgress(BookPart("bell", story), percent = 45, remainingMs = 5_940_000L)
            copy(book = book.copy(title = "Low Water and Other Stories", part = part))
        }
    HomePage(homeReady(HomeSlot.Absent, [item, readyItem("b"), readyItem("c")]))
}

@Composable
private fun HomePage(home: HomeUiState.Ready) {
    TvHomeScreen(
        content =
            tvHomeContent(
                sources(
                    home,
                    recent = RecentlyAddedUiState.Ready((1..9).map { recentBook("$it") }),
                ),
            ),
        person = TvPerson("me", "Ines Varga"),
        isPlaying = false,
        actions =
            TvHomeActions(
                search = {},
                library = {},
                settings = {},
                tryAgain = {},
                switchProfile = {},
                leave = {},
                reel = ReelActions(play = {}, playWholeBook = {}, playPart = { _, _ -> }, open = {}),
                rows =
                    RowActions(
                        openBook = {},
                        playPart = { _, _ -> },
                        openShelf = {},
                        seeAllBooks = {},
                        seeAllShelves = {},
                        avatar = { _, _, _ -> },
                    ),
            ),
    )
}
