package com.calypsan.listenup.client.features.settings.search

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.calypsan.listenup.api.dto.NotificationPreferenceDto
import com.calypsan.listenup.api.dto.admin.HardcoverSourceStatus
import com.calypsan.listenup.api.dto.hardcover.HardcoverSyncProblem
import com.calypsan.listenup.api.notifications.NotificationPreference
import com.calypsan.listenup.api.notifications.NotificationTypes
import com.calypsan.listenup.client.design.components.LandingAnchorKey
import com.calypsan.listenup.client.design.components.LandingHost
import com.calypsan.listenup.client.design.components.Unanchored
import com.calypsan.listenup.client.features.admin.AdminContent
import com.calypsan.listenup.client.features.admin.AdminFocus
import com.calypsan.listenup.client.features.admin.HardcoverSourceActions
import com.calypsan.listenup.client.features.settings.DevicesBody
import com.calypsan.listenup.client.features.settings.HardcoverSettingsContent
import com.calypsan.listenup.client.features.settings.NotificationPrefsContent
import com.calypsan.listenup.client.features.settings.TimeZoneSettings
import com.calypsan.listenup.client.presentation.admin.AdminUiState
import com.calypsan.listenup.client.presentation.admin.HardcoverTokenSave
import com.calypsan.listenup.client.presentation.settings.HardcoverSettingsUiState
import com.calypsan.listenup.client.presentation.hardcover.HardcoverSyncStatus
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.client.testing.Windows
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What can be searched for and what is there to land on are the same settings: everything in the index has its row on
 * the page it names, and every row on Settings can be found. A row added without either fails here by name.
 *
 * The window is tall enough for a lazy list to compose its every row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = TALL_PHONE)
class SettingsSearchDriftTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var index: List<IndexedSetting>

    /** The anchors of every row [page] shows, [Unanchored] for one nothing leads to. */
    private fun anchorsOf(
        landing: SettingLanding? = null,
        page: @Composable () -> Unit,
    ): List<Any> {
        composeRule.setContent {
            MaterialTheme {
                index = settingsIndex(EverythingOn)
                LandingHost(landing = landing, isLoaded = true) { page() }
            }
        }
        return composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(LandingAnchorKey), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[LandingAnchorKey] }
    }

    private fun indexed(page: SettingPage): List<SettingId> = index.filter { it.page == page }.map { it.entry.id }

    @Test
    fun `on Settings, every row can be found and everything found has its row`() {
        val anchors = anchorsOf { SettingsRows(shown = EverythingOn, calls = SettingsCalls()) }

        anchors shouldNotContain Unanchored
        anchors shouldContainExactlyInAnyOrder indexed(SettingPage.SETTINGS)
    }

    @Test
    fun `rows this device doesn't have are not in the index either`() {
        val little =
            EverythingOn.copy(
                state = EverythingOn.state.copy(serverUrl = null, serverVersion = null),
                dynamicColors = false,
                assistantAccess = false,
            )
        val anchors =
            anchorsOf {
                index = settingsIndex(little)
                SettingsRows(shown = little, calls = SettingsCalls())
            }

        anchors shouldContainExactlyInAnyOrder indexed(SettingPage.SETTINGS)
    }

    @Test
    fun `Time zone has the switch the index names`() {
        // The zone under the switch is found as the Time zone row on Settings, which leads here.
        val anchors =
            anchorsOf { TimeZoneSettings(state = EverythingOn.state, onAutomaticChange = {}, onOpenPicker = {}) }

        anchors.filter { it != Unanchored } shouldContainExactlyInAnyOrder indexed(SettingPage.TIME_ZONE)
    }

    @Test
    fun `Devices has the button the index names`() {
        anchorsOf { Devices(isWide = false) } shouldContainExactlyInAnyOrder indexed(SettingPage.DEVICES)
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `Devices has the button on a tablet too`() {
        anchorsOf { Devices(isWide = true) } shouldContainExactlyInAnyOrder indexed(SettingPage.DEVICES)
    }

    @Test
    fun `Hardcover has every row the index names`() {
        val anchors = anchorsOf { Hardcover(HardcoverSyncStatus.Idle) }

        anchors.filter { it != Unanchored } shouldContainExactlyInAnyOrder indexed(SettingPage.HARDCOVER)
    }

    @Test
    fun `while Hardcover is stalled, Sync now is the Try again button`() {
        val anchors =
            anchorsOf(landing = SettingLanding.on(SettingId.HARDCOVER_SYNC_NOW)) {
                Hardcover(HardcoverSyncStatus.Problem(HardcoverSyncProblem.PUSH_STALLED))
            }

        anchors.filter { it != Unanchored } shouldContainExactlyInAnyOrder indexed(SettingPage.HARDCOVER)
        composeRule.onNode(anchoredTo(SettingId.HARDCOVER_SYNC_NOW)).assertIsFocused()
    }

    @Test
    fun `Notifications has a row for every type the index names`() {
        anchorsOf { Notifications() } shouldContainExactlyInAnyOrder indexed(SettingPage.NOTIFICATIONS)
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `Notifications has every type on a tablet too`() {
        anchorsOf { Notifications() }.filter { it != Unanchored } shouldContainExactlyInAnyOrder
            indexed(SettingPage.NOTIFICATIONS)
    }

    @Test
    fun `the admin page has every server setting the index names`() {
        val anchors = anchorsOf { AdminPage() }

        anchors.filter { it != Unanchored } shouldContainExactlyInAnyOrder indexed(SettingPage.ADMIN)
    }

    @Test
    @Config(qualifiers = Windows.PHONE)
    fun `a server setting far down the admin page is reached`() {
        anchorsOf(landing = SettingLanding.on(SettingId.FILE_ORGANIZATION)) { AdminPage() }

        composeRule.onNode(anchoredTo(SettingId.FILE_ORGANIZATION)).assertIsFocused()
    }

    @Test
    @Config(qualifiers = Windows.PHONE)
    fun `the Hardcover rows on the admin page are reached`() {
        anchorsOf(landing = SettingLanding.on(SettingId.HARDCOVER_METADATA)) { AdminPage() }

        composeRule.onNode(anchoredTo(SettingId.HARDCOVER_METADATA)).assertIsFocused()
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `a server setting in the admin page's second list is reached on a tablet`() {
        anchorsOf(landing = SettingLanding.on(SettingId.LIBRARY_SETTINGS)) { AdminPage() }

        composeRule.onNode(anchoredTo(SettingId.LIBRARY_SETTINGS)).assertIsFocused()
    }

    @Test
    fun `landing on a text field lights it without putting the caret in it`() {
        anchorsOf(landing = SettingLanding.on(SettingId.SERVER_NAME)) { AdminPage() }

        val field = anchoredTo(SettingId.SERVER_NAME)
        composeRule.onNode(field, useUnmergedTree = true).assertIsFocused()
        composeRule
            .onAllNodes(field and hasAnyDescendant(isFocused()), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .size shouldBe 0
        composeRule.onRoot().assertExists()
    }

    private fun anchoredTo(setting: SettingId) = SemanticsMatcher.expectValue(LandingAnchorKey, setting)

    @Composable
    private fun Devices(isWide: Boolean) =
        DevicesBody(
            state = ThreeDevices,
            isWide = isWide,
            onBack = {},
            onRevokeDevice = {},
            onSignOutOthers = {},
            onRetry = {},
        )

    @Composable
    private fun Hardcover(sync: HardcoverSyncStatus) =
        HardcoverSettingsContent(
            state =
                HardcoverSettingsUiState.Connected(
                    username = "reader",
                    since = 1_790_424_000_000L,
                    isDisconnecting = false,
                    sync = sync,
                    isMatchListKnown = true,
                    keptOffBookCount = 2,
                ),
            isWide = false,
            onConnect = {},
            onOpenHardcover = {},
            onCancelLinking = {},
            onDisconnect = {},
            onSyncNow = {},
            onSetShareMode = {},
            onSendHistory = {},
            onDismissHistory = {},
            onFindMatch = {},
            onOpenKeptOff = {},
        )

    @Composable
    private fun Notifications() =
        NotificationPrefsContent(
            prefs =
                NotificationTypes.all.keys.map { type ->
                    NotificationPreferenceDto(
                        type = type,
                        preference = NotificationPreference(inApp = true, push = true),
                        pushEligible = true,
                    )
                },
            onChange = { _, _ -> },
        )

    @Composable
    private fun AdminPage() =
        AdminContent(
            state = AdminUiState.Ready(),
            focus = AdminFocus.TOP,
            onRegistrationPolicyChange = {},
            onApproveUserClick = {},
            onDenyUserClick = {},
            onDeleteUserClick = {},
            onUserClick = {},
            onCopyInviteClick = {},
            onRevokeInviteClick = {},
            onApprovePasswordResetClick = {},
            onDenyPasswordResetClick = {},
            onInviteClick = {},
            onCollectionsClick = {},
            onCategoriesClick = {},
            onBackupClick = {},
            onImportClick = {},
            onUploadBooksClick = {},
            onInboxClick = {},
            onLibrarySettingsClick = {},
            onOrganizeClick = {},
            serverName = "Rig",
            onServerNameChange = {},
            remoteUrl = "",
            onRemoteUrlChange = {},
            holdNewBooksForReview = false,
            onHoldNewBooksForReviewChange = {},
            pushNotificationsEnabled = true,
            onPushNotificationsEnabledChange = {},
            ratingSources = [],
            onRatingSourceEnabledChange = { _, _ -> },
            metadataRegion = "us",
            onMetadataRegionChange = {},
            hardcoverSource = HardcoverSourceStatus(),
            hardcoverTokenSave = HardcoverTokenSave.Idle,
            hardcoverActions = HardcoverSourceActions(),
        )
}

private const val TALL_PHONE = "w400dp-h6000dp"
