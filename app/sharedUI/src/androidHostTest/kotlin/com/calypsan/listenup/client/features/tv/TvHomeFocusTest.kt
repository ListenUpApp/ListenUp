package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.navigation.entries.rememberTvPerson
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val ELSEWHERE = "Elsewhere"

/**
 * Where the focus of Home is once what had it has gone, in front of whoever holds the remote or while they were
 * elsewhere. Without one, OK does nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvHomeFocusTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private var content by mutableStateOf<TvHomeContent>(TvHomeContent.Loading)
    private var person by mutableStateOf<TvPerson?>(TvPerson("me", "Ines Varga"))

    /** Reads who is listening anew with every visit to Home, and takes a moment over it. */
    private var users by mutableStateOf<UserRepository?>(null)

    /** Another page is open, and Home isn't there meanwhile. */
    private var isAway by mutableStateOf(false)

    /** The player is open over Home, which is still there under it. */
    private var isCovered by mutableStateOf(false)

    private fun tvBook(id: String) =
        TvBook(id = id, title = "Book $id.", authors = null, coverPath = "/tmp/cover-$id.webp", coverHash = null)

    private fun started(vararg ids: String) = reel(TvReel.Kind.ContinueListening, ids)

    private fun somethingNew(vararg ids: String) = reel(TvReel.Kind.SomethingNew, ids)

    private fun reel(
        kind: TvReel.Kind,
        ids: Array<out String>,
    ) = TvReel(kind, ids.map { TvReelBook(tvBook(it), note = null, place = null, durationMs = null) })

    private fun row(
        kind: TvRow.Kind,
        ids: List<String>,
    ) = TvRow.Books(kind, ids.map { tvBook(it) })

    private fun upNext(vararg ids: String) = row(TvRow.Kind.UpNext, ids.toList())

    private fun recent(ids: List<String> = (1..9).map { "r$it" }) = row(TvRow.Kind.RecentlyAdded, ids)

    private fun home(
        reel: TvReel?,
        vararg rows: TvRow,
    ) = TvHomeContent.Books(reel = reel, rows = rows.toList(), notice = null)

    private fun show(first: TvHomeContent) {
        content = first
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                RoomTheme {
                    val pages = rememberSaveableStateHolder()
                    if (isAway) {
                        Elsewhere()
                    } else {
                        pages.SaveableStateProvider("home") {
                            TvHomeScreen(
                                content = content,
                                person = users?.let { rememberTvPerson(it) } ?: person.takeIf { users == null },
                                isPlaying = false,
                                isListening = false,
                                actions = actions(),
                                isCovered = isCovered,
                            )
                        }
                        if (isCovered) Elsewhere()
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** Something else, with the focus on it. */
    @Composable
    private fun Elsewhere() {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Box(
            Modifier
                .size(100.dp)
                .focusRequester(focus)
                .clickable {}
                .semantics { contentDescription = ELSEWHERE },
        )
    }

    private fun actions() =
        TvHomeActions(
            search = { calls += "search" },
            library = { calls += "library" },
            settings = { isAway = true },
            tryAgain = { calls += "again" },
            switchProfile = null,
            leave = { calls += "leave" },
            reel =
                ReelActions(
                    play = { calls += "play $it" },
                    playWholeBook = { calls += "play all of $it" },
                    playPart = { entryId, bookTitle -> calls += "play story $entryId of $bookTitle" },
                    open = { calls += "open $it" },
                ),
            rows =
                RowActions(
                    openBook = { calls += "open $it" },
                    playPart = { entryId, bookTitle -> calls += "play story $entryId of $bookTitle" },
                    openShelf = {},
                    seeAllBooks = { calls += "all books" },
                    seeAllShelves = {},
                    avatar = { userId, name, size -> NamedAvatar(userId, name, size = size) },
                ),
        )

    private fun press(vararg keys: String) = composeRule.press(*keys)

    private fun settle(change: () -> Unit) {
        composeRule.runOnUiThread(change)
        composeRule.waitForIdle()
    }

    /** They look at another page, where [change] happens, and come back. */
    private fun whileAway(change: () -> Unit) {
        settle { isAway = true }
        settle(change)
        settle { isAway = false }
    }

    /** The player opens over Home, where [change] happens, and closes. */
    private fun whileCovered(change: () -> Unit) {
        settle { isCovered = true }
        settle(change)
        settle { isCovered = false }
    }

    /** [spoken] has the focus and stands on the screen whole, and OK does [does]. */
    private fun assertOn(
        spoken: String,
        does: String,
    ) {
        composeRule.assertFocusInView(hasContentDescription("Book $spoken.", substring = true))
        calls.clear()
        press("OK")
        calls shouldContainExactly [does]
    }

    @Test
    fun `a new listener comes back from the first book to that book, now the one they are in`() {
        show(home(somethingNew("a", "b", "c"), recent()))
        press("OK")
        whileAway { content = home(started("a"), recent()) }
        assertOn("a", "play a")
    }

    @Test
    fun `closing the player on a book nobody had chosen before is the same`() {
        show(home(somethingNew("a", "b", "c"), recent()))
        press("Right", "Right")
        whileCovered { content = home(started("c"), recent()) }
        assertOn("c", "play c")
    }

    @Test
    fun `Home may still be loading as they come back`() {
        show(home(somethingNew("a", "b", "c"), recent()))
        press("Right")
        whileAway { content = TvHomeContent.Loading }
        settle { content = home(started("b"), recent()) }
        assertOn("b", "play b")
    }

    @Test
    fun `new books that give way to started ones leave the focus on the first of those`() {
        show(home(somethingNew("a", "b", "c"), recent()))
        press("Right", "Right")
        settle { content = home(started("x", "y"), recent()) }
        assertOn("x", "play x")
    }

    @Test
    fun `a book started from Up Next has the focus where it stands now`() {
        show(home(started("a", "b"), upNext("u", "v"), recent()))
        press("Down", "OK")
        whileAway { content = home(started("u", "a", "b"), upNext("v"), recent()) }
        assertOn("u", "play u")
    }

    @Test
    fun `a book started from Up Next has it too when nothing else is next`() {
        show(home(started("a", "b"), upNext("u"), recent()))
        press("Right", "Down", "OK")
        whileCovered { content = home(started("u", "a", "b"), recent()) }
        assertOn("u", "play u")
    }

    @Test
    fun `a book that comes before the one in focus doesn't take the focus`() {
        show(home(started("a", "b"), recent()))
        press("Right")
        settle { content = home(started("x", "a", "b"), recent()) }
        assertOn("b", "play b")
    }

    @Test
    fun `a book that goes from before the one in focus doesn't take the focus along`() {
        show(home(started("a", "b", "c"), recent()))
        press("Right")
        settle { content = home(started("b", "c"), recent()) }
        assertOn("b", "play b")
        press("Right")
        assertOn("c", "play c")
    }

    @Test
    fun `a book that moves to the front keeps the focus`() {
        show(home(started("a", "b", "c"), recent()))
        press("Right", "Right")
        settle { content = home(started("c", "a", "b"), recent()) }
        assertOn("c", "play c")
    }

    @Test
    fun `when another takes the place of the book in focus, the first has it`() {
        show(home(started("a", "b", "c"), recent()))
        press("Right")
        settle { content = home(started("a", "story", "c"), recent()) }
        assertOn("a", "play a")
    }

    @Test
    fun `a book far along a row that goes leaves the focus on what stands there now`() {
        show(home(started("a"), recent()))
        press("Down", "Right", "Right", "Right", "Right", "Right", "Right", "Right")
        settle { content = home(started("a"), recent((1..9).map { "r$it" } - "r8")) }
        assertOn("r9", "open r9")
    }

    @Test
    fun `a row that is another one by the time they are back has its focus on the screen`() {
        show(home(started("a"), recent()))
        press("Down", "Right", "Right", "Right", "Right", "Right", "Right", "Right")
        whileAway { content = home(started("a"), recent((1..9).map { "n$it" })) }
        assertOn("n1", "open n1")
    }

    @Test
    fun `a row they left far along is still reached once its book has gone`() {
        show(home(started("a"), recent()))
        press("Down", "Right", "Right", "Right", "Right", "Right", "Right", "Right", "Up")
        settle { content = home(started("a"), recent((1..9).map { "n$it" })) }
        press("Down")
        composeRule.assertFocusInView(hasContentDescription("Book n", substring = true))
    }

    @Test
    fun `a row that appears above leaves the focus where it is`() {
        show(home(started("a"), recent()))
        press("Down", "Right")
        settle { content = home(started("a"), upNext("u"), recent()) }
        assertOn("r2", "open r2")
    }

    @Test
    fun `when nothing is left to listen to, the next row has the focus`() {
        show(home(started("a"), recent()))
        settle { content = home(null, recent()) }
        assertOn("r1", "open r1")
    }

    @Test
    fun `one message after another keeps the focus on trying again`() {
        show(TvHomeContent.Failed(InternalError()))
        settle { content = TvHomeContent.Empty }
        composeRule.assertFocusInView(hasText("Try again"))
        press("OK")
        calls shouldContainExactly ["again"]
    }

    @Test
    fun `when the face goes, something else at the top has the focus`() {
        show(home(started("a"), recent()))
        press("Up", "Right")
        settle { person = null }
        composeRule.onNode(isFocused()).assertExists()
    }

    private fun slowlyReadUsers(): UserRepository {
        val me =
            User(
                id = UserId("me"),
                email = "ines@example.com",
                displayName = "Ines Varga",
                isAdmin = false,
                createdAtMs = 0,
                updatedAtMs = 0,
            )
        return mock<UserRepository>().also { users ->
            every { users.observeCurrentUser() } returns
                flow {
                    delay(500)
                    emit(me)
                    awaitCancellation()
                }
        }
    }

    private val elsewhere = hasContentDescription(ELSEWHERE)

    private fun assertOnFace() = composeRule.assertFocusInView(hasContentDescription("Ines", substring = true))

    @Test
    fun `back from Settings the face has the focus it had, and nothing else has it before`() {
        users = slowlyReadUsers()
        show(home(started("a"), recent()))
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()
        press("Up", "Right", "Right")
        assertOnFace()
        press("OK", "Down", "OK")
        isAway shouldBe true
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { isAway = false }
        val onTheWay =
            buildSet {
                // Who is listening is known again only after this.
                repeat(20) {
                    composeRule.mainClock.advanceTimeByFrame()
                    addAll(composeRule.onAllNodes(isFocused() and !elsewhere).fetchSemanticsNodes().map { node -> node.id })
                }
            }
        assertOnFace()
        onTheWay shouldContainExactly [composeRule.onNode(isFocused()).fetchSemanticsNode().id]
        composeRule.mainClock.autoAdvance = true
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()
        assertOnFace()
    }

    @Test
    fun `a listened book that new ones push out of its row leaves the focus to its neighbour`() {
        show(home(started("a", "r3"), recent(["r1", "r2", "r3"])))
        press("Down", "Right", "Right")
        settle { content = home(started("a", "r3"), recent(["r0", "r1", "r2"])) }
        assertOn("r2", "open r2")
    }

    @Test
    fun `it is the same when they come back to it`() {
        show(home(started("a", "r3"), recent(["r1", "r2", "r3"])))
        press("Down", "Right", "Right")
        whileAway { content = home(started("a", "r3"), recent(["r0", "r1", "r2"])) }
        assertOn("r0", "open r0")
    }

    @Test
    fun `when whoever is listening goes while their panel is open, the page has the focus again`() {
        show(home(started("a"), recent()))
        press("Up", "Right", "Right", "OK")
        settle { person = null }
        composeRule.assertFocusInView(hasClickAction())
        press("Down")
        assertOn("a", "play a")
    }

    @Test
    fun `rows that change under quick keys never lose the focus, and OK opens what has it`() {
        show(home(started("a", "b"), recent()))
        press("Down")
        val changes =
            [
                home(started("x", "a", "b"), recent(["r0"] + (1..9).map { "r$it" })),
                home(started("a", "b"), upNext("u"), recent()),
                home(started("b"), recent((1..9).map { "r$it" } - "r3")),
                home(started("u", "b"), upNext("v"), recent((4..9).map { "r$it" })),
                home(somethingNew("c", "d"), recent((1..9).map { "n$it" })),
            ]
        composeRule.mainClock.autoAdvance = false
        for (key in ["Right", "Right", "Up", "Down", "Right", "Left", "Down"]) {
            for (change in changes) {
                composeRule.runOnUiThread { content = change }
                press(key)
            }
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.assertFocusInView(hasContentDescription("Book ", substring = true))
        val spoken =
            composeRule
                .onNode(isFocused())
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .single()
        calls.clear()
        press("OK")
        calls shouldContainExactly ["open ${spoken.removePrefix("Book ").substringBefore('.')}"]
    }
}
