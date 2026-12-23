package com.calypsan.listenup.client.features.settings.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.api.dto.admin.HardcoverSourceStatus
import com.calypsan.listenup.api.dto.admin.RatingSourceStatus
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.stats.TimeZoneCatalog
import com.calypsan.listenup.client.features.admin.AdminContent
import com.calypsan.listenup.client.features.admin.AdminFocus
import com.calypsan.listenup.client.features.admin.HardcoverSourceActions
import com.calypsan.listenup.client.features.settings.SettingsActions
import com.calypsan.listenup.client.features.settings.SettingsContent
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.presentation.admin.AdminUiState
import com.calypsan.listenup.client.presentation.admin.HardcoverTokenSave
import com.calypsan.listenup.client.presentation.settings.DeviceRow
import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchViewModel
import dev.mokkery.mock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/** Settings with everything on: every row this device could have is there. */
internal val EverythingOn =
    SettingsShown(
        state =
            SettingsUiState(
                isLoading = false,
                appVersion = "0.9.20",
                serverUrl = "https://books.example",
                serverVersion = "0.9.20",
                defaultSleepTimerMin = 30,
                bedtime = BedtimeSettings.DEFAULT.copy(enabled = true),
                deviceZone = TimeZoneCatalog.entry("Europe/London"),
            ),
        dynamicColors = true,
        assistantAccess = true,
        hardcover = HardcoverRowState.Connected("reader"),
    )

/** The search as [SettingsSearchViewModel] runs it for an admin or a member, with Hardcover connected and Bedtime on. */
internal fun searchViewModel(
    isAdmin: Boolean = true,
    hardcoverAnswers: Boolean = true,
    statsTimeZone: FeatureAvailability = FeatureAvailability.Available,
): SettingsSearchViewModel =
    SettingsSearchViewModel(
        userRepository = Users(isAdmin),
        permissionsRepository = Curators(isAdmin),
        hardcoverRepository = if (hardcoverAnswers) ConnectedHardcover() else SilentHardcover(),
        userPreferencesRepository = BedtimeOn(),
        statsTimeZoneAvailability = flowOf(statsTimeZone),
    )

private class Users(
    private val isAdmin: Boolean,
) : UserRepository by mock() {
    override fun observeIsAdmin(): Flow<Boolean> = flowOf(isAdmin)
}

private class Curators(
    private val canCurate: Boolean,
) : PermissionsRepository {
    override fun observeCan(permission: Permission): Flow<Boolean> = flowOf(canCurate)
}

private class ConnectedHardcover : HardcoverRepository by mock() {
    override fun observeConnection(): Flow<HardcoverConnection> =
        flowOf(HardcoverConnection.Connected("reader", since = 1_790_424_000_000L, keptOffBookCount = 2))
}

/** A server that hasn't said anything about Hardcover yet, or can't be reached. */
private class SilentHardcover : HardcoverRepository by mock() {
    override fun observeConnection(): Flow<HardcoverConnection> = emptyFlow()
}

private class BedtimeOn : UserPreferencesRepository by mock() {
    override fun observePreferences(): Flow<UserPreferences> =
        flowOf(
            UserPreferences(
                defaultPlaybackSpeed = 1.0f,
                defaultVolumeBoostDb = 0.0f,
                defaultSkipForwardSec = 30,
                defaultSkipBackwardSec = 10,
                defaultSleepTimerMin = 30,
                bedtime = BedtimeSettings.DEFAULT.copy(enabled = true),
            ),
        )
}

/** What [SettingsPage] was asked to do besides searching. */
internal class SettingsCalls {
    val opened = mutableListOf<Pair<SettingPage, SettingLanding>>()
    var backs = 0
    var changes = 0
}

/** Settings as the app shows it, search included, over [search] and [shown]. */
@Composable
internal fun SettingsPage(
    search: SettingsSearchViewModel,
    calls: SettingsCalls,
    shown: SettingsShown = EverythingOn,
) {
    val results by search.uiState.collectAsStateWithLifecycle()
    SearchableSettings(
        shown = shown,
        results = results,
        onEntriesChange = search::setEntries,
        onQueryChange = search::setQuery,
        onOpenPage = { page, landing -> calls.opened += page to landing },
        onBack = { calls.backs++ },
    ) { modifier, searchField ->
        SettingsRows(shown = shown, calls = calls, modifier = modifier, searchField = searchField)
    }
}

/** The rows of Settings, every one of them offered. */
@Composable
internal fun SettingsRows(
    shown: SettingsShown,
    calls: SettingsCalls,
    modifier: Modifier = Modifier,
    searchField: @Composable () -> Unit = {},
) {
    val change: (Any?) -> Unit = { calls.changes++ }
    SettingsContent(
        state = shown.state,
        actions =
            SettingsActions(
                onThemeModeChange = change,
                onDynamicColorsChange = change,
                onPlaybackSpeedChange = change,
                onVolumeBoostChange = change,
                onSkipForwardChange = change,
                onSkipBackwardChange = change,
                onAutoRewindChange = change,
                onSleepTimerChange = change,
                onBedtimeEnabledChange = change,
                onBedtimeWindowChange = { _, _ -> change(null) },
                onBedtimeLengthChange = change,
                onIgnoreTitleArticlesChange = change,
                onHideSingleBookSeriesChange = change,
                onHapticFeedbackChange = change,
                onWifiOnlyDownloadsChange = change,
            ),
        showDynamicColors = shown.dynamicColors,
        showSleepTimer = true,
        onNavigateToDevices = {},
        onNavigateToStorage = {},
        onNavigateToLicenses = {},
        onNavigateToNotificationSettings = {},
        onSignOutClick = { change(null) },
        onShareLogs = { change(null) },
        hardcoverRow = shown.hardcover,
        onNavigateToCategories = {},
        assistantAccessEnabled = false.takeIf { shown.assistantAccess },
        onAssistantAccessChange = change,
        onNavigateToTimeZone = {},
        searchField = searchField,
        modifier = modifier,
    )
}

private val AN_HOUR_AGO = System.currentTimeMillis() - 3_600_000

/** Three devices signed in, this one first. */
internal val ThreeDevices =
    DevicesUiState.Ready(
        [
            DeviceRow(
                "s1",
                "Pixel 10",
                "ListenUp 0.9.20",
                lastUsedAt = AN_HOUR_AGO,
                isCurrent = true,
                deviceType = "phone",
            ),
            DeviceRow(
                "s2",
                "Living room tablet",
                "ListenUp 0.9.20",
                lastUsedAt = AN_HOUR_AGO,
                isCurrent = false,
                deviceType = "tablet",
            ),
            DeviceRow(
                "s3",
                "Firefox on Linux",
                "ListenUp Web",
                lastUsedAt = AN_HOUR_AGO,
                isCurrent = false,
                deviceType = "web",
            ),
        ],
    )

/** The admin page under its bar, with what has loaded of it. */
@Composable
internal fun AdminPage(
    ratingSources: List<RatingSourceStatus> = [],
    hardcoverSource: HardcoverSourceStatus? = HardcoverSourceStatus(),
    holdNewBooksAvailability: FeatureAvailability = FeatureAvailability.Available,
    metadataRegionAvailability: FeatureAvailability = FeatureAvailability.Available,
) = AdminContent(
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
    holdNewBooksAvailability = holdNewBooksAvailability,
    pushNotificationsEnabled = true,
    onPushNotificationsEnabledChange = {},
    ratingSources = ratingSources,
    onRatingSourceEnabledChange = { _, _ -> },
    metadataRegion = "us",
    onMetadataRegionChange = {},
    metadataRegionAvailability = metadataRegionAvailability,
    hardcoverSource = hardcoverSource,
    hardcoverTokenSave = HardcoverTokenSave.Idle,
    hardcoverActions = HardcoverSourceActions(),
)
