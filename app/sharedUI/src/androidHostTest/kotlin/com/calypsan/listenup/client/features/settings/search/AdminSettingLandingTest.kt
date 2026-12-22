package com.calypsan.listenup.client.features.settings.search

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.calypsan.listenup.api.dto.admin.HardcoverSourceStatus
import com.calypsan.listenup.api.dto.admin.RatingSourceStatus
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.sync.ExternalRatingSource
import com.calypsan.listenup.client.design.components.LandingAnchorKey
import com.calypsan.listenup.client.design.components.LandingHost
import com.calypsan.listenup.client.features.admin.isSettled
import com.calypsan.listenup.client.presentation.admin.AdminSettingsUiState
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.client.testing.Windows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Landing on the admin page, whose rating sources and Hardcover group come after the rest of its settings. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = Windows.PHONE)
class AdminSettingLandingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var settings: AdminSettingsUiState by mutableStateOf(AdminSettingsUiState.Ready())

    private val twoSources =
        [ExternalRatingSource.AUDIBLE, ExternalRatingSource.HARDCOVER].map {
            RatingSourceStatus(it, enabled = true, lastFetchedAt = null, lastError = null)
        }

    private fun openAt(setting: SettingId) {
        val landing = SettingLanding.on(setting)
        composeRule.setContent {
            MaterialTheme {
                LandingHost(landing = landing, isLoaded = settings.isSettled()) {
                    val ready = settings as? AdminSettingsUiState.Ready
                    AdminPage(ratingSources = ready?.ratingSources.orEmpty(), hardcoverSource = ready?.hardcoverSource)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun row(setting: SettingId) =
        composeRule.onNode(SemanticsMatcher.expectValue(LandingAnchorKey, setting), useUnmergedTree = true)

    private fun assertAtTheTop() {
        row(SettingId.SERVER_NAME).assertIsDisplayed()
        composeRule.onAllNodes(isFocused()).assertCountEquals(0)
    }

    @Test
    fun `the Hardcover group is waited for when it comes after the page`() {
        openAt(SettingId.HARDCOVER_API_TOKEN)
        assertAtTheTop()

        settings = AdminSettingsUiState.Ready(ratingSources = twoSources)
        composeRule.waitForIdle()
        assertAtTheTop()

        settings =
            AdminSettingsUiState.Ready(
                ratingSources = twoSources,
                hardcoverSource = HardcoverSourceStatus(),
                areSourcesSettled = true,
            )
        composeRule.waitForIdle()

        row(SettingId.HARDCOVER_API_TOKEN).assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun `without the Hardcover group the page stays at its top`() {
        openAt(SettingId.HARDCOVER_METADATA)

        settings = AdminSettingsUiState.Ready(areSourcesSettled = true)
        composeRule.waitForIdle()

        assertAtTheTop()
    }

    @Test
    fun `rows that come late are above the lit row before it is landed on`() {
        openAt(SettingId.STORE_REGION)
        assertAtTheTop()

        settings = AdminSettingsUiState.Ready(ratingSources = twoSources, areSourcesSettled = true)
        composeRule.waitForIdle()

        row(SettingId.STORE_REGION).assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun `when the settings don't load at all, the page is all there is to show`() {
        settings = AdminSettingsUiState.Loading
        openAt(SettingId.HARDCOVER_API_TOKEN)

        settings = AdminSettingsUiState.Error(TransportError.NetworkUnavailable())
        composeRule.waitForIdle()

        assertAtTheTop()
    }
}
