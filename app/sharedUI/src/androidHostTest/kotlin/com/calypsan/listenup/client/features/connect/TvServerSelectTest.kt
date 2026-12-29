package com.calypsan.listenup.client.features.connect

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.client.domain.model.ServerWithStatus
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.tv.press
import com.calypsan.listenup.client.presentation.connect.ServerConnectUiState
import com.calypsan.listenup.client.presentation.connect.ServerSelectUiState
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SENTENCE = "No server yet? On your phone or computer, open listenup.audio/setup"
private const val SLOGAN = "Stream or download from your own ListenUp server"

/** The connect pages on a television, worked with nothing but a remote's keys. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
class TvServerSelectTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf<ServerSelectUiState>(Searching)
    private var selected: ServerWithStatus? = null
    private var rescans = 0
    private var additions = 0

    private fun show(first: ServerSelectUiState) {
        state = first
        composeRule.setContent {
            RoomTheme {
                OnTelevision {
                    ServerSelectContent(
                        state = state,
                        onSelect = { selected = it },
                        onAddManually = { additions++ },
                        onRescan = { rescans++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun become(next: ServerSelectUiState) {
        state = next
        composeRule.waitForIdle()
    }

    private fun assertFocused(text: String) = composeRule.onNodeWithText(text).assertIsFocused()

    @Test
    fun `the focus waits on adding a server and moves to the first one found`() {
        show(Searching)
        composeRule.onNodeWithText("Searching for servers…").assertIsDisplayed()
        assertFocused("Add server manually")

        become(found(JuniperHouse))
        assertFocused("Juniper House")

        become(found(JuniperHouse, AtticLibrary))
        assertFocused("Juniper House")
        composeRule.press("OK")
        selected shouldBe JuniperHouse
    }

    @Test
    fun `once the first server was there the focus stays where the remote put it`() {
        show(found(JuniperHouse))
        composeRule.press("Down")
        assertFocused("Add server manually")

        become(found(JuniperHouse, AtticLibrary))

        assertFocused("Add server manually")
        composeRule.press("OK")
        additions shouldBe 1
    }

    @Test
    fun `Rescan keeps its place and the focus while it searches and when it finds something`() {
        show(NothingFound)
        composeRule.press("Up")
        assertFocused("Rescan")
        val place = composeRule.onNodeWithText("Rescan").getUnclippedBoundsInRoot()
        composeRule.press("OK")
        rescans shouldBe 1

        become(Searching)
        assertFocused("Rescan")
        composeRule.onNodeWithText("Rescan").getUnclippedBoundsInRoot().run {
            [left, top, right, bottom] shouldContainExactly [place.left, place.top, place.right, place.bottom]
        }
        composeRule.onNodeWithText("Searching for servers…").assertIsDisplayed()
        composeRule.onNodeWithText("No servers found").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("QR code for listenup.audio/setup").assertIsDisplayed()
        composeRule.press("OK")
        rescans shouldBe 1

        become(found(JuniperHouse))
        assertFocused("Rescan")
    }

    @Test
    fun `the focused server going away hands the focus to adding one`() {
        show(found(JuniperHouse))

        become(NothingFound)

        assertFocused("Add server manually")
    }

    @Test
    fun `the first of two servers going away hands the focus to the other`() {
        show(found(JuniperHouse, AtticLibrary))
        assertFocused("Juniper House")

        become(found(AtticLibrary))

        assertFocused("Attic Library")
    }

    @Test
    fun `a server keeps the focus while it is connected to and when that fails`() {
        show(found(JuniperHouse, AtticLibrary))
        composeRule.press("Down")
        composeRule.press("OK")
        selected shouldBe AtticLibrary
        selected = null

        become(ServerSelectUiState.Connecting([JuniperHouse, AtticLibrary], AtticLibrary.server.id))
        composeRule.onNodeWithText("Attic Library").assertIsFocused().assertIsNotEnabled()
        composeRule.press("OK")
        selected shouldBe null

        become(
            ServerSelectUiState.Error(
                [JuniperHouse, AtticLibrary],
                AtticLibrary.server.id,
                ServerConnectError.ServerNotReachable(),
            ),
        )
        composeRule.onNodeWithText("Attic Library").assertIsFocused().assertIsEnabled()
        composeRule.press("OK")
        selected shouldBe AtticLibrary
    }

    @Test
    fun `Connect keeps the focus while it tries the address and when that fails`() {
        var connect by mutableStateOf<ServerConnectUiState>(ServerConnectUiState.Idle)
        var attempts = 0
        composeRule.setContent {
            RoomTheme {
                OnTelevision { AddressPage(connect, address = "192.168.1.24:8080", onConnect = { attempts++ }) }
            }
        }
        composeRule.waitForIdle()
        composeRule.press("Down")
        assertFocused("Connect")
        composeRule.press("OK")
        attempts shouldBe 1

        connect = ServerConnectUiState.Verifying
        composeRule.waitForIdle()
        composeRule.onNode(isFocused()).assertIsNotEnabled()
        composeRule.press("OK")
        attempts shouldBe 1

        connect = ServerConnectUiState.Error(ServerConnectError.ServerNotReachable())
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Connect").assertIsFocused().assertIsEnabled()
    }

    @Test
    fun `the setup guide is told beside the list, in place of the slogan, and is no stop for the remote`() {
        show(found(JuniperHouse))

        composeRule.onNodeWithText(SENTENCE).assertIsDisplayed()
        composeRule.onNodeWithText(SLOGAN, substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Open setup guide").assertDoesNotExist()
        composeRule.press("Left")
        assertFocused("Juniper House")
    }

    @Test
    fun `nothing found fits the screen whole, with a code to scan`() {
        show(NothingFound)

        composeRule.onNodeWithContentDescription("QR code for listenup.audio/setup").assertIsDisplayed()
        composeRule.onNodeWithText("Choose a ListenUp server", substring = true).assertDoesNotExist()
        composeRule.assertEveryTextIsWhole()
        assertInsideSafeArea("Select server", "Add server manually", "listenup.audio/setup")
    }

    @Test
    fun `nobody looking shows no code and no verdict`() {
        show(NobodyLooked)

        composeRule.onNodeWithText("No servers found").assertDoesNotExist()
        composeRule.onNode(hasContentDescription("QR code", substring = true)).assertDoesNotExist()
        composeRule.onNodeWithText(SENTENCE).assertIsDisplayed()
    }

    @Test
    fun `at the largest text Rescan and adding a server scroll the whole page into reach`() {
        RuntimeEnvironment.setFontScale(2f)
        show(NothingFound)
        composeRule.assertEveryTextIsWhole()
        assertInsideSafeArea("Add server manually", "listenup.audio/setup")
        composeRule.onNodeWithText("Already have a server?", substring = true).assertIsDisplayed()

        composeRule.press("Up")
        assertFocused("Rescan")
        assertInsideSafeArea("Select server", "No servers found", "listenup.audio/setup")
    }

    @Test
    fun `at the largest text the sentence beside the list is whole`() {
        RuntimeEnvironment.setFontScale(2f)
        show(found(JuniperHouse, AtticLibrary))

        composeRule.assertEveryTextIsWhole()
        assertInsideSafeArea(SENTENCE)
    }

    @Test
    fun `the address page starts on its field and tells where the guide is`() {
        composeRule.setContent { RoomTheme { OnTelevision { EmptyAddressPage() } } }
        composeRule.waitForIdle()

        composeRule.onNode(hasSetTextAction()).assertIsFocused()
        composeRule.onNodeWithText(SENTENCE).assertIsDisplayed()
        composeRule.onNodeWithText("Open setup guide").assertDoesNotExist()
        composeRule.assertEveryTextIsWhole()
    }

    /** A television may cut off a twentieth of its picture at each edge. */
    private fun assertInsideSafeArea(vararg texts: String) {
        val screen = composeRule.onRoot().getUnclippedBoundsInRoot()
        listOf(screen.right, screen.bottom) shouldContainExactly [960.dp, 540.dp]
        for (text in texts) {
            val bounds = composeRule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
            bounds.top shouldBeGreaterThanOrEqualTo 27.dp
            bounds.bottom shouldBeLessThanOrEqualTo 513.dp
        }
    }
}
