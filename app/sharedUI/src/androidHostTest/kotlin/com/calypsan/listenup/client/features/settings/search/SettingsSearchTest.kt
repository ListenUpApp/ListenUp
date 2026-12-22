package com.calypsan.listenup.client.features.settings.search

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.calypsan.listenup.client.design.components.LandingAnchorKey
import com.calypsan.listenup.client.design.components.LandingHost
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.features.settings.DevicesBody
import com.calypsan.listenup.client.navigation.Devices
import com.calypsan.listenup.client.navigation.Settings
import com.calypsan.listenup.client.navigation.entries.routeTo
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.client.testing.NavDisplayTestHarness
import com.calypsan.listenup.client.testing.Windows
import com.calypsan.listenup.client.testing.isLiveRegion
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Search in Settings, from the field to the row, over the app's own back stack. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = Windows.PHONE)
class SettingsSearchTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val harness = NavDisplayTestHarness(composeRule)
    private val calls = SettingsCalls()

    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    private fun openSettings(
        isAdmin: Boolean = true,
        hardcoverAnswers: Boolean = true,
        shown: SettingsShown = EverythingOn,
    ) = harness.composeBackStack(
        initialKey = Settings,
        koinModule = module { viewModel { searchViewModel(isAdmin, hardcoverAnswers) } },
    ) {
        entry<Settings> { MaterialTheme { SettingsPage(search = koinViewModel(), calls = calls, shown = shown) } }
        entry<Devices> { route ->
            MaterialTheme {
                LandingHost(landing = route.landing, isLoaded = true) {
                    DevicesBody(
                        state = ThreeDevices,
                        isWide = false,
                        onBack = {},
                        onRevokeDevice = { calls.changes++ },
                        onSignOutOthers = { calls.changes++ },
                        onRetry = {},
                    )
                }
            }
        }
    }

    private val field = hasSetTextAction() and hasContentDescription("Search settings")

    private fun searchFor(words: String) {
        composeRule.onNode(hasText("Search settings") and hasClickAction()).performClick()
        composeRule.onNode(field).performTextInput(words)
        composeRule.waitForIdle()
    }

    private fun result(title: String) = composeRule.onNode(hasText(title) and hasClickAction())

    private fun anchoredTo(setting: SettingId) = SemanticsMatcher.expectValue(LandingAnchorKey, setting)

    private fun assertSearchClosed() {
        composeRule.onNode(field).assertDoesNotExist()
        composeRule.onNode(hasText("Search settings") and hasClickAction()).assertExists()
    }

    private fun pressBack() {
        composeRule.runOnUiThread {
            val activity =
                ActivityLifecycleMonitorRegistry
                    .getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .first() as ComponentActivity
            activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `opening the field takes the keyboard`() {
        openSettings()

        composeRule.onNode(hasText("Search settings") and hasClickAction()).performClick()

        composeRule.onNode(field).assertIsFocused()
    }

    @Test
    fun `results are the settings themselves, and how many is said`() {
        openSettings()

        searchFor("sle")

        result("Default timer").assertIsDisplayed()
        result("Sleep after").assertIsDisplayed()
        composeRule.onNode(isLiveRegion() and hasContentDescription("3 results")).assertExists()
        composeRule.onNode(field).performTextReplacement("dark mode")
        composeRule.onNodeWithText("Matches “dark mode”").assertExists()
        composeRule.onNode(isLiveRegion() and hasContentDescription("1 result")).assertExists()
    }

    /** Android speaks a live region when its words change, and says nothing of one that has only just appeared. */
    @Test
    fun `whatever the first words find is spoken by a region that was there before them`() {
        openSettings(isAdmin = false, hardcoverAnswers = false)
        composeRule.onNode(hasText("Search settings") and hasClickAction()).performClick()
        val region = composeRule.onNode(isLiveRegion()).fetchSemanticsNode().id

        for ([words, spoken] in [
            "sle" to "3 results",
            "podcast" to "No settings match “podcast”",
            "reading tracker" to "Waiting for your server",
        ]) {
            composeRule.onNode(field).performTextReplacement(words)
            composeRule
                .onNode(isLiveRegion() and hasContentDescription(spoken, substring = true))
                .fetchSemanticsNode()
                .id shouldBe region
        }
    }

    @Test
    fun `while searching, the settings underneath are out of reach`() {
        openSettings()

        searchFor("dark mode")

        composeRule.onNodeWithText("Playback").assertDoesNotExist()
    }

    @Test
    fun `nothing found says so, and says it aloud`() {
        openSettings()

        searchFor("podcast")

        composeRule
            .onNode(isLiveRegion() and hasContentDescription("No settings match “podcast”", substring = true))
            .assertExists()
        composeRule.onNodeWithText("No settings match “podcast”").assertIsDisplayed()
        composeRule.onNodeWithText("Check the spelling, or try a shorter word.", substring = true).assertExists()
    }

    @Test
    fun `while the server hasn't said whether Hardcover is there, that is said politely`() {
        openSettings(isAdmin = false, hardcoverAnswers = false)

        searchFor("hardcover")

        composeRule
            .onNode(isLiveRegion() and hasContentDescription("Waiting for your server", substring = true))
            .assertExists()
        composeRule.onNodeWithText("Waiting for your server").assertIsDisplayed()
        composeRule.onNodeWithText("Some settings only show up once it answers.", substring = true).assertExists()
        composeRule.onNodeWithText("No settings match", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a deeper result says where it is`() {
        openSettings()

        searchFor("sign out")

        composeRule.onNodeWithText("Account › Devices", useUnmergedTree = true).assertExists()
        composeRule.onNode(hasContentDescription("Account, Devices"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a group that is one setting has no path, as its heading has said it all`() {
        openSettings()

        for (setting in ["Store region", "Rating sources"]) {
            composeRule.onNode(hasText("Search settings") and hasClickAction()).performClick()
            composeRule.onNode(field).performTextReplacement(setting.lowercase())
            result(setting).assertExists()
            composeRule.onNodeWithText("Administration").assertExists()
            composeRule.onNode(hasContentDescription("Administration"), useUnmergedTree = true).assertDoesNotExist()
            pressBack()
        }
    }

    @Test
    fun `a member finds nothing of the server's`() {
        openSettings(isAdmin = false)

        searchFor("remote")

        composeRule.onNodeWithText("No settings match “remote”", substring = true).assertExists()
    }

    @Test
    fun `a result on Settings ends the search at its row, and changes nothing`() {
        openSettings()
        searchFor("bedtime")

        result("Bedtime").performClick()
        composeRule.waitForIdle()

        assertSearchClosed()
        composeRule.onNode(anchoredTo(SettingId.BEDTIME)).assertIsDisplayed().assertIsFocused()
        calls.changes shouldBe 0
        calls.opened.size shouldBe 0
    }

    @Test
    fun `a result on Settings doesn't wait for the settings kept on the server`() {
        openSettings(shown = EverythingOn.copy(state = EverythingOn.state.copy(isLoading = true)))
        searchFor("bedtime")

        result("Bedtime").performClick()
        composeRule.waitForIdle()

        composeRule.onNode(anchoredTo(SettingId.BEDTIME)).assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun `finding Sign out doesn't sign out`() {
        openSettings()
        searchFor("log out")

        result("Sign out").performClick()
        composeRule.waitForIdle()

        composeRule.onNode(anchoredTo(SettingId.SIGN_OUT)).assertIsDisplayed().assertIsFocused()
        calls.changes shouldBe 0
    }

    @Test
    fun `a deeper result opens its page at the setting, and Back finds the results as they were`() {
        openSettings()
        searchFor("sign out")

        result("Sign out all other devices").performClick()
        openChosenPage()

        composeRule.onNode(anchoredTo(SettingId.SIGN_OUT_OTHER_DEVICES)).assertIsDisplayed().assertIsFocused()
        calls.changes shouldBe 0

        harness.pop()
        composeRule.waitForIdle()

        composeRule.onNode(field and hasText("sign out")).assertIsDisplayed().assertIsNotFocused()
        result("Sign out all other devices").assertIsDisplayed()
    }

    private fun openChosenPage() {
        val [page, landing] = calls.opened.single()
        harness.navigate(page.routeTo(landing).shouldNotBeNull())
        composeRule.waitForIdle()
    }

    @Test
    fun `the query and its results outlive the process, also from under a deeper page`() {
        openSettings()
        searchFor("sign out")
        result("Sign out all other devices").performClick()
        openChosenPage()

        harness.simulateProcessDeath()
        harness.pop()
        composeRule.waitForIdle()

        composeRule.onNode(field and hasText("sign out")).assertIsDisplayed()
        result("Sign out all other devices").assertIsDisplayed()
    }

    @Test
    fun `Settings rebuilt while a row is lit, as by turning the phone, lands on it again, and only then`() {
        openSettings()
        searchFor("bedtime")
        result("Bedtime").performClick()
        composeRule.waitForIdle()

        harness.simulateProcessDeath()
        composeRule.waitForIdle()
        composeRule.onNode(anchoredTo(SettingId.BEDTIME)).assertIsDisplayed().assertIsFocused()

        composeRule.mainClock.advanceTimeBy(2_000)
        harness.simulateProcessDeath()
        composeRule.waitForIdle()
        composeRule.onNode(anchoredTo(SettingId.BEDTIME)).assertIsNotFocused()
    }

    @Test
    fun `Back ends the search before it leaves Settings`() {
        openSettings()
        searchFor("sle")

        pressBack()

        assertSearchClosed()
        harness.currentBackStack shouldBe [Settings]
    }

    @Test
    fun `the field's own Back ends the search, and the next one starts empty`() {
        openSettings()
        searchFor("sle")

        composeRule.onNodeWithContentDescription("Back").performClick()

        assertSearchClosed()
        composeRule.onNode(hasText("Search settings") and hasClickAction()).performClick()
        composeRule.onNode(field).assert(
            SemanticsMatcher("is empty") { it.config[SemanticsProperties.EditableText].text.isEmpty() },
        )
        calls.backs shouldBe 0
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `Escape ends the search`() {
        openSettings()
        searchFor("sle")

        composeRule.onNode(field).performKeyInput { pressKey(Key.Escape) }

        assertSearchClosed()
    }

    @Test
    fun `clearing the field keeps it open`() {
        openSettings()
        searchFor("sle")

        composeRule.onNodeWithContentDescription("Clear search").performClick()

        composeRule.onNode(field).assertIsFocused()
        result("Sleep after").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear search").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `on a tablet a result lands in its column`() {
        openSettings()
        searchFor("bedtime")

        result("Bedtime").performClick()
        composeRule.waitForIdle()

        assertSearchClosed()
        composeRule.onNode(anchoredTo(SettingId.BEDTIME)).assertIsDisplayed().assertIsFocused()
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `on a tablet only a tap beside the results ends the search`() {
        openSettings()
        searchFor("sle")

        composeRule.onNode(hasText("Sleep timer") and isHeading()).performTouchInput { click(centerLeft) }
        composeRule.onNode(field).performTouchInput { click(bottomCenter + Offset(0f, -1f)) }
        composeRule.waitForIdle()
        composeRule.onNode(field).assertExists()

        // The first root is the page: the field has just opened its cursor handle in a window of its own.
        composeRule.onAllNodes(isRoot())[0].performTouchInput { click(bottomLeft + Offset(20f, -20f)) }
        composeRule.waitForIdle()
        assertSearchClosed()
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `on a tablet the last result can be scrolled clear of the player`() {
        harness.composeBackStack(
            initialKey = Settings,
            koinModule = module { viewModel { searchViewModel() } },
        ) {
            entry<Settings> {
                CompositionLocalProvider(LocalNowPlayingInsets provides WindowInsets(bottom = 120.dp)) {
                    MaterialTheme { SettingsPage(search = koinViewModel(), calls = calls) }
                }
            }
        }
        searchFor("s")

        val results = composeRule.onNode(hasScrollToIndexAction())
        val window = composeRule.onRoot().getUnclippedBoundsInRoot()
        (window.bottom - results.getUnclippedBoundsInRoot().bottom >= 120.dp) shouldBe true
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun `a phone on its side gives the results the whole screen`() {
        openSettings()
        searchFor("sle")

        (composeRule.onNode(field).getUnclippedBoundsInRoot().top < 24.dp) shouldBe true
        result("Default timer").assertIsDisplayed()
    }

    @Test
    fun `two visits to one page are two routes`() {
        val first = SettingPage.DEVICES.routeTo(SettingLanding.on(SettingId.SIGN_OUT_OTHER_DEVICES))
        val second = SettingPage.DEVICES.routeTo(SettingLanding.on(SettingId.SIGN_OUT_OTHER_DEVICES))

        (first == second) shouldBe false
        SettingPage.SETTINGS.routeTo(SettingLanding.on(SettingId.THEME)) shouldBe null
    }
}
