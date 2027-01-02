package com.calypsan.listenup.client.features.tv

import io.kotest.matchers.ints.shouldBeGreaterThan
import com.calypsan.listenup.client.design.components.NamedAvatar
import io.kotest.matchers.collections.shouldHaveSize
import androidx.compose.ui.test.hasText
import io.kotest.assertions.withClue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.features.connect.OnTelevision
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.home.homeReady
import com.calypsan.listenup.client.features.home.readyItem
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.connection.ConnectionHealthUi
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The connection banner over Home, worked with nothing but a remote's keys. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
class TvBannerTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()
    private var health by mutableStateOf<ConnectionHealthUi>(ConnectionHealthUi.Hidden)
    private var isCovered by mutableStateOf(false)
    private val outdated = ConnectionHealthUi.Outdated(clientVersion = "0.12.0", serverVersion = "0.9.1")
    private val home =
        tvHomeContent(
            sources(homeReady(slot = HomeSlot.Absent, continueListening = [readyItem("a"), readyItem("b")])),
        )

    private fun show(first: ConnectionHealthUi) {
        health = first
        composeRule.setContent {
            OnTelevision {
                UnderTvBanner(
                    state = health,
                    isCovered = isCovered,
                    onSignIn = { calls += "sign in" },
                    onDismiss = { health = ConnectionHealthUi.Hidden },
                ) { RoomTheme { Home() } }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun Home() =
        TvHomeScreen(
            content = home,
            person = TvPerson("me", "Ines Varga"),
            isPlaying = false,
            isListening = false,
            actions =
                TvHomeActions(
                    search = { calls += "search" },
                    library = { calls += "library" },
                    settings = {},
                    tryAgain = {},
                    switchProfile = null,
                    leave = {},
                    reel =
                        ReelActions(
                            play = { calls += "play $it" },
                            playWholeBook = {},
                            playPart = { _, _ -> },
                            open = {},
                        ),
                    rows =
                        RowActions(
                            openBook = {},
                            playPart = { _, _ -> },
                            openShelf = {},
                            seeAllBooks = {},
                            seeAllShelves = {},
                            avatar = { userId, name, size -> NamedAvatar(userId, name, size = size) },
                        ),
                ),
        )

    private fun press(vararg keys: String) = composeRule.press(*keys)

    private fun assertOn(text: String) {
        val here = composeRule.onAllNodes(isFocused()).fetchSemanticsNodes()
        withClue("the focus is on ${here.map { "${it.boundsInRoot} ${it.config}" }}") {
            composeRule.onAllNodes(isFocused() and hasText(text)).fetchSemanticsNodes() shouldHaveSize 1
        }
    }

    private fun text(text: String) = composeRule.onNodeWithText(text)

    private fun picture(name: String) {
        System.getenv("LU_SNAPSHOT_DIR")?.ifBlank { null }?.let { composeRule.savePicture(File(it, "$name.png")) }
    }

    private fun SemanticsNodeInteraction.node(): SemanticsNode = fetchSemanticsNode()

    @Test
    fun `it has room of its own above the page, and leaves the focus on the book`() {
        show(ConnectionHealthUi.SessionExpired)
        composeRule.onNode(hasContentDescription("Book a", substring = true)).assertIsFocused()
        val button = text("Sign in").node().boundsInRoot
        text("Library").node().boundsInRoot.top shouldBeGreaterThanOrEqual button.bottom
        val edge = with(composeRule.density) { TvEdge.toPx() }
        composeRule
            .onNode(isRoot())
            .node()
            .boundsInRoot.right - button.right shouldBeGreaterThanOrEqual edge
        val face = composeRule.onNode(hasContentDescription("Switch profile", substring = true)).node().size
        face.width shouldBeGreaterThan 0
        face.height shouldBeGreaterThan 0
        picture("android-tv-signed-out")
    }

    @Test
    fun `Up from the menu row reaches it, OK works it and Down leaves it`() {
        show(ConnectionHealthUi.SessionExpired)
        press("Up")
        assertOn("Library")
        press("Up")
        assertOn("Sign in")
        picture("android-tv-signed-out-focused")
        press("OK", "Down")
        text("Sign in").assertIsNotFocused()
        composeRule.onNode(isFocused()).assertExists()
        calls shouldContainExactly ["sign in"]
    }

    @Test
    fun `dismissed, it gives the focus back to the page`() {
        show(outdated)
        press("Up", "Up")
        assertOn("Dismiss")
        picture("android-tv-update-available")
        press("OK")
        text("Dismiss").assertDoesNotExist()
        composeRule.onNode(isFocused()).assertExists()
    }

    @Test
    fun `it comes without taking the focus, and is away while the player has the screen`() {
        show(ConnectionHealthUi.Hidden)
        health = outdated
        composeRule.waitForIdle()
        composeRule.onNode(hasContentDescription("Book a", substring = true)).assertIsFocused()
        isCovered = true
        composeRule.waitForIdle()
        text("Dismiss").assertDoesNotExist()
    }
}
