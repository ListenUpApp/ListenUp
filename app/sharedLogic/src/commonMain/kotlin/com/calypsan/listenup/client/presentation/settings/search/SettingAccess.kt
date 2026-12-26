package com.calypsan.listenup.client.presentation.settings.search

import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.settings.search.SettingRequirement.ADMIN
import com.calypsan.listenup.client.presentation.settings.search.SettingRequirement.BEDTIME_ON
import com.calypsan.listenup.client.presentation.settings.search.SettingRequirement.CURATE_LIBRARY
import com.calypsan.listenup.client.presentation.settings.search.SettingRequirement.HARDCOVER_CONNECTED
import com.calypsan.listenup.client.presentation.settings.search.SettingRequirement.HARDCOVER_KEEPS_BOOKS_OFF
import com.calypsan.listenup.client.presentation.settings.search.SettingRequirement.HARDCOVER_OFFERED
import com.calypsan.listenup.client.presentation.settings.search.SettingRequirement.NONE
import com.calypsan.listenup.client.presentation.settings.search.SettingRequirement.STATS_TIME_ZONE_SUPPORTED
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** What must be true before a listener can find a setting. */
internal enum class SettingRequirement {
    /** Everyone can find it. */
    NONE,

    /** An admin. */
    ADMIN,

    /** Someone who may curate the library; admins always may. */
    CURATE_LIBRARY,

    /** The server offers Hardcover. */
    HARDCOVER_OFFERED,

    /** The listener's Hardcover account is connected and working. */
    HARDCOVER_CONNECTED,

    /** Connected, with at least one book kept off Hardcover: its row shows only then. */
    HARDCOVER_KEEPS_BOOKS_OFF,

    /** Bedtime is on: its hours show only then. */
    BEDTIME_ON,

    /** The server can keep a stats time zone: the page with this setting opens only then. */
    STATS_TIME_ZONE_SUPPORTED,
}

/**
 * Who can find each setting: the one table every platform goes by. Whether a platform or a device has the setting at
 * all is not in it; that is for the platform's own list of entries. No `else`, so a new setting has to choose.
 */
internal val SettingId.requirement: SettingRequirement
    get() =
        when (this) {
            SettingId.THEME,
            SettingId.DYNAMIC_COLORS,
            SettingId.DEFAULT_SPEED,
            SettingId.DEFAULT_VOLUME_BOOST,
            SettingId.SKIP_FORWARD,
            SettingId.SKIP_BACKWARD,
            SettingId.AUTO_REWIND,
            SettingId.DEFAULT_SLEEP_TIMER,
            SettingId.BEDTIME,
            SettingId.IGNORE_ARTICLES,
            SettingId.HIDE_SINGLE_BOOK_SERIES,
            SettingId.TIME_ZONE,
            SettingId.SERVER_ADDRESS,
            SettingId.DEVICES,
            SettingId.SIGN_IN_DEVICE,
            SettingId.SIGN_OUT_OTHER_DEVICES,
            SettingId.HAPTIC_FEEDBACK,
            SettingId.ASSISTANT_ACCESS,
            SettingId.SIGN_OUT,
            SettingId.WIFI_ONLY_DOWNLOADS,
            SettingId.MANAGE_STORAGE,
            SettingId.NOTIFICATIONS,
            SettingId.NOTIFY_CAMPFIRE_INVITES,
            SettingId.NOTIFY_REGISTRATION_DECISIONS,
            SettingId.APP_VERSION,
            SettingId.SERVER_VERSION,
            SettingId.LICENSES,
            SettingId.LOGS,
            -> NONE

            SettingId.BEDTIME_STARTS,
            SettingId.BEDTIME_ENDS,
            SettingId.BEDTIME_SLEEP_AFTER,
            -> BEDTIME_ON

            SettingId.TIME_ZONE_AUTOMATIC -> STATS_TIME_ZONE_SUPPORTED

            SettingId.CATEGORIES -> CURATE_LIBRARY

            SettingId.HARDCOVER,
            SettingId.NOTIFY_HARDCOVER_CONNECTION,
            -> HARDCOVER_OFFERED

            SettingId.HARDCOVER_SHARE_MODE,
            SettingId.HARDCOVER_SYNC_NOW,
            SettingId.HARDCOVER_DISCONNECT,
            -> HARDCOVER_CONNECTED

            SettingId.HARDCOVER_KEPT_OFF -> HARDCOVER_KEEPS_BOOKS_OFF

            // The server addresses the two notifications here to admins only.
            SettingId.NOTIFY_PENDING_REGISTRATIONS,
            SettingId.NOTIFY_HARDCOVER_API_TOKEN,
            SettingId.ADMINISTRATION,
            SettingId.SERVER_NAME,
            SettingId.REMOTE_URL,
            SettingId.REGISTRATION,
            SettingId.HOLD_NEW_BOOKS,
            SettingId.SERVER_PUSH_NOTIFICATIONS,
            SettingId.RATING_SOURCES,
            SettingId.STORE_REGION,
            SettingId.HARDCOVER_METADATA,
            SettingId.HARDCOVER_API_TOKEN,
            SettingId.LIBRARY_SETTINGS,
            SettingId.FILE_ORGANIZATION,
            -> ADMIN
        }

/**
 * What decides which settings this listener can find, right now.
 *
 * @property hardcover The Hardcover connection, or null until the server has answered: nothing of Hardcover shows
 *   before then, as on Settings itself.
 */
internal data class SettingAccess(
    val isAdmin: Boolean,
    val canCurateLibrary: Boolean,
    val isBedtimeOn: Boolean,
    val isStatsTimeZoneSupported: Boolean,
    val hardcover: HardcoverConnection?,
) {
    /** Whether [requirement] is met. */
    fun meets(requirement: SettingRequirement): Boolean =
        when (requirement) {
            NONE -> true
            ADMIN -> isAdmin
            CURATE_LIBRARY -> canCurateLibrary
            BEDTIME_ON -> isBedtimeOn
            STATS_TIME_ZONE_SUPPORTED -> isStatsTimeZoneSupported
            HARDCOVER_OFFERED -> hardcover != null && hardcover !is HardcoverConnection.NotOffered
            HARDCOVER_CONNECTED -> hardcover is HardcoverConnection.Connected
            HARDCOVER_KEEPS_BOOKS_OFF -> hardcover is HardcoverConnection.Connected && hardcover.keptOffBookCount > 0
        }
}

/**
 * What this listener can find, kept up to date. [hardcover] is null until the server has answered, so that the rest
 * needn't wait for it.
 */
internal fun observeSettingAccess(
    userRepository: UserRepository,
    permissionsRepository: PermissionsRepository,
    userPreferencesRepository: UserPreferencesRepository,
    hardcover: Flow<HardcoverConnection?>,
    statsTimeZoneAvailability: Flow<FeatureAvailability>,
): Flow<SettingAccess> =
    combine(
        flow = userRepository.observeIsAdmin(),
        flow2 = permissionsRepository.observeCan(Permission.CURATE_LIBRARY),
        flow3 = userPreferencesRepository.observePreferences(),
        flow4 = hardcover,
        flow5 = statsTimeZoneAvailability,
    ) { isAdmin, canCurateLibrary, preferences, connection, statsTimeZone ->
        SettingAccess(
            isAdmin = isAdmin,
            canCurateLibrary = canCurateLibrary,
            isBedtimeOn = preferences.bedtime.enabled,
            isStatsTimeZoneSupported = statsTimeZone.isAvailable,
            hardcover = connection,
        )
    }

/** The setting that turns notifications of the wire type [type] on or off, or null for a type this app doesn't know. */
internal fun notificationSetting(type: String): SettingId? =
    when (type) {
        "campfire_invite" -> SettingId.NOTIFY_CAMPFIRE_INVITES
        "registration_decision" -> SettingId.NOTIFY_REGISTRATION_DECISIONS
        "registration_approval" -> SettingId.NOTIFY_PENDING_REGISTRATIONS
        "hardcover_reconnect" -> SettingId.NOTIFY_HARDCOVER_CONNECTION
        "hardcover_api_token_unusable" -> SettingId.NOTIFY_HARDCOVER_API_TOKEN
        else -> null
    }

/**
 * The entries a listener with [access] can find, in their own order.
 *
 * A setting that is hidden behind another lends that one its words. While Bedtime is off its hours have no rows, so
 * their words lead to the switch that brings them back. While the server can't keep a stats time zone its page doesn't
 * open, so the words of what is on it lead to the row that says why.
 */
internal fun List<SettingEntry>.findableWith(access: SettingAccess): List<SearchableSetting> {
    val [findable, hidden] = partition { access.meets(it.id.requirement) }
    val wordsLentTo =
        hidden
            .groupBy { it.id.requirement.standIn }
            .mapValues { [_, entries] -> entries.flatMap { [it.title] + it.keywordList() } }
    return findable.map { entry ->
        val borrowed = wordsLentTo[entry.id].orEmpty()
        SearchableSetting(entry = entry, keywords = entry.keywordList() + borrowed)
    }
}

/** The setting that leads to those hidden by this requirement, or null when nothing does. */
private val SettingRequirement.standIn: SettingId?
    get() =
        when (this) {
            BEDTIME_ON -> {
                SettingId.BEDTIME
            }

            STATS_TIME_ZONE_SUPPORTED -> {
                SettingId.TIME_ZONE
            }

            NONE,
            ADMIN,
            CURATE_LIBRARY,
            HARDCOVER_OFFERED,
            HARDCOVER_CONNECTED,
            HARDCOVER_KEEPS_BOOKS_OFF,
            -> {
                null
            }
        }

/** The Hardcover entries that are hidden only because the server hasn't answered yet: they may still turn out to be there. */
internal fun List<SettingEntry>.awaitingHardcover(access: SettingAccess): List<SearchableSetting> =
    if (access.hardcover != null) {
        []
    } else {
        filter { it.id.requirement in HARDCOVER_REQUIREMENTS }.map { SearchableSetting(it, it.keywordList()) }
    }

private val HARDCOVER_REQUIREMENTS = setOf(HARDCOVER_OFFERED, HARDCOVER_CONNECTED, HARDCOVER_KEEPS_BOOKS_OFF)

private fun SettingEntry.keywordList(): List<String> = keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }
