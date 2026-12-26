package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.presentation.settings.search.SettingEntry
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.web.nav.Route
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.SETTING_QUERY_KEY

private const val ADMIN_SECTION = "Admin"

private const val ACCOUNT_SECTION = "Account"

/**
 * Where a setting's row is: the page it is on, the heading its results go under, and how that page is named after
 * the heading. [page] is null for a row on Settings itself.
 */
private enum class SettingPlace(
    val section: String,
    val page: String?,
    val route: Route,
) {
    SERVER_SETTINGS(ADMIN_SECTION, "Server settings", Routes.Admin.serverSettings),
    WHO_CAN_JOIN(ADMIN_SECTION, "Who can join", Routes.Admin.root),
    PEOPLE(ADMIN_SECTION, "People", Routes.Admin.root),
    APPEARANCE("Appearance", null, Routes.settings),
    PLAYBACK("Playback", null, Routes.settings),
    SLEEP_TIMER("Sleep timer", null, Routes.settings),
    LIBRARY("Library", null, Routes.settings),
    LISTENING_STATS("Listening stats", null, Routes.settings),
    ACCOUNT(ACCOUNT_SECTION, null, Routes.settings),
    DEVICES(ACCOUNT_SECTION, "Devices", Routes.settingsDevices),
    NOTIFICATIONS(ACCOUNT_SECTION, "Notifications", Routes.settingsNotifications),
    HARDCOVER(ACCOUNT_SECTION, "Hardcover", Routes.settingsHardcover),
    ABOUT("About", null, Routes.settings),
}

/** One setting web has: its row's own words, and where the row is. */
private class WebSetting(
    val id: SettingId,
    val title: String,
    val place: SettingPlace,
)

/**
 * Every setting web has, in the order the pages show them, the admin's first. The titles are the rows' own words;
 * `SettingsSearchCoverageTest` holds each one to a row on the page it names, and each row on Settings to a line here.
 *
 * Not here, because a browser has no such row: dynamic colours, haptics, assistant access, Wi-Fi-only downloads,
 * storage, and signing out, which is the account menu's.
 */
private val WEB_SETTINGS: List<WebSetting> =
    [
        WebSetting(SettingId.REGISTRATION, "Registration", SettingPlace.WHO_CAN_JOIN),
        WebSetting(SettingId.LIBRARY_SETTINGS, "Library folders", SettingPlace.PEOPLE),
        WebSetting(SettingId.FILE_ORGANIZATION, "File organization", SettingPlace.PEOPLE),
        WebSetting(SettingId.SERVER_NAME, "Server name", SettingPlace.SERVER_SETTINGS),
        WebSetting(SettingId.REMOTE_URL, "Remote URL", SettingPlace.SERVER_SETTINGS),
        WebSetting(SettingId.HOLD_NEW_BOOKS, "Hold new books for review", SettingPlace.SERVER_SETTINGS),
        WebSetting(SettingId.SERVER_PUSH_NOTIFICATIONS, "Push notifications", SettingPlace.SERVER_SETTINGS),
        WebSetting(SettingId.RATING_SOURCES, "Rating sources", SettingPlace.SERVER_SETTINGS),
        WebSetting(SettingId.STORE_REGION, "Store region", SettingPlace.SERVER_SETTINGS),
        WebSetting(SettingId.HARDCOVER_API_TOKEN, "API token", SettingPlace.SERVER_SETTINGS),
        WebSetting(SettingId.HARDCOVER_METADATA, "Hardcover metadata", SettingPlace.SERVER_SETTINGS),
        WebSetting(SettingId.THEME, "Theme", SettingPlace.APPEARANCE),
        WebSetting(SettingId.DEFAULT_SPEED, "Default speed", SettingPlace.PLAYBACK),
        WebSetting(SettingId.DEFAULT_VOLUME_BOOST, "Default volume boost", SettingPlace.PLAYBACK),
        WebSetting(SettingId.SKIP_BACKWARD, "Skip back", SettingPlace.PLAYBACK),
        WebSetting(SettingId.SKIP_FORWARD, "Skip forward", SettingPlace.PLAYBACK),
        WebSetting(SettingId.AUTO_REWIND, "Rewind a little when you come back to a book", SettingPlace.PLAYBACK),
        WebSetting(SettingId.DEFAULT_SLEEP_TIMER, "Default sleep timer", SettingPlace.SLEEP_TIMER),
        WebSetting(SettingId.BEDTIME, "Bedtime", SettingPlace.SLEEP_TIMER),
        WebSetting(SettingId.BEDTIME_STARTS, "Starts", SettingPlace.SLEEP_TIMER),
        WebSetting(SettingId.BEDTIME_ENDS, "Ends", SettingPlace.SLEEP_TIMER),
        WebSetting(SettingId.BEDTIME_SLEEP_AFTER, "Sleep after", SettingPlace.SLEEP_TIMER),
        WebSetting(SettingId.CATEGORIES, "Categories", SettingPlace.LIBRARY),
        WebSetting(SettingId.IGNORE_ARTICLES, "Ignore articles when sorting", SettingPlace.LIBRARY),
        WebSetting(SettingId.HIDE_SINGLE_BOOK_SERIES, "Hide series that contain only one book", SettingPlace.LIBRARY),
        WebSetting(SettingId.TIME_ZONE_AUTOMATIC, "Set time zone automatically", SettingPlace.LISTENING_STATS),
        WebSetting(SettingId.TIME_ZONE, "Time zone", SettingPlace.LISTENING_STATS),
        WebSetting(SettingId.DEVICES, "Devices you are signed in on", SettingPlace.ACCOUNT),
        WebSetting(SettingId.SIGN_IN_DEVICE, "Sign in a device", SettingPlace.DEVICES),
        WebSetting(SettingId.SIGN_OUT_OTHER_DEVICES, "Sign out all other devices", SettingPlace.DEVICES),
        WebSetting(SettingId.NOTIFICATIONS, "Which notifications reach you", SettingPlace.ACCOUNT),
        WebSetting(SettingId.NOTIFY_CAMPFIRE_INVITES, "Campfire invites", SettingPlace.NOTIFICATIONS),
        WebSetting(SettingId.NOTIFY_REGISTRATION_DECISIONS, "Registration decisions", SettingPlace.NOTIFICATIONS),
        WebSetting(SettingId.NOTIFY_PENDING_REGISTRATIONS, "Pending registrations", SettingPlace.NOTIFICATIONS),
        WebSetting(SettingId.NOTIFY_HARDCOVER_CONNECTION, "Hardcover connection problems", SettingPlace.NOTIFICATIONS),
        WebSetting(SettingId.NOTIFY_HARDCOVER_API_TOKEN, "Hardcover API token problems", SettingPlace.NOTIFICATIONS),
        WebSetting(SettingId.HARDCOVER, "Hardcover", SettingPlace.ACCOUNT),
        WebSetting(SettingId.HARDCOVER_SYNC_NOW, "Sync now", SettingPlace.HARDCOVER),
        WebSetting(SettingId.HARDCOVER_KEPT_OFF, "Kept off Hardcover", SettingPlace.HARDCOVER),
        WebSetting(SettingId.HARDCOVER_SHARE_MODE, "Update Hardcover", SettingPlace.HARDCOVER),
        WebSetting(SettingId.HARDCOVER_DISCONNECT, "Disconnect", SettingPlace.HARDCOVER),
        WebSetting(SettingId.APP_VERSION, "App version", SettingPlace.ABOUT),
        WebSetting(SettingId.SERVER_ADDRESS, "Server", SettingPlace.ABOUT),
        WebSetting(SettingId.SERVER_VERSION, "Server version", SettingPlace.ABOUT),
        WebSetting(SettingId.LICENSES, "Open source licenses", SettingPlace.ABOUT),
        WebSetting(SettingId.LOGS, "Download logs", SettingPlace.ABOUT),
    ]

/**
 * The entries Search in Settings looks through, as this page stands now: [state] and [hardcoverRow] give the
 * descriptions the rows show, and a row this browser cannot show is left out. Who may find the rest is the shared
 * search's to decide.
 */
internal fun settingEntries(
    state: SettingsUiState,
    hardcoverRow: HardcoverRowState?,
    hasLogs: Boolean,
): List<SettingEntry> =
    WEB_SETTINGS
        .filter { setting ->
            when (setting.id) {
                SettingId.TIME_ZONE -> statsZoneLabel(state.statsTimeZone, state.deviceZone) != null
                SettingId.SERVER_VERSION -> state.serverVersion != null
                SettingId.LOGS -> hasLogs
                else -> true
            }
        }.map { setting ->
            SettingEntry(
                id = setting.id,
                title = setting.title,
                description = descriptionOf(setting.id, state, hardcoverRow),
                section = setting.place.section,
                pages = listOfNotNull(setting.place.page),
                keywords = SETTING_KEYWORDS.getValue(setting.id),
            )
        }

/** The line a row on Settings shows under its name. A row on a deeper page shows its path there instead. */
private fun descriptionOf(
    id: SettingId,
    state: SettingsUiState,
    hardcoverRow: HardcoverRowState?,
): String? =
    when (id) {
        SettingId.BEDTIME -> bedtimeHint(state.bedtime.enabled)
        SettingId.CATEGORIES -> CATEGORIES_HINT
        SettingId.TIME_ZONE_AUTOMATIC -> AUTOMATIC_ZONE_HINT
        SettingId.HARDCOVER -> hardcoverRow?.let(::hardcoverSubtitle)
        SettingId.LOGS -> LOGS_HINT
        else -> null
    }

/** What [id]'s row is called on web, or null when web has no such row. */
internal fun settingTitle(id: SettingId): String? = WEB_SETTINGS.firstOrNull { it.id == id }?.title

/** The address that opens [id]'s page at its row, or null when web has no such row. */
internal fun landingRouteFor(id: SettingId): Route? =
    WEB_SETTINGS
        .firstOrNull { it.id == id }
        ?.place
        ?.route
        ?.let { page -> Route(page.segments, page.query + (SETTING_QUERY_KEY to id.anchor)) }
