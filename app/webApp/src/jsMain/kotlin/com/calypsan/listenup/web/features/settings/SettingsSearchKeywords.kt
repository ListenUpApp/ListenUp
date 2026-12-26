package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.client.presentation.settings.search.SettingId

/**
 * The other words people use for each setting web has: en.json's `settings_search.keywords_*`, copied by hand because
 * web has no string catalogue. `WebSettingsSearchKeywordsTest` in `:app:sharedLogic` reads both files and fails when a
 * line here differs.
 */
internal val SETTING_KEYWORDS: Map<SettingId, String> =
    mapOf(
        SettingId.SERVER_NAME to "rename server",
        SettingId.REMOTE_URL to "external address, public address, access from outside, internet",
        SettingId.HOLD_NEW_BOOKS to "inbox, approve books, review new books",
        SettingId.SERVER_PUSH_NOTIFICATIONS to "push relay, notification relay",
        SettingId.RATING_SOURCES to "scores, stars, Audible ratings, Hardcover ratings",
        SettingId.STORE_REGION to "Audible region, Audible country, marketplace",
        SettingId.HARDCOVER_API_TOKEN to "Hardcover token, API key, Hardcover API key, access token",
        SettingId.HARDCOVER_METADATA to "moods, genres, book details",
        SettingId.REGISTRATION to "sign-ups, signup, register, who can join, new accounts, invite only",
        SettingId.LIBRARY_SETTINGS to "library folders, audiobook folders, add folder, scan library, rescan",
        SettingId.FILE_ORGANIZATION to
            "organize files, organise files, organize library, organise library, rename files, move files, " +
            "folder structure, file names",
        SettingId.THEME to "theme, dark mode, light mode, night mode, dark theme, light theme, appearance",
        SettingId.DEFAULT_SPEED to "playback speed, narration speed, faster, slower, rate, tempo",
        SettingId.DEFAULT_VOLUME_BOOST to "louder, loudness, too quiet, amplify, gain",
        SettingId.SKIP_BACKWARD to "rewind, skip backward, skip back, jump back, go back, skip button",
        SettingId.SKIP_FORWARD to "fast forward, jump ahead, skip button",
        SettingId.AUTO_REWIND to "auto-rewind, autorewind, resume",
        SettingId.DEFAULT_SLEEP_TIMER to "sleep timer, default timer, fall asleep, stop playing",
        SettingId.BEDTIME to "sleep schedule, automatic sleep timer, fall asleep, night",
        SettingId.BEDTIME_STARTS to "bedtime start, bedtime hours",
        SettingId.BEDTIME_ENDS to "bedtime end, bedtime hours",
        SettingId.BEDTIME_SLEEP_AFTER to "bedtime length, bedtime timer",
        SettingId.CATEGORIES to "genres, merge genres, delete genres",
        SettingId.IGNORE_ARTICLES to "alphabetical order, sort order, title order",
        SettingId.HIDE_SINGLE_BOOK_SERIES to "one-book series, single-book series",
        SettingId.TIME_ZONE_AUTOMATIC to "automatic timezone, automatic time zone, travel",
        SettingId.TIME_ZONE to "timezone, streaks, listening stats, midnight, GMT, UTC",
        SettingId.DEVICES to "sessions, signed in, logged in, phones, tablets",
        SettingId.SIGN_IN_DEVICE to "TV, television, QR code, scan a code, type a code, add a device",
        SettingId.SIGN_OUT_OTHER_DEVICES to
            "log out everywhere, sign out everywhere, log out other devices, lost phone",
        SettingId.NOTIFICATIONS to "alerts, push notifications",
        SettingId.NOTIFY_CAMPFIRE_INVITES to "listen together, group listening",
        SettingId.NOTIFY_REGISTRATION_DECISIONS to "account approved, sign-up approved",
        SettingId.NOTIFY_PENDING_REGISTRATIONS to "new sign-ups, waiting to join, approve accounts",
        SettingId.NOTIFY_HARDCOVER_CONNECTION to "reconnect Hardcover, Hardcover alerts",
        SettingId.NOTIFY_HARDCOVER_API_TOKEN to "Hardcover alerts, Hardcover key",
        SettingId.HARDCOVER to "reading tracker, book tracking",
        SettingId.HARDCOVER_SYNC_NOW to "refresh Hardcover, sync Hardcover",
        SettingId.HARDCOVER_KEPT_OFF to "excluded books, don't share, not shared",
        SettingId.HARDCOVER_SHARE_MODE to "share progress, when to share",
        SettingId.HARDCOVER_DISCONNECT to "disconnect Hardcover, unlink Hardcover, remove Hardcover",
        SettingId.APP_VERSION to "build number, release",
        SettingId.SERVER_ADDRESS to "server address, server URL, hostname",
        SettingId.SERVER_VERSION to "server release",
        SettingId.LICENSES to "licences, credits, acknowledgements, legal",
        SettingId.LOGS to "share logs, download logs, bug report, diagnostics, debug, error log",
    )
