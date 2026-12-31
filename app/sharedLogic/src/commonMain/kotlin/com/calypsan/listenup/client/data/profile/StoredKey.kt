package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.client.data.profile.KeyOwner.DEVICE
import com.calypsan.listenup.client.data.profile.KeyOwner.PROFILE

/** Who a stored value belongs to. */
internal enum class KeyOwner {
    /** One person's: each profile has its own copy. */
    PROFILE,

    /** The device's: every profile sees the same one. */
    DEVICE,
}

/**
 * Every key the app keeps in secure storage, and whose it is. `StoredKeysHaveAnOwnerRule` fails the build when a key
 * is stored without a line here.
 */
internal enum class StoredKey(
    val key: String,
    val owner: KeyOwner,
) {
    // The sign-in
    ACCESS_TOKEN("access_token", PROFILE),
    REFRESH_TOKEN("refresh_token", PROFILE),
    SESSION_ID("session_id", PROFILE),
    USER_ID("user_id", PROFILE),
    PARKED_ACCESS_TOKEN("parked_access_token", PROFILE),
    PARKED_REFRESH_TOKEN("parked_refresh_token", PROFILE),
    PARKED_SESSION_ID("parked_session_id", PROFILE),

    // The PIN, checked before the profile's database opens
    PIN_RECORD("pin_record", PROFILE),
    PIN_WRONG_TRIES("pin_wrong_tries", PROFILE),

    // The local copy of the library
    LIBRARY_OWNER_USER_ID("library_owner_user_id", PROFILE),
    LIBRARY_SERVER_ID("library_server_id", PROFILE),
    CONNECTED_LIBRARY_ID("connected_library_id", PROFILE),

    // How this person likes things
    SORT_BOOKS("sort_books", PROFILE),
    SORT_SERIES("sort_series", PROFILE),
    SORT_AUTHORS("sort_authors", PROFILE),
    SORT_NARRATORS("sort_narrators", PROFILE),
    IGNORE_TITLE_ARTICLES("ignore_title_articles", PROFILE),
    HIDE_SINGLE_BOOK_SERIES("hide_single_book_series", PROFILE),
    AUTO_REWIND("auto_rewind", PROFILE),
    ASSISTANT_ACCESS_OWNER("assistant_access_owner", PROFILE),

    // What this person was doing
    LOADED_BOOK("loaded_book_id", PROFILE),
    LOADED_BOOK_MIGRATED("loaded_book_migrated", PROFILE),
    BEDTIME_DISMISSED_UNTIL("bedtime_dismissed_until", PROFILE),

    // What this person's server said it can do, which must not judge anyone else's
    SERVER_ABILITIES("server_abilities", PROFILE),

    // The server. One per device until #862.
    SERVER_URL("server_url", DEVICE),
    SERVER_REMOTE_URL("server_remote_url", DEVICE),
    ACTIVE_URL("active_url", DEVICE),
    CONNECTED_SERVER_ID("connected_server_id", DEVICE),
    PEER_SERVER_VERSION("peer_server_version", DEVICE),
    PEER_SERVER_API("peer_server_api", DEVICE),
    OUTDATED_DISMISSED("outdated_dismissed", DEVICE),
    OPEN_REGISTRATION("open_registration", DEVICE),

    // The device itself
    THEME_MODE("theme_mode", DEVICE),
    DYNAMIC_COLORS("dynamic_colors", DEVICE),
    WIFI_ONLY_DOWNLOADS("wifi_only_downloads", DEVICE),
    HAPTIC_FEEDBACK("haptic_feedback", DEVICE),

    // Before anyone is signed in, so nobody's yet
    PENDING_USER_ID("pending_user_id", DEVICE),
    PENDING_EMAIL("pending_email", DEVICE),
    PASSWORD_RESET_CLAIM("password_reset_device_claim", DEVICE),
    PASSWORD_RESET_TICKET("password_reset_ticket_id", DEVICE),
    ;

    companion object {
        private val owners = entries.associate { it.key to it.owner }

        /** Whose [key] is. One not listed counts as the profile's, so a mistake can't share it with anyone. */
        fun ownerOf(key: String): KeyOwner = owners[key] ?: PROFILE
    }
}
