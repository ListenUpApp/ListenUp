package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.api.sync.ExternalRatingSource
import com.calypsan.listenup.api.dto.admin.HardcoverSourceStatus
import com.calypsan.listenup.api.dto.admin.RatingSourceStatus
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.presentation.admin.AdminSettingsUiState
import com.calypsan.listenup.client.presentation.admin.AdminUiState
import com.calypsan.listenup.client.presentation.settings.DeviceRow
import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.HardcoverSettingsUiState
import com.calypsan.listenup.client.presentation.notifications.NotificationPrefsUiState
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.features.admin.fixedAdmin
import com.calypsan.listenup.web.features.admin.fixedServerSettings
import com.calypsan.listenup.web.features.devices.fixedDevices
import com.calypsan.listenup.web.features.hardcover.fixedHardcover
import com.calypsan.listenup.web.features.notifications.fixedNotificationPrefs
import com.calypsan.listenup.web.features.notifications.pref
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Router
import kotlinx.coroutines.flow.flowOf

/** Settings with every row it can have: bedtime on, a zone to name, a server that says its version. */
internal val FULL_SETTINGS =
    SettingsUiState(
        isLoading = false,
        serverUrl = "https://listenup.example",
        serverVersion = "0.9.21",
        bedtime = BedtimeSettings.DEFAULT.copy(enabled = true),
        deviceZone = TimeZoneEntry("Europe/London", "London", "Europe", "GMT+0"),
    )

internal val HARDCOVER_CONNECTED =
    HardcoverSettingsUiState.Connected(username = "simon", since = 0L, isDisconnecting = false, keptOffBookCount = 2)

internal val TWO_DEVICES =
    DevicesUiState.Ready([device("s1", "This browser", isCurrent = true), device("s2", "Pixel 9", isCurrent = false)])

private val SERVER_SETTINGS =
    AdminSettingsUiState.Ready(
        serverName = "Home",
        ratingSources =
            [
                RatingSourceStatus(
                    source = ExternalRatingSource.entries.first(),
                    enabled = true,
                    lastFetchedAt = null,
                    lastError = null,
                ),
            ],
        hardcoverSource = HardcoverSourceStatus(),
    )

private fun device(
    id: String,
    name: String,
    isCurrent: Boolean,
) = DeviceRow(sessionId = id, displayName = name, secondary = "ListenUp 1.0.0", lastUsedAt = 0L, isCurrent = isCurrent)

/** The whole app opened at [path] in [frame], with Settings and the pages under it full of everything they can show. */
internal fun openSettingsApp(
    path: String,
    frame: ViewportFrame,
    search: FakeSettingsSearch = FakeSettingsSearch(),
    settings: OpenSettings =
        fixedSettings(
            FULL_SETTINGS,
            hardcoverRow = HardcoverRowState.Connected("simon"),
            canCurateLibrary = true,
            downloadLogs = {},
        ),
    devices: DevicesUiState = TWO_DEVICES,
    hardcover: HardcoverSettingsUiState = HARDCOVER_CONNECTED,
    onSignOutOthers: () -> Unit = {},
): Router =
    mountAt(
        path,
        isAdmin = flowOf(true),
        openSettings = settings,
        openSettingsSearch = search.open,
        openDevices = fixedDevices(devices, onSignOutOthers = onSignOutOthers),
        openHardcover = fixedHardcover(hardcover),
        openNotificationPrefs =
            fixedNotificationPrefs(
                NotificationPrefsUiState.Data(NOTIFICATION_TYPES.map { pref(type = it) }),
            ),
        openAdmin = fixedAdmin(AdminUiState.Ready()),
        openServerSettings = fixedServerSettings(SERVER_SETTINGS),
        into = frame,
    ).second

private val NOTIFICATION_TYPES =
    [
        "campfire_invite",
        "registration_decision",
        "registration_approval",
        "hardcover_reconnect",
        "hardcover_api_token_unusable",
    ]
