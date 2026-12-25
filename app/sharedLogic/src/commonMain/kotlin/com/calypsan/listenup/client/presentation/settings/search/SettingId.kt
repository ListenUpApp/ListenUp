package com.calypsan.listenup.client.presentation.settings.search

/**
 * Every setting Search in Settings can find, on any platform. A platform lists the ones it has, and marks the
 * row each one leads to with the same id. Who can find which is decided in one place, `SettingAccess.kt`.
 */
enum class SettingId {
    THEME,

    /** Android 12 and later. */
    DYNAMIC_COLORS,

    DEFAULT_SPEED,
    DEFAULT_VOLUME_BOOST,
    SKIP_FORWARD,
    SKIP_BACKWARD,
    AUTO_REWIND,

    DEFAULT_SLEEP_TIMER,
    BEDTIME,
    BEDTIME_STARTS,
    BEDTIME_ENDS,
    BEDTIME_SLEEP_AFTER,

    IGNORE_ARTICLES,
    HIDE_SINGLE_BOOK_SERIES,
    CATEGORIES,

    TIME_ZONE,
    TIME_ZONE_AUTOMATIC,

    /** The address of the server this device is signed in to. */
    SERVER_ADDRESS,
    DEVICES,

    /** Signs another device in with the code it shows. */
    SIGN_IN_DEVICE,
    SIGN_OUT_OTHER_DEVICES,
    HAPTIC_FEEDBACK,

    /** Android 16 and later. */
    ASSISTANT_ACCESS,
    SIGN_OUT,

    HARDCOVER,

    /** "Update Hardcover": as I listen, or only when I finish. */
    HARDCOVER_SHARE_MODE,
    HARDCOVER_SYNC_NOW,
    HARDCOVER_KEPT_OFF,
    HARDCOVER_DISCONNECT,

    WIFI_ONLY_DOWNLOADS,
    MANAGE_STORAGE,

    NOTIFICATIONS,
    NOTIFY_CAMPFIRE_INVITES,
    NOTIFY_REGISTRATION_DECISIONS,
    NOTIFY_PENDING_REGISTRATIONS,
    NOTIFY_HARDCOVER_CONNECTION,
    NOTIFY_HARDCOVER_API_TOKEN,

    APP_VERSION,
    SERVER_VERSION,
    LICENSES,

    /** "Share logs" on Android and iOS, "Download logs" on the web. */
    LOGS,

    /** The row that opens the admin area, where Settings has one. */
    ADMINISTRATION,
    SERVER_NAME,
    REMOTE_URL,
    REGISTRATION,
    HOLD_NEW_BOOKS,

    /** The server's own switch for sending pushes at all, not a listener's choice of which reach them. */
    SERVER_PUSH_NOTIFICATIONS,
    RATING_SOURCES,
    STORE_REGION,
    HARDCOVER_METADATA,
    HARDCOVER_API_TOKEN,
    LIBRARY_SETTINGS,
    FILE_ORGANIZATION,
    ;

    /**
     * This setting in an address, such as `auto-rewind` in `/settings#auto-rewind`. It follows the entry's name,
     * so renaming an entry breaks links people have saved.
     */
    val anchor: String get() = name.lowercase().replace('_', '-')

    /** Reads an [anchor] back. */
    companion object {
        /** The setting [anchor] names, or null when it names none. */
        fun fromAnchor(anchor: String): SettingId? = entries.firstOrNull { it.anchor == anchor }
    }
}
