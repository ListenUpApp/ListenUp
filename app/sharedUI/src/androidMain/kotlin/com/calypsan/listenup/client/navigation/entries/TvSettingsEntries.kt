package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.design.signingOutOr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.components.UserAvatar
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.settings.rememberLicenseRows
import com.calypsan.listenup.client.features.tv.TvLicensePage
import com.calypsan.listenup.client.features.tv.TvLicensesPage
import com.calypsan.listenup.client.features.tv.TvPageFrame
import com.calypsan.listenup.client.features.tv.TvSettings
import com.calypsan.listenup.client.features.tv.TvSettingsActions
import com.calypsan.listenup.client.features.tv.TvSettingsScreen
import com.calypsan.listenup.client.navigation.LicenseDetail
import com.calypsan.listenup.client.navigation.Licenses
import com.calypsan.listenup.client.navigation.TvRoutes
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.presentation.settings.SettingsViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** Settings on a television: the few that matter there. */
@Composable
internal fun TvSettingsEntry(
    frame: TvPageFrame,
    openLicenses: () -> Unit,
    settings: SettingsViewModel = koinViewModel(),
    users: UserRepository = koinInject(),
) {
    val state by settings.state.collectAsStateWithLifecycle()
    val user by remember(users) { users.observeCurrentUser() }.collectAsStateWithLifecycle(initialValue = null)
    val profiles = LocalDeviceProfiles.current
    val name = profiles?.run { firstName.ifBlank { null } } ?: user?.displayName.orEmpty()
    RoomTheme {
        TvSettingsScreen(
            settings = state.onTelevision(),
            name = name,
            picture = user?.run { { UserAvatar(id.value, AvatarSize.Medium, fallbackName = name) } },
            actions =
                TvSettingsActions(
                    skipBack = settings::setDefaultSkipBackwardSec,
                    skipForward = settings::setDefaultSkipForwardSec,
                    speed = settings::setDefaultPlaybackSpeed,
                    sleep = settings::setDefaultSleepTimerMin,
                    rewindOnResume = settings::setAutoRewindEnabled,
                    openLicenses = openLicenses,
                    signingOut = profiles.signingOutOr(alone = settings.signingOut),
                    switchProfile = profiles?.takeIf { it.isShared }?.switchProfile,
                ),
            frame = frame,
        )
    }
}

private fun SettingsUiState.onTelevision(): TvSettings =
    TvSettings(
        skipBackSec = defaultSkipBackwardSec,
        skipForwardSec = defaultSkipForwardSec,
        speed = defaultPlaybackSpeed,
        sleepMinutes = defaultSleepTimerMin,
        canTurnSleepOff = sleepTimerOffAvailability.isAvailable,
        rewindsOnResume = autoRewindEnabled,
        serverName = serverName ?: serverUrl,
        serverVersion = serverVersion,
        appVersion = appVersion,
    )

/** Everything the app is built with, on a television. */
@Composable
internal fun TvLicensesEntry(routes: TvRoutes) {
    val licenses by rememberLicenseRows()
    RoomTheme {
        TvLicensesPage(
            licenses = licenses,
            frame = routes.frame(Licenses),
            open = { routes.backStack.add(LicenseDetail(it.uniqueId)) },
        )
    }
}

/** One licence on a television. Nothing shows until the licences are read, which takes a moment. */
@Composable
internal fun TvLicenseEntry(
    routes: TvRoutes,
    page: LicenseDetail,
) {
    val licenses by rememberLicenseRows()
    val frame = routes.frame(page)
    RoomTheme {
        licenses.firstOrNull { it.uniqueId == page.uniqueId }?.let { TvLicensePage(license = it, frame = frame) }
    }
}
