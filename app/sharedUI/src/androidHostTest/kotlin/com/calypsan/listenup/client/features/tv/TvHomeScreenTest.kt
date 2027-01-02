package com.calypsan.listenup.client.features.tv

import androidx.compose.ui.test.KeyInjectionScope
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.input.key.Key
import com.calypsan.listenup.client.presentation.discover.DiscoverBooksUiState
import com.calypsan.listenup.client.features.home.nothingSlot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.home.finishedSlot
import com.calypsan.listenup.client.features.home.fourShelves
import com.calypsan.listenup.client.features.home.homeReady
import com.calypsan.listenup.client.features.home.nextBook
import com.calypsan.listenup.client.features.home.readyItem
import com.calypsan.listenup.client.features.home.storyAsNext
import com.calypsan.listenup.client.features.home.upNextCard
import com.calypsan.listenup.client.presentation.discover.RecentlyAddedUiState
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.HomeSlot
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Home, worked with nothing but a remote's keys. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvHomeScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val started = [readyItem("a"), readyItem("b"), readyItem("c")]
    private val recent = RecentlyAddedUiState.Ready((1..9).map { recentBook("$it") })
    private val full = books(started.map { it.bookId })
    private var content by mutableStateOf<TvHomeContent>(full)
    private var isPlaying by mutableStateOf(true)
    private var isListening by mutableStateOf(true)
    private lateinit var focus: FocusManager

    private fun books(
        ids: List<String>,
        connectivity: HomeConnectivity = HomeConnectivity.Online,
    ) = tvHomeContent(
        sources(
            homeReady(
                slot = HomeSlot.Absent,
                continueListening = ids.map { readyItem(it) },
                shelves = fourShelves(),
                connectivity = connectivity,
            ),
            recent = recent,
            others = others(listener("Theo Marsh", "t")),
        ),
    )

    private fun show(first: TvHomeContent = full) {
        content = first
        composeRule.setContent {
            focus = LocalFocusManager.current
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                RoomTheme {
                    TvHomeScreen(
                        content = content,
                        person = TvPerson("me", "Ines Varga"),
                        isPlaying = isPlaying,
                        isListening = isListening,
                        actions = actions(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun actions() =
        TvHomeActions(
            search = { calls += "search" },
            library = { calls += "library" },
            settings = { calls += "settings" },
            tryAgain = { calls += "again" },
            switchProfile = { calls += "switch" },
            leave = { calls += "leave" },
            reel =
                ReelActions(
                    play = { calls += "play $it" },
                    playWholeBook = { calls += "play whole $it" },
                    playPart = { entryId, bookTitle -> calls += "play story $entryId of $bookTitle" },
                    open = { calls += "open $it" },
                ),
            rows =
                RowActions(
                    openBook = { calls += "open $it" },
                    playPart = { entryId, bookTitle -> calls += "play story $entryId of $bookTitle" },
                    openShelf = { calls += "shelf $it" },
                    seeAllBooks = { calls += "all books" },
                    seeAllShelves = { calls += "all shelves" },
                    avatar = { userId, name, size -> NamedAvatar(userId, name, size = size) },
                ),
        )

    private fun press(vararg keys: String) = composeRule.press(*keys)

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun assertOn(spoken: String) {
        composeRule.onNode(hasContentDescription(spoken, substring = true)).assertIsFocused()
    }

    @Test
    fun `it opens on the book they were in, and OK plays it`() {
        show()
        assertOn("Book a")
        press("OK")
        calls shouldContainExactly ["play a"]
    }

    @Test
    fun `the ends of a row hold, and a row gives back its place`() {
        show()
        press("Left")
        assertOn("Book a")
        press("Right", "Right", "Right")
        assertOn("Book c")
        press("Down", "Right")
        assertOn("Recent 2")
        press("Up")
        assertOn("Book c")
        press("Down", "OK")
        calls shouldContainExactly ["open 2"]
    }

    @Test
    fun `a row goes on past the screen, to a way to see it all`() {
        show()
        press("Down")
        repeat(9) { press("Right") }
        composeRule.onNode(isFocused() and hasText("See all")).assertExists()
        press("Right")
        composeRule.onNode(isFocused() and hasText("See all")).assertExists()
        press("OK")
        calls shouldContainExactly ["all books"]
    }

    @Test
    fun `up from the books is the library, with search and the face beside it`() {
        show()
        press("Up", "OK", "Left", "OK")
        calls shouldContainExactly ["library", "search"]
        press("Down")
        assertOn("Book a")
    }

    @Test
    fun `the face opens what is theirs, and Left or Back closes it`() {
        show()
        press("Up", "Right", "OK")
        composeRule.onNodeWithText("Switch profile").assertExists()
        press("Up")
        composeRule.onNodeWithText("Stops your book and keeps your place").assertExists()
        press("Left")
        composeRule.onNodeWithText("Switch profile").assertDoesNotExist()
        assertOn("Ines Varga")
        press("OK")
        back()
        assertOn("Ines Varga")
        press("OK", "Down", "Down", "OK")
        calls shouldContainExactly ["settings"]
    }

    @Test
    fun `Back goes to the first book, and only from there leaves`() {
        show()
        press("Right", "Down", "Down", "Right")
        back()
        assertOn("Book a")
        calls shouldContainExactly []
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    fun `when the book in focus goes, another has it`() {
        show()
        press("Right")
        content = books(["a", "c"])
        composeRule.waitForIdle()
        assertOn("Book a")
    }

    @Test
    fun `while it loads the focus waits on search, and goes to the book once there is one`() {
        show(TvHomeContent.Loading)
        composeRule.onNodeWithText("Search books, authors, series…").assertIsFocused()
        content = full
        composeRule.waitForIdle()
        assertOn("Book a")
    }

    @Test
    fun `after books that went for a moment the focus is on a book again, not on search`() {
        show()
        press("Right")
        content = TvHomeContent.Loading
        composeRule.waitForIdle()
        content = books(["x", "y"])
        composeRule.waitForIdle()
        assertOn("Book x")
    }

    @Test
    fun `somebody already moving isn't pulled away when the books come`() {
        show(TvHomeContent.Loading)
        press("Right")
        content = full
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Library").assertIsFocused()
    }

    @Test
    fun `without the server it says so, and Up tries again`() {
        show(books(["a"], HomeConnectivity.ServerUnreachable))
        composeRule.onNodeWithText("Can't reach your server").assertExists()
        assertOn("Needs a connection")
        press("Up", "OK")
        calls shouldContainExactly ["again"]
        content = books(["a"])
        composeRule.waitForIdle()
        assertOn("Book a")
    }

    @Test
    fun `when Home can't load, trying again has the focus`() {
        show(TvHomeContent.Failed(InternalError()))
        composeRule.onNodeWithText("We couldn't load Home.").assertExists()
        press("OK")
        calls shouldContainExactly ["again"]
    }

    @Test
    fun `a story is spoken by its own name, where it is from and what is left of it`() {
        val story = BookPartInProgress(BookPart("bell", "The Ferryman's Bell"), percent = 45, remainingMs = 5_940_000L)
        val item = readyItem("a").run { copy(book = book.copy(title = "Low Water and Other Stories", part = story)) }
        show(tvHomeContent(sources(homeReady(HomeSlot.Absent, [item]))))
        assertOn("The Ferryman's Bell, from Low Water and Other Stories")
        assertOn("1 hour 39 minutes left")
        press("OK")
        calls shouldContainExactly ["play a"]
    }

    @Test
    fun `a story that follows a finished book is spoken by its own name, and OK plays it and not its book`() {
        show(tvHomeContent(sources(homeReady(finishedSlot(next = storyAsNext()), [readyItem("low-water")]))))
        assertOn("The Ferryman's Bell, from Low Water")
        press("OK")
        calls shouldContainExactly ["play story entry-in-low-water of Low Water"]
        press("Right", "OK")
        calls shouldContainExactly ["play story entry-in-low-water of Low Water", "play low-water"]
    }

    @Test
    fun `a whole book that follows a finished one plays as itself, and a started one goes on`() {
        show(tvHomeContent(sources(homeReady(finishedSlot(next = nextBook("wor")), [readyItem("a")]))))
        press("OK", "Right", "OK")
        calls shouldContainExactly ["play whole wor", "play a"]
    }

    @Test
    fun `a story that is up next is spoken by its own name and where it is from`() {
        val story = upNextCard(title = "Low Water", story = "The Ferryman's Bell")
        show(tvHomeContent(sources(homeReady(HomeSlot.Absent, [readyItem("a")], upNext = [story]))))
        press("Down")
        assertOn("The Ferryman's Bell, from Low Water")
        press("OK")
        calls shouldContainExactly ["play story entry-of-ultimate of Low Water"]
    }

    @Test
    fun `a story that is up next and was left halfway says how far it was heard`() {
        val story = upNextCard(title = "Low Water", story = "The Ferryman's Bell", percent = 45)
        show(tvHomeContent(sources(homeReady(HomeSlot.Absent, [readyItem("a")], upNext = [story]))))
        press("Down")
        assertOn("The Ferryman's Bell, from Low Water, 45 percent listened")
    }

    @Test
    fun `holding OK on a story that is up next opens its book, and a book that is up next opens`() {
        val cards = [upNextCard(title = "Low Water", story = "The Ferryman's Bell"), upNextCard(orderId = "other")]
        show(tvHomeContent(sources(homeReady(HomeSlot.Absent, [readyItem("a")], upNext = cards))))
        press("Down")
        composeRule.onNode(isFocused()).performSemanticsAction(SemanticsActions.OnLongClick)
        press("Right", "OK")
        calls shouldContainExactly ["open next-in-ultimate", "open next-in-other"]
    }

    @Test
    fun `with nothing started OK plays a story, and opens a book to see first what it is`() {
        val fresh = DiscoverBooksUiState.Ready([freshBook("x")])
        show(tvHomeContent(sources(homeReady(nothingSlot(storyAsNext()), []), fresh = fresh)))
        press("OK", "Right", "OK")
        calls shouldContainExactly ["play story entry-in-low-water of Low Water", "open x"]
    }

    private fun showStory() {
        val story = upNextCard(title = "Low Water", story = "The Ferryman's Bell")
        show(tvHomeContent(sources(homeReady(HomeSlot.Absent, [readyItem("a")], upNext = [story]))))
        press("Down")
        assertOn("The Ferryman's Bell")
    }

    private fun rests() {
        isPlaying = false
        isListening = false
        composeRule.waitForIdle()
    }

    private fun playKey(gesture: KeyInjectionScope.() -> Unit) {
        composeRule.onNode(isRoot()).performKeyInput(gesture)
        composeRule.waitForIdle()
    }

    @Test
    fun `the Play key plays the story in focus, and is the player's own on any other card or while something plays`() {
        showStory()
        press("Play")
        calls shouldContainExactly []
        rests()
        press("Play")
        calls shouldContainExactly ["play story entry-of-ultimate of Low Water"]
        press("Up", "Play")
        calls shouldContainExactly ["play story entry-of-ultimate of Low Water"]
    }

    @Test
    fun `a Play key that pauses what plays starts no story, however long it is held`() {
        showStory()
        playKey { keyDown(Key.MediaPlayPause) }
        // The player pauses as the key goes down.
        rests()
        playKey { advanceEventTime(HELD_MS) }
        playKey { keyUp(Key.MediaPlayPause) }
        calls shouldContainExactly []
    }

    @Test
    fun `a Play key held on a story plays it once`() {
        showStory()
        rests()
        playKey { keyDown(Key.MediaPlayPause) }
        playKey { advanceEventTime(HELD_MS) }
        calls shouldContainExactly []
        playKey { keyUp(Key.MediaPlayPause) }
        calls shouldContainExactly ["play story entry-of-ultimate of Low Water"]
    }

    @Test
    fun `a Play key let go of elsewhere leaves nothing behind for the next press`() {
        showStory()
        rests()
        playKey { keyDown(Key.MediaPlayPause) }
        composeRule.runOnIdle { focus.clearFocus(force = true) }
        playKey { keyUp(Key.MediaPlayPause) }
        isListening = true
        press("Down")
        assertOn("The Ferryman's Bell")
        press("Play")
        calls shouldContainExactly []
    }

    @Test
    fun `while another book buffers the Play key is the player's own`() {
        showStory()
        isPlaying = false
        composeRule.waitForIdle()
        press("Play")
        calls shouldContainExactly []
    }
}

/** Long enough for a key to go down again several times. */
private const val HELD_MS = 800L
