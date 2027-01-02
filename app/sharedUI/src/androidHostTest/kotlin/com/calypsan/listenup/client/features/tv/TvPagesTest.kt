package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.home.fourShelves
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.contributordetail.ContributorBooksUiState
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.contributordetail.RoleSection
import com.calypsan.listenup.client.presentation.player.PickedPart
import com.calypsan.listenup.client.presentation.bookdetail.PrimaryAction
import com.calypsan.listenup.core.ContributorId
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlin.time.Duration
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Past the first repeat of a held key, and short of the second leap. */
private const val HELD_LONG_ENOUGH_TO_REPEAT = 520L

/** A book's page and the pages books are found on, worked with nothing but a remote's keys. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvPagesTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private var isSignedOut = false
    private var content by mutableStateOf(book())
    private var shelves by mutableStateOf([shelf("a", hasBook = true), shelf("b", hasBook = false)])
    private val playing = TvNowPlaying(tvBook("other"), isPlaying = true, open = { calls += "player" })

    private fun tvBook(id: String) =
        TvBook(id = id, title = "Book $id.", authors = "An Author", coverPath = "/tmp/cover-$id.webp", coverHash = null)

    private fun shelf(
        id: String,
        hasBook: Boolean,
    ) = TvShelfChoice(id = id, name = "Shelf $id.", bookCount = 3, hasBook = hasBook)

    private fun chapter(number: Int) =
        ChapterUiModel(
            id = "$number",
            title = "Chapter $number.",
            duration = "10m",
            imageUrl = null,
            isCurrent = number == 3,
            startMs = number * 1_000L,
            durationMs = 600_000L,
        )

    private fun book(
        action: PrimaryAction = PrimaryAction.Play,
        description: String? = "A short description.",
        others: Int = 4,
    ) = TvBookContent(
        book = tvBook("this"),
        narrators = "A Narrator",
        narratedByAi = false,
        durationMs = 3_600_000L,
        series =
            TvBookSeries(
                name = "The Series",
                number = "1",
                total = others + 1,
                others = (2..others + 1).map { TvCell(tvBook("$it"), TvUnder.Place("$it")) },
            ),
        description = description,
        year = 1890,
        people = [TvCredit("w", "The Writer", isNarrator = false), TvCredit("r", "The Reader", isNarrator = true)],
        progress = null,
        leftMs = null,
        isFinished = false,
        action = action,
        chapters = (1..30).map { TvBookChapter(chapter(it), number = it) },
    )

    private fun frame(playing: TvNowPlaying? = null) = TvPageFrame(playing = playing, isCovered = false, leave = { calls += "leave" })

    private fun show(page: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                RoomTheme { WithSession(isSignedOut, onSignIn = { calls += "sign in" }, page = page) }
            }
        }
        composeRule.waitForIdle()
    }

    private fun showBook(
        first: TvBookContent = book(),
        playing: TvNowPlaying? = null,
    ) {
        content = first
        show {
            TvBookScreen(
                content = content,
                shelves = shelves,
                actions =
                    TvBookActions(
                        play = { calls += "play" },
                        playFrom = { calls += "from $it" },
                        tryAgain = { calls += "again" },
                        openBook = { calls += "book $it" },
                        openPerson = { calls += "person ${it.name}" },
                        shelves =
                            TvShelfActions(
                                put = { calls += "put $it" },
                                takeOff = { calls += "off $it" },
                                hasFailed = false,
                                seen = {},
                            ),
                    ),
                frame = frame(playing),
            )
        }
    }

    private fun press(vararg keys: String) = composeRule.press(*keys)

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun assertOn(spoken: String) {
        composeRule.onNode(hasContentDescription(spoken, substring = true)).assertIsFocused()
    }

    private fun assertOnText(text: String) {
        composeRule.onNode(hasText(text, substring = true) and isFocused()).assertExists()
    }

    @Test
    fun `signed out, a book says so, and Sign in is one step above Play`() {
        isSignedOut = true
        showBook()
        assertOnText("Play")
        composeRule.onNodeWithText("sign in to sync", substring = true, ignoreCase = true).assertExists()
        press("Up")
        assertOnText("Sign in")
        press("OK", "Down")
        assertOnText("Play")
        calls shouldContainExactly ["sign in"]
    }

    @Test
    fun `a book opens on Play`() {
        showBook()
        assertOnText("Play")
        press("OK")
        calls shouldContainExactly ["play"]
    }

    @Test
    fun `a book read by an AI voice says so where a narrator's name would stand`() {
        showBook(book().copy(narrators = null, narratedByAi = true, durationMs = 5_400_000L))
        composeRule.onNodeWithText("Narrated by AI · 1h 30m").assertExists()
    }

    @Test
    fun `down goes to the description and then to the series, and back returns to Play`() {
        showBook()
        press("Down")
        assertOn("A short description.")
        press("Down", "Right")
        assertOn("Book 3.")
        back()
        assertOnText("Play")
        calls.shouldBeEmpty()
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    fun `without a connection OK asks again, and plays the moment it can`() {
        showBook(book(PrimaryAction.UnavailableOffline))
        composeRule.onNodeWithText("Can't reach your server").assertExists()
        assertOnText("Try again")
        press("OK")
        calls shouldContainExactly ["again"]
        content = book()
        composeRule.waitForIdle()
        calls shouldContainExactly ["again", "play"]
    }

    @Test
    fun `asking again says that it looks for the server, and after a while that there is still none`() {
        showBook(book(PrimaryAction.UnavailableOffline))
        composeRule.mainClock.autoAdvance = false
        press("OK")
        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.onNodeWithText("Looking for your server").assertExists()
        composeRule.mainClock.advanceTimeBy(15_000L)
        composeRule.onNodeWithText("Can't reach your server").assertExists()
    }

    @Test
    fun `once the page says that there is no server, one that comes back later starts nothing by itself`() {
        showBook(book(PrimaryAction.UnavailableOffline))
        composeRule.mainClock.autoAdvance = false
        press("OK")
        composeRule.mainClock.advanceTimeBy(16_000L)
        composeRule.onNodeWithText("Can't reach your server").assertExists()
        content = book()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertOnText("Play")
        calls shouldContainExactly ["again"]
    }

    @Test
    fun `asking again starts the time again`() {
        showBook(book(PrimaryAction.UnavailableOffline))
        composeRule.mainClock.autoAdvance = false
        press("OK")
        composeRule.mainClock.advanceTimeBy(10_000L)
        press("OK")
        composeRule.mainClock.advanceTimeBy(10_000L)
        content = book()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        calls shouldContainExactly ["again", "again", "play"]
    }

    @Test
    fun `somebody who went on to something else isn't surprised by it playing`() {
        showBook(book(PrimaryAction.UnavailableOffline))
        press("OK", "Right")
        content = book()
        composeRule.waitForIdle()
        calls shouldContainExactly ["again"]
    }

    @Test
    fun `chapters open on the one they are in, and OK plays from there`() {
        showBook()
        press("Right", "OK")
        assertOn("Chapter 3.")
        press("Down", "OK")
        calls shouldContainExactly ["from 4000"]
        assertOnText("Chapters")
    }

    @Test
    fun `a track that is its part's heading is one stop, spoken as on the phone, and OK plays it`() {
        showBook(book().copy(chapters = foldedChapters(currentIndex = 0)))
        press("Right", "OK")
        assertOn("Play from chapter 1: Opening Credits")
        composeRule.onNodeWithText("Part One: The Harbour").assertExists()
        press("Down")
        assertOn("Play from Part One: The Harbour, 1 chapter, 21 minutes")
        press("Down")
        assertOn("Play from chapter 2: A Borrowed Boat")
        press("Up", "OK")
        calls shouldContainExactly ["from 60000"]
    }

    @Test
    fun `a part whose first chapter has a name of its own is a heading the focus passes over`() {
        showBook(book().copy(chapters = foldedChapters(currentIndex = 2)))
        press("Right", "OK")
        composeRule.onNodeWithContentDescription("Part Two: The Crossing, 2 chapters, 40 minutes").assertExists()
        press("Down")
        assertOn("Play from chapter 3: Lamplight")
        press("Down")
        assertOn("Play from chapter 4: Salt and Iron")
    }

    @Test
    fun `in a part's own track the chapters open on its heading`() {
        showBook(book().copy(chapters = foldedChapters(currentIndex = 1)))
        press("Right", "OK")
        assertOn("Play from Part One: The Harbour")
    }

    @Test
    fun `going up to the first chapter brings what stands over it back`() {
        val omnibus =
            List(24) { track("t$it", "Chapter $it.") }.mapIndexed { i, each ->
                if (i == 0) each.copy(bookTitle = "Book One", partTitle = "Winter") else each
            }
        showBook(book().copy(chapters = televisionChapters(omnibus, currentIndex = 9)))
        press("Right", "OK")
        assertOn("Chapter 9.")
        repeat(9) { press("Up") }
        assertOn("Chapter 0.")
        composeRule.onNodeWithText("Book One").assertIsDisplayed()
    }

    @Test
    fun `held Down goes by ten chapters, not counting headings`() {
        val marked =
            List(60) { track("t$it", "Chapter $it.") }.mapIndexed { i, each -> if (i % 5 == 0) each.copy(partTitle = "Part $i") else each }
        showBook(book().copy(chapters = televisionChapters(marked, currentIndex = 1)))
        press("Right", "OK")
        assertOn("Chapter 1.")
        composeRule.onNode(isRoot()).performKeyInput { keyDown(Remote.getValue("Down")) }
        // The list measures how long the key is held on the real clock.
        Thread.sleep(2_100)
        composeRule.onNode(isRoot()).performKeyInput {
            advanceEventTime(HELD_LONG_ENOUGH_TO_REPEAT)
            keyUp(Remote.getValue("Down"))
        }
        composeRule.waitForIdle()
        assertOn("Chapter 12.")
    }

    @Test
    fun `a shelf is put on and taken off, and the panel stays`() {
        showBook()
        press("Right", "Right", "OK")
        composeRule.onNode(hasContentDescription("Shelf a.", substring = true)).assertIsOn()
        composeRule.onNode(hasContentDescription("Shelf b.", substring = true)).assertIsOff()
        press("OK", "Down", "OK")
        calls shouldContainExactly ["off a", "put b"]
        assertOn("Shelf b.")
        back()
        assertOnText("Add to shelf")
    }

    @Test
    fun `without shelves the panel says where to make one, and OK closes it`() {
        shelves = []
        showBook()
        press("Right", "Right", "OK")
        assertOnText("You don't have any shelves")
        press("OK")
        assertOnText("Add to shelf")
    }

    @Test
    fun `more leads to who wrote it and who read it`() {
        showBook()
        press("Down", "OK")
        assertOnText("The Writer")
        press("Down", "OK")
        calls shouldContainExactly ["person The Reader"]
    }

    @Test
    fun `a long description goes by before the names are reached`() {
        showBook(book(description = (1..60).joinToString("\n\n") { "Paragraph $it of a very long description." }))
        press("Down", "OK")
        // The Markdown renderer parses off the main thread: the text takes the focus once it is drawn.
        val text = hasText("Paragraph 1 of", substring = true) and isFocused()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(text).fetchSemanticsNodes().isNotEmpty()
        }
        press("Down", "Down", "Down")
        composeRule.onNode(text).assertExists()
        repeat(40) { press("Down") }
        assertOnText("The Reader")
    }

    @Test
    fun `the playing book is one up from the buttons`() {
        showBook(playing = playing)
        press("Up")
        assertOn("Now playing: Book other.")
        press("OK", "Down")
        calls shouldContainExactly ["player"]
        assertOnText("Play")
    }

    @Test
    fun `a book whose series goes away leaves the focus on the page`() {
        showBook()
        press("Down", "Down")
        assertOn("Book 2.")
        content = book(others = 0)
        composeRule.waitForIdle()
        assertOnText("Play")
    }

    @Test
    fun `a book far along the series that goes leaves the focus on what stands there now`() {
        showBook(book(others = 12))
        press("Down", "Down", "Right", "Right", "Right", "Right", "Right", "Right", "Right", "Right")
        assertOn("Book 10.")
        val series = checkNotNull(content.series)
        content = content.copy(series = series.copy(others = series.others.filter { it.book.id != "10" }))
        composeRule.waitForIdle()
        composeRule.assertFocusInView(hasContentDescription("Book 11.", substring = true))
    }

    @Test
    fun `a series put in another order keeps the focus on the same book`() {
        showBook(book(others = 12))
        press("Down", "Down", "Right", "Right", "Right", "Right", "Right", "Right", "Right", "Right")
        val series = checkNotNull(content.series)
        content = content.copy(series = series.copy(others = series.others.reversed()))
        composeRule.waitForIdle()
        composeRule.assertFocusInView(hasContentDescription("Book 10.", substring = true))
    }

    private fun showGrid(
        count: Int,
        start: String? = null,
    ) {
        val cells = (1..count).map { TvCell(tvBook("$it"), TvUnder.Place("$it")) }
        show {
            val layout = bookGrid(count)
            TvGridPage(
                header = TvPageHeader("The Series", "$count books"),
                items = cells,
                keys = cells.map { it.book.id },
                layout = layout,
                frame = frame(playing),
                start = start,
            ) { cell, modifier ->
                BookCell(cell, size = layout.cellWidth, onClick = { calls += "book ${cell.book.id}" }, modifier = modifier)
            }
        }
    }

    @Test
    fun `a series begins on the next book to hear, however far down`() {
        showGrid(40, start = "33")
        assertOn("Book 33.")
        press("OK")
        back()
        calls shouldContainExactly ["book 33", "leave"]
    }

    @Test
    fun `back from far down goes to where it began first`() {
        showGrid(40)
        press("Down", "Down", "Down", "Down")
        assertOn("Book 21.")
        back()
        assertOn("Book 1.")
        calls.shouldBeEmpty()
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    fun `up from the first row is the playing book`() {
        showGrid(8)
        press("Up")
        assertOn("Now playing")
        press("Down")
        assertOn("Book 1.")
    }

    private fun showPerson(roles: List<RoleSection>) {
        val person =
            ContributorDetailUiState.Ready(
                contributor = Contributor(id = ContributorId("fenwick"), name = "Odile Fenwick"),
                roleSections = roles,
                bookProgress = emptyMap(),
                bookCreditedAs = emptyMap(),
                series = [],
                bookCount = 0,
                totalDuration = Duration.ZERO,
                isDeleting = false,
                deleteError = null,
            )
        show {
            TvPersonPage(
                picture = null,
                state = booksOf(person, role = null, books = ContributorBooksUiState.Idle),
                frame = frame(),
                openBook = {},
                tryAgain = {},
            )
        }
    }

    @Test
    fun `somebody who did nothing here has no books, rather than a page that never comes`() {
        showPerson(roles = [])
        composeRule.onNodeWithText("Odile Fenwick").assertExists()
        composeRule.onNodeWithText("No books yet").assertExists()
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    fun `somebody's books are waited for once it is known what they did`() {
        showPerson(roles = [RoleSection(role = "author", displayName = "Author", bookCount = 1, previewBooks = [])])
        composeRule.onNodeWithText("No books yet").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Loading").assertExists()
    }

    @Test
    fun `shelves open with OK, and without any there is a way to the library`() {
        var mine by mutableStateOf(fourShelves())
        show {
            TvShelvesPage(
                shelves = mine,
                frame = frame(),
                openShelf = { calls += "shelf" },
                openLibrary = { calls += "library" },
            )
        }
        press("OK")
        mine = []
        composeRule.waitForIdle()
        assertOnText("Browse the Library")
        press("OK")
        calls shouldContainExactly ["shelf", "library"]
    }

    @Test
    fun `Play says what it goes on with when that is a story`() {
        val book = book(action = PrimaryAction.Resume).copy(leftMs = 36_000_000L)
        showBook(book.copy(picked = PickedPart("The Ferryman's Bell", leftMs = 5_940_000L)))
        composeRule.onNodeWithText("Resume · 1h 39m left in this part").assertIsFocused()
        press("OK")
        calls shouldContainExactly ["play"]

        // It has ended, and starts over.
        content = book.copy(picked = PickedPart("The Ferryman's Bell", leftMs = 0))
        composeRule.onNodeWithText("Play").assertIsFocused()

        // So it does in a book that was finished before.
        content = content.copy(action = PrimaryAction.ListenAgain)
        composeRule.onNodeWithText("Play").assertIsFocused()
    }
}
