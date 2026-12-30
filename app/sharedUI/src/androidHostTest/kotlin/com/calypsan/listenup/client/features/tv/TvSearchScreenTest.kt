package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val FIELD = "Search books, authors, series…"
private const val MICROPHONE = "Search by voice"

/** How many books are whole on the screen before anything scrolls. */
private const val BOOKS_IN_VIEW = 4

/** Search on a television, worked with nothing but a remote's keys. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvSearchScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val words = TextFieldState()
    private var content by mutableStateOf<TvSearchContent>(TvSearchContent.Before)
    private var isKeyboardUp by mutableStateOf(false)
    private var canPlay by mutableStateOf(true)
    private var isAway by mutableStateOf(false)
    private val voice = FakeVoice()

    private val keyboard =
        object : SoftwareKeyboardController {
            override fun show() {
                calls += "keyboard"
                isKeyboardUp = true
            }

            override fun hide() {
                isKeyboardUp = false
            }
        }

    private inner class FakeVoice : TvVoice {
        override var state by mutableStateOf<TvVoiceState?>(null)
        override val level = 0.5f

        override fun listen() {
            calls += "listen"
            state = TvVoiceState.Listening
        }

        override fun finish() {
            calls += "finish"
        }

        override fun close() {
            state = null
        }

        override fun openSettings() {
            calls += "settings"
        }
    }

    private fun found(
        books: Int = 2,
        series: Int = 1,
        people: Int = 1,
    ) = TvSearchContent.Found(
        books =
            (1..books).map {
                TvBook("b$it", "Book $it.", authors = "An Author", coverPath = "/tmp/c$it.webp", coverHash = null)
            },
        series = (1..series).map { TvFound("s$it", "Series $it.", bookCount = 9) },
        people = (1..people).map { TvFound("p$it", "Person $it.", bookCount = null) },
    )

    private fun show(
        hasMicrophone: Boolean = true,
        startWith: String = "",
    ) {
        words.edit { append(startWith) }
        composeRule.setContent {
            CompositionLocalProvider(
                LocalInputModeManager provides RemoteKeys,
                LocalSoftwareKeyboardController provides keyboard,
            ) {
                val pages = rememberSaveableStateHolder()
                if (!isAway) {
                    pages.SaveableStateProvider("search") {
                        RoomTheme {
                            TvSearchScreen(
                                words = words,
                                content = content,
                                isKeyboardUp = isKeyboardUp,
                                canPlay = canPlay,
                                voice = voice.takeIf { hasMicrophone },
                                actions =
                                    TvSearchActions(
                                        openBook = { calls += "book $it" },
                                        openSeries = { calls += "series $it" },
                                        openPerson = { calls += "person $it" },
                                        tryAgain = { calls += "again" },
                                    ),
                                frame = TvPageFrame(playing = null, isCovered = false, leave = { calls += "leave" }),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(vararg keys: String) = composeRule.press(*keys)

    private fun settle(change: () -> Unit) {
        composeRule.runOnUiThread(change)
        composeRule.waitForIdle()
    }

    private fun back() = settle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

    private fun assertOn(spoken: String) {
        composeRule.onNode(hasContentDescription(spoken, substring = true) and isFocused()).assertExists()
    }

    private fun assertOnText(text: String) {
        composeRule.onNode(hasText(text, substring = true) and isFocused()).assertExists()
    }

    @Test
    fun `it opens on the words, with the keyboard up`() {
        show()
        assertOn(FIELD)
        calls shouldContainExactly ["keyboard"]
        composeRule.onNodeWithText("Or press the microphone", substring = true).assertExists()
    }

    @Test
    fun `without a microphone nothing speaks of one`() {
        show(hasMicrophone = false)
        composeRule.onNodeWithContentDescription(MICROPHONE).assertDoesNotExist()
        composeRule.onNodeWithText("microphone", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Type a title, a name or a series.").assertExists()
    }

    @Test
    fun `what is found while they type leaves the focus on the words, and shows books only`() {
        show()
        settle { content = found() }
        assertOn(FIELD)
        composeRule.onNodeWithContentDescription("Book 1.", substring = true).assertExists()
        composeRule.onNodeWithText("Series 1.").assertDoesNotExist()
    }

    @Test
    fun `putting the keyboard away goes to the first book, and right of the books are the other kinds`() {
        show()
        settle { content = found() }
        settle { isKeyboardUp = false }
        assertOn("Book 1.")
        press("Right", "Right")
        assertOnText("Series 1.")
        press("Down")
        assertOnText("Person 1.")
        press("OK")
        press("Left")
        assertOn("Book 2.")
        press("OK")
        calls shouldContainExactly ["keyboard", "person p1", "book b2"]
    }

    @Test
    fun `with nothing found the focus is on the words, and OK brings the keyboard back`() {
        show(startWith = "holmse")
        settle { content = TvSearchContent.Nothing("holmse") }
        assertOn(FIELD)
        calls.shouldBeEmpty()
        composeRule.onNodeWithText("No results for “holmse”").assertExists()
        press("OK")
        calls shouldContainExactly ["keyboard"]
    }

    @Test
    fun `words it opens with are searched for at once, and what they find gets the focus`() {
        show(startWith = "holmes")
        settle { content = found() }
        assertOn("Book 1.")
        calls.shouldBeEmpty()
    }

    @Test
    fun `up from the books stands on the words without opening the keyboard`() {
        show(startWith = "holmes")
        settle { content = found() }
        press("Up")
        assertOn(FIELD)
        calls.shouldBeEmpty()
    }

    @Test
    fun `coming back from a book finds it again`() {
        show(startWith = "holmes")
        settle { content = found() }
        press("Right")
        settle { isAway = true }
        settle { isAway = false }
        assertOn("Book 2.")
        calls.shouldBeEmpty()
    }

    @Test
    fun `the microphone listens, and what was heard leads to what it finds`() {
        show()
        settle { isKeyboardUp = false }
        press("Right")
        assertOn(MICROPHONE)
        press("OK")
        composeRule.onNodeWithText("Listening").assertExists()
        assertOnText("Stop")
        press("OK")
        settle { voice.state = null }
        settle { content = found() }
        assertOn("Book 1.")
        calls shouldContainExactly ["keyboard", "listen", "finish"]
    }

    @Test
    fun `when nothing was caught they can say it again or type it`() {
        show()
        settle { voice.state = TvVoiceState.NotCaught }
        assertOnText("Try again")
        press("Right")
        assertOnText("Type it")
        settle { calls.clear() }
        press("OK")
        assertOn(FIELD)
        calls shouldContainExactly ["keyboard"]
    }

    @Test
    fun `listening that ends with nothing caught stands on trying again`() {
        show()
        settle { voice.state = TvVoiceState.Listening }
        assertOnText("Stop")
        settle { voice.state = TvVoiceState.NotCaught }
        assertOnText("Try again")
        press("OK")
        assertOnText("Stop")
    }

    @Test
    fun `without permission typing is offered first, then the settings`() {
        show()
        settle { voice.state = TvVoiceState.NotAllowed }
        composeRule.onNodeWithText("ListenUp can't use the microphone").assertExists()
        assertOnText("Type it")
        settle { calls.clear() }
        press("Right", "OK")
        calls shouldContainExactly ["settings"]
    }

    @Test
    fun `back closes the microphone first, and then the page`() {
        show()
        settle { voice.state = TvVoiceState.Listening }
        settle { calls.clear() }
        back()
        assertOn(MICROPHONE)
        calls.shouldBeEmpty()
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    fun `a search that failed can be tried again`() {
        show(startWith = "holmes")
        settle { content = TvSearchContent.Failed }
        press("Down")
        assertOnText("Try again")
        press("OK")
        calls shouldContainExactly ["again"]
    }

    @Test
    fun `without the server it says that nothing plays`() {
        canPlay = false
        show()
        composeRule.onNodeWithText("Can't reach your server. You can look, but not play.").assertExists()
    }

    private fun assertBooksFit() {
        val screen = composeRule.onNode(isRoot()).getUnclippedBoundsInRoot()
        val covers =
            (1..BOOKS_IN_VIEW).map { number ->
                val book = composeRule.onNodeWithContentDescription("Book $number.", substring = true)
                val whole = book.getUnclippedBoundsInRoot()
                // What is cut off by what is around it has smaller bounds than it was laid out with.
                book.getBoundsInRoot().run { right - left } shouldBe whole.run { right - left }
                whole
            }
        covers.map { it.right - it.left }.distinct().size shouldBe 1
        covers.first().left shouldBeGreaterThanOrEqualTo screen.left
        covers.last().right shouldBeLessThanOrEqualTo screen.right
        covers.zipWithNext().forEach { [one, next] -> next.left shouldBeGreaterThanOrEqualTo one.right }
    }

    @Test
    fun `four books fit beside the other kinds`() {
        show(startWith = "holmes")
        settle { content = found(books = BOOKS_IN_VIEW) }
        assertBooksFit()
        press("Right", "Right", "Right")
        assertOn("Book 4.")
        press("Right")
        assertOnText("Series 1.")
    }

    @Test
    fun `they fit while somebody types, too`() {
        show(hasMicrophone = false)
        settle { content = found(books = BOOKS_IN_VIEW) }
        assertBooksFit()
    }

    @Test
    @Config(fontScale = 2f)
    fun `they fit with the largest words, too`() {
        show(startWith = "holmes")
        settle { content = found(books = BOOKS_IN_VIEW) }
        assertBooksFit()
        press("Right", "Right", "Right")
        assertOn("Book 4.")
    }

    @Test
    fun `every book can be reached, however many there are`() {
        show(startWith = "holmes")
        settle { content = found(books = 30) }
        press(*Array(29) { "Right" })
        assertOn("Book 30.")
        press("Right")
        assertOnText("Series 1.")
        press("Left")
        assertOn("Book 30.")
    }

    @Test
    fun `down from any book are the other kinds, and all of them can be reached`() {
        show(startWith = "holmes")
        settle { content = found(books = 30, series = 12, people = 12) }
        press("Right", "Down")
        assertOnText("Series 1.")
        press(*Array(23) { "Down" })
        assertOnText("Person 12.")
        composeRule.onNode(hasText("Person 12.") and isFocused()).assertIsDisplayed()
    }

    @Test
    fun `other words are looked at from the first book again`() {
        show(startWith = "holmes")
        settle { content = found(books = 30) }
        press(*Array(12) { "Right" })
        settle {
            val books = found(books = 30).books
            content = found().copy(books = books.takeLast(1) + books.dropLast(1))
        }
        composeRule.onNodeWithContentDescription("Book 30.", substring = true).assertIsDisplayed()
    }

    /** The keyboard goes away while the last letters are still to be searched for. */
    private fun assertLateAnswerLeadsToItsFirst(books: Int) {
        show()
        settle { content = found(books = books) }
        settle { isKeyboardUp = false }
        assertOn("Book 1.")

        settle { content = found(books = books).run { copy(books = this.books.reversed()) } }

        assertOn("Book $books.")
        composeRule.onNodeWithContentDescription("Book $books.", substring = true).assertIsDisplayed()
    }

    @Test
    fun `an answer that comes after the keyboard went has the focus on its first book`() =
        assertLateAnswerLeadsToItsFirst(books = 2)

    @Test
    fun `it does so when the book that had the focus is far down the row now`() =
        assertLateAnswerLeadsToItsFirst(books = 30)

    @Test
    fun `another answer is gone into at its first book, wherever they were in the last`() {
        show(startWith = "holmes")
        settle { content = found(books = 5) }
        press("Right", "Right", "Up")
        assertOn(FIELD)
        settle { content = found(books = 5).run { copy(books = this.books.reversed()) } }
        assertOn(FIELD)
        press("Down")
        assertOn("Book 5.")
    }

    @Test
    @Config(fontScale = 1.3f)
    fun `with larger words the other kinds are under the books`() {
        show(startWith = "holmes")
        settle { content = found() }
        press("Down")
        assertOnText("Series 1.")
        composeRule.onNode(hasText("9 books") and isFocused()).assertIsFocused()
    }
}
