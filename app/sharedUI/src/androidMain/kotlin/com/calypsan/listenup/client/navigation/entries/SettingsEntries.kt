package com.calypsan.listenup.client.navigation.entries

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.platform.LocalContext
import com.calypsan.listenup.client.appfunctions.supportsAssistantFunctions
import com.calypsan.listenup.client.design.theme.supportsDynamicColor
import com.calypsan.listenup.client.features.settings.HardcoverKeptOffScreen
import com.calypsan.listenup.client.features.settings.HardcoverMatchScreen
import com.calypsan.listenup.client.features.settings.HardcoverSettingsScreen
import com.calypsan.listenup.client.features.settings.NotificationSettingsScreen
import com.calypsan.listenup.client.features.settings.SettingsScreen
import com.calypsan.listenup.client.features.settings.TimeZonePickerScreen
import com.calypsan.listenup.client.features.settings.TimeZoneScreen
import com.calypsan.listenup.client.features.settings.search.SettingLanding
import com.calypsan.listenup.client.features.settings.search.SettingPage
import com.calypsan.listenup.client.navigation.Admin
import com.calypsan.listenup.client.navigation.popFrom
import com.calypsan.listenup.client.navigation.AdminCategories
import com.calypsan.listenup.client.navigation.Devices
import com.calypsan.listenup.client.navigation.HardcoverKeptOff
import com.calypsan.listenup.client.navigation.HardcoverMatch
import com.calypsan.listenup.client.navigation.HardcoverSettings
import com.calypsan.listenup.client.navigation.LicenseDetail
import com.calypsan.listenup.client.navigation.Licenses
import com.calypsan.listenup.client.navigation.NotificationSettings
import com.calypsan.listenup.client.navigation.Settings
import com.calypsan.listenup.client.navigation.Storage
import com.calypsan.listenup.client.navigation.TimeZonePicker
import com.calypsan.listenup.client.navigation.TimeZoneSettings
import com.calypsan.listenup.client.navigation.tvRoutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Settings navigation entries, including the Devices screen. */
internal fun EntryProviderScope<NavKey>.settingsEntries(
    backStack: NavBackStack<NavKey>,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
) {
    entry<Settings> {
        tvRoutes()?.let { routes ->
            TvSettingsEntry(frame = routes.frame(Settings), openLicenses = { backStack.add(Licenses) })
            return@entry
        }
        SettingsScreen(
            showDynamicColors = LocalContext.current.supportsDynamicColor(),
            showAssistantAccess = supportsAssistantFunctions(LocalContext.current),
            onNavigateToCategories = { backStack.add(AdminCategories) },
            onNavigateBack = {
                backStack.popFrom(Settings)
            },
            onOpenSetting = { page, landing -> page.routeTo(landing)?.let(backStack::add) },
            onNavigateToDevices = {
                backStack.add(Devices())
            },
            onNavigateToTimeZone = {
                backStack.add(TimeZoneSettings())
            },
            onNavigateToStorage = {
                backStack.add(Storage)
            },
            onNavigateToLicenses = {
                backStack.add(Licenses)
            },
            onNavigateToNotificationSettings = {
                backStack.add(NotificationSettings())
            },
            onNavigateToHardcover = {
                backStack.add(HardcoverSettings())
            },
        )
    }
    entry<HardcoverSettings> { route ->
        HardcoverSettingsScreen(
            landing = route.landing,
            onNavigateBack = {
                backStack.popFrom(route)
            },
            onFindMatch = { bookId -> backStack.add(HardcoverMatch(bookId)) },
            onOpenKeptOff = { backStack.add(HardcoverKeptOff) },
        )
    }
    entry<HardcoverMatch> { args ->
        HardcoverMatchScreen(
            bookId = args.bookId,
            onNavigateBack = {
                backStack.popFrom(args)
            },
            // The screen is gone once the link lands, so Undo rides the shell's snackbar and scope.
            onLinked = { message, undoLabel, undo ->
                backStack.popFrom(args)
                scope.launch {
                    val result =
                        snackbarHostState.showSnackbar(
                            message,
                            actionLabel = undoLabel,
                            duration = SnackbarDuration.Long,
                        )
                    if (result == SnackbarResult.ActionPerformed) undo()
                }
            },
        )
    }
    entry<HardcoverKeptOff> {
        HardcoverKeptOffScreen(
            onNavigateBack = {
                backStack.popFrom(HardcoverKeptOff)
            },
            // The shell's snackbar: when the last book syncs again this screen closes, and the message still shows.
            onSyncedAgain = { message, close ->
                if (close) backStack.popFrom(HardcoverKeptOff)
                scope.launch { snackbarHostState.showSnackbar(message) }
            },
        )
    }
    entry<NotificationSettings> { route ->
        NotificationSettingsScreen(
            landing = route.landing,
            onNavigateBack = {
                backStack.popFrom(route)
            },
        )
    }
    licenseEntries(backStack)
    entry<Storage> {
        com.calypsan.listenup.client.features.settings.StorageScreen(
            onNavigateBack = {
                backStack.popFrom(Storage)
            },
        )
    }
    entry<Devices> { route ->
        com.calypsan.listenup.client.features.settings.DevicesScreen(
            landing = route.landing,
            onBack = {
                backStack.popFrom(route)
            },
        )
    }
    entry<TimeZoneSettings> { route ->
        TimeZoneScreen(
            landing = route.landing,
            onBack = { backStack.popFrom(route) },
            onOpenPicker = { backStack.add(TimeZonePicker) },
        )
    }
    entry<TimeZonePicker> {
        TimeZonePickerScreen(
            onBack = { backStack.popFrom(TimeZonePicker) },
            onPicked = { backStack.popFrom(TimeZonePicker) },
        )
    }
}

private fun EntryProviderScope<NavKey>.licenseEntries(backStack: NavBackStack<NavKey>) {
    entry<Licenses> {
        tvRoutes()?.let { routes ->
            TvLicensesEntry(routes)
            return@entry
        }
        com.calypsan.listenup.client.features.settings.LicensesScreen(
            onNavigateBack = { backStack.popFrom(Licenses) },
            onLicenseClick = { uniqueId -> backStack.add(LicenseDetail(uniqueId)) },
        )
    }
    entry<LicenseDetail> { args ->
        tvRoutes()?.let { routes ->
            TvLicenseEntry(routes = routes, page = args)
            return@entry
        }
        com.calypsan.listenup.client.features.settings.LicenseDetailScreen(
            uniqueId = args.uniqueId,
            onNavigateBack = { backStack.popFrom(args) },
        )
    }
}

/** The page to open for a setting on it, or null when the setting is on Settings itself. */
internal fun SettingPage.routeTo(landing: SettingLanding): NavKey? =
    when (this) {
        SettingPage.SETTINGS -> null
        SettingPage.TIME_ZONE -> TimeZoneSettings(landing)
        SettingPage.DEVICES -> Devices(landing)
        SettingPage.HARDCOVER -> HardcoverSettings(landing)
        SettingPage.NOTIFICATIONS -> NotificationSettings(landing)
        SettingPage.ADMIN -> Admin(landing = landing)
    }
