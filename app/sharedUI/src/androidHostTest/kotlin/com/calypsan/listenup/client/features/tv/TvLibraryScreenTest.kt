package com.calypsan.listenup.client.features.tv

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
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.presentation.library.BookStatusFilter
import com.calypsan.listenup.client.presentation.library.LetterSection
import com.calypsan.listenup.client.presentation.library.SortCategory
import com.calypsan.listenup.client.presentation.library.SortDirection
import com.calypsan.listenup.client.presentation.library.SortState
import com.calypsan.listenup.core.ContributorId
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Library, worked with nothing but a remote's keys. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvLibraryScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private var isSignedOut = false
    private val choice = TvBookChoice(BookStatusFilter.ALL, SortState(SortCategory.TITLE, SortDirection.ASCENDING))
    private var tab by mutableStateOf(TvLibraryTab.Books)
    private var content by mutableStateOf<TvLibraryContent>(books(60))

    /** Ten books under each letter from A. */
    private fun books(count: Int): TvLibraryContent.Shown {
        val cells = (0 until count).map { TvCell(tvBook("$it"), under = null) }
        val sections =
            (0 until count step PER_LETTER).map { LetterSection("${'A' + it / PER_LETTER}", firstIndex = it, count = PER_LETTER) }
        return TvLibraryContent.Shown(
            things = TvThings.Books(cells),
            letters = if (count < TvLetters.WORTH_A_LETTER) TvLetters.None else TvLetters(sections),
            choice = choice,
        )
    }

    private fun tvBook(id: String) =
        TvBook(id = id, title = "Book $id.", authors = null, coverPath = "/tmp/cover-$id.webp", coverHash = null)

    private fun show(first: TvLibraryContent = books(60)) {
        content = first
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                RoomTheme {
                    WithSession(isSignedOut, onSignIn = { calls += "sign in" }) {
                        TvLibraryScreen(
                            tab = tab,
                            content = content,
                            markOf = { null },
                            actions =
                                TvLibraryActions(
                                    openTab = { chosen ->
                                        calls += "tab $chosen"
                                        tab = chosen
                                    },
                                    openBook = { calls += "book $it" },
                                    openSeries = { calls += "series $it" },
                                    openPerson = { calls += "person $it" },
                                    show = { calls += "show $it" },
                                    sortBy = { calls += "sort $it" },
                                    tryAgain = { calls += "again" },
                                ),
                            frame = TvPageFrame(playing = null, isCovered = false, leave = { calls += "leave" }),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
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
        composeRule.onNode(isFocused()).assertExists()
        composeRule.onNode(hasText(text, substring = true) and isFocused()).assertExists()
    }

    @Test
    fun `signed out, it says so, and Up from the tabs reaches Sign in`() {
        isSignedOut = true
        show()
        assertOn("Book 0.")
        composeRule.onNode(hasText("sign in to sync", substring = true, ignoreCase = true)).assertExists()
        press("Up", "Up", "Up")
        assertOnText("Sign in")
        press("OK")
        calls shouldContainExactly ["sign in"]
    }

    @Test
    fun `it opens on the first book, and OK opens it`() {
        show()
        assertOn("Book 0.")
        press("OK")
        calls shouldContainExactly ["book 0"]
    }

    @Test
    fun `down goes row by row through books that weren't on the screen`() {
        show()
        press("Down", "Down", "Down", "Down", "Down")
        assertOn("Book 25.")
        press("Up", "Up")
        assertOn("Book 15.")
    }

    @Test
    fun `right goes on to the next row, and stops at the last book`() {
        show(books(7))
        press("Right", "Right", "Right", "Right", "Right")
        assertOn("Book 5.")
        press("Right", "Right", "Right")
        assertOn("Book 6.")
    }

    @Test
    fun `down from above a short last row goes to its last book`() {
        show(books(7))
        press("Right", "Right", "Right", "Right", "Down")
        assertOn("Book 6.")
    }

    @Test
    fun `left of the grid is the letter, and right goes back to the same book`() {
        show()
        press("Down", "Left")
        assertOn("Now at A")
        press("Right")
        assertOn("Book 5.")
    }

    @Test
    fun `without letters left goes to the row before`() {
        show(books(12))
        press("Down", "Left")
        assertOn("Book 4.")
    }

    @Test
    fun `the letter takes the books along, and right goes to the first of them`() {
        show()
        press("Left", "Down", "Down", "Down")
        assertOn("Now at D")
        press("Right")
        assertOn("Book 30.")
    }

    @Test
    fun `OK on the letter shows them all, and choosing one goes there`() {
        show()
        press("Left", "OK")
        assertOnText("A")
        press("Right", "Right", "OK")
        assertOn("Book 20.")
    }

    @Test
    fun `back goes up to the tab, and then away`() {
        show()
        press("Down", "Down", "Down")
        back()
        assertOnText("Books")
        press("Down")
        assertOn("Book 0.")
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    fun `going along the tabs changes nothing until OK`() {
        show()
        press("Up", "Right")
        calls.shouldBeEmpty()
        press("OK")
        calls shouldContainExactly ["tab Series"]
    }

    @Test
    fun `another tab begins at its top, and its names are two across`() {
        show()
        press("Down", "Down", "Up", "Up", "Up", "Right", "Right", "OK")
        content =
            TvLibraryContent.Shown(
                things = TvThings.People((0..9).map { TvPersonCell(person("$it"), bookCount = 2) }),
                letters = TvLetters.None,
                choice = null,
            )
        composeRule.waitForIdle()
        press("Down", "Down")
        assertOn("Person 2.")
        press("OK")
        calls shouldContainExactly ["tab Authors", "person 2"]
    }

    @Test
    fun `the books and their order are chosen in a panel, and nothing matching keeps the way back`() {
        show()
        press("Up", "Right", "Right", "Right", "Right", "OK")
        assertOnText("Title")
        press("Up", "OK")
        calls shouldContainExactly ["show NOT_STARTED"]
        content = books(0)
        composeRule.waitForIdle()
        back()
        composeRule.onNode(isFocused()).assertExists()
        press("OK")
        assertOnText("Title")
    }

    @Test
    fun `a book that goes away leaves the focus on what stands there now`() {
        show()
        press("Down", "Right")
        assertOn("Book 6.")
        val shown = books(60)
        val left = (shown.things as TvThings.Books).books.filter { it.book.id != "6" }
        content = shown.copy(things = TvThings.Books(left))
        composeRule.waitForIdle()
        assertOn("Book 7.")
    }

    @Test
    fun `when most books go, the focus is on the last that is left`() {
        show()
        press("Down", "Down", "Down", "Down", "Down")
        assertOn("Book 25.")
        content = books(7)
        composeRule.waitForIdle()
        composeRule.assertFocusInView(hasContentDescription("Book 6.", substring = true))
    }

    @Test
    fun `books that all change at once leave the focus on one of them`() {
        show()
        press("Down", "Down", "Down", "Down", "Down")
        val others = (0 until 60).map { TvCell(tvBook("other$it"), under = null) }
        content = books(60).copy(things = TvThings.Books(others))
        composeRule.waitForIdle()
        composeRule.assertFocusInView(hasContentDescription("Book other25.", substring = true))
    }

    private fun person(id: String) = Contributor(id = ContributorId(id), name = "Person $id.")

    private companion object {
        const val PER_LETTER = 10
    }
}
