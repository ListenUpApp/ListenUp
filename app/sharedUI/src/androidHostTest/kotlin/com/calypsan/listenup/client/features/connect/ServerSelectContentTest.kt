package com.calypsan.listenup.client.features.connect

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.presentation.connect.ServerSelectUiState
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config

private const val GUIDE = "https://listenup.audio/setup"

/** The picker on a phone: what it says in each state, and the way to the setup guide in all of them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-xhdpi")
class ServerSelectContentTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val opened = mutableListOf<String>()
    private var rescans = 0
    private var state by mutableStateOf<ServerSelectUiState>(Searching)
    private val browser =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    private fun show(
        first: ServerSelectUiState,
        uriHandler: UriHandler = browser,
    ) {
        state = first
        composeRule.setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                ListenUpTheme(dynamicColor = false) {
                    ServerSelectContent(state = state, onSelect = {}, onAddManually = {}, onRescan = { rescans++ })
                }
            }
        }
    }

    @Test
    fun `a search under way says so, and Rescan waits for it`() {
        show(Searching)

        composeRule.onNodeWithText("Searching for servers…").assertIsDisplayed()
        composeRule.onNodeWithText("No servers found").assertDoesNotExist()
        composeRule.onNodeWithText("Rescan").assertIsNotEnabled().performClick()
        opensTheGuide()
        rescans shouldBe 0
    }

    @Test
    fun `found servers keep the way to the guide under them`() {
        show(found(JuniperHouse, AtticLibrary))

        composeRule.onNodeWithText("Attic Library").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Searching for servers…").assertDoesNotExist()
        opensTheGuide()
    }

    @Test
    fun `nothing found says what to do next, and says it aloud`() {
        show(NothingFound)

        composeRule
            .onNodeWithText("No servers found")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(isHeading())
        composeRule.onNodeWithText("Joining a friend’s server? Ask them for an invite link.").performScrollTo()
        composeRule.onNodeWithText("No server yet?").assertDoesNotExist()
        opensTheGuide()
    }

    @Test
    fun `nobody looking is not the same as nothing found`() {
        show(NobodyLooked)

        composeRule.onNodeWithText("No servers found").assertDoesNotExist()
        opensTheGuide()
    }

    @Test
    fun `a server that turns up late takes the place of nothing found`() {
        show(NothingFound)
        state = found(JuniperHouse)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Juniper House").assertIsDisplayed()
        composeRule.onNodeWithText("No servers found").assertDoesNotExist()
    }

    @Test
    fun `a device without a browser is told the address instead`() {
        show(
            first = NothingFound,
            uriHandler =
                object : UriHandler {
                    override fun openUri(uri: String) = throw IllegalArgumentException("no activity for $uri")
                },
        )

        composeRule.onNodeWithText("Open setup guide").performScrollTo().performClick()
        composeRule
            .onNodeWithText("No server yet? On your phone or computer, open listenup.audio/setup")
            .assertIsDisplayed()
    }

    @Test
    fun `the largest text cuts nothing off, and Rescan drops below the heading`() {
        RuntimeEnvironment.setFontScale(2f)
        for (each in listOf(NothingFound, Searching, found(JuniperHouse))) {
            if (each == NothingFound) show(each) else state = each
            composeRule.waitForIdle()
            composeRule.assertEveryTextIsWhole()
        }
        val heading = composeRule.onNodeWithText("ON YOUR NETWORK").getUnclippedBoundsInRoot()
        val rescan = composeRule.onNodeWithText("Rescan", useUnmergedTree = true).getUnclippedBoundsInRoot()
        rescan.top shouldBeGreaterThan heading.bottom
    }

    @Test
    fun `the address page has the guide too`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalUriHandler provides browser) {
                ListenUpTheme(dynamicColor = false) { EmptyAddressPage() }
            }
        }

        opensTheGuide()
    }

    private fun opensTheGuide() {
        opened.shouldBeEmpty()
        composeRule
            .onNode(hasText("Open setup guide"))
            .performScrollTo()
            .assertHasClickAction()
            .performClick()
        opened shouldContainExactly [GUIDE]
    }
}
