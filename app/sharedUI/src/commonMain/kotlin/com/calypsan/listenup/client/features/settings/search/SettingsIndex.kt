package com.calypsan.listenup.client.features.settings.search

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.settings.DYNAMIC_COLORS_SUBTITLE
import com.calypsan.listenup.client.features.settings.hardcoverRowSubtitle
import com.calypsan.listenup.client.features.settings.notificationTypeIcon
import com.calypsan.listenup.client.features.settings.timeZoneSummary
import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.presentation.settings.search.SettingEntry
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.admin_categories_curate_subtitle
import listenup.composeapp.generated.resources.admin_hardcover_metadata_subtitle
import listenup.composeapp.generated.resources.admin_hardcover_metadata_title
import listenup.composeapp.generated.resources.admin_hardcover_token_label
import listenup.composeapp.generated.resources.admin_inbox_setting_subtitle
import listenup.composeapp.generated.resources.admin_inbox_setting_title
import listenup.composeapp.generated.resources.admin_library_settings
import listenup.composeapp.generated.resources.admin_library_settings_subtitle
import listenup.composeapp.generated.resources.admin_management
import listenup.composeapp.generated.resources.admin_organize
import listenup.composeapp.generated.resources.admin_organize_subtitle
import listenup.composeapp.generated.resources.admin_push_setting_subtitle
import listenup.composeapp.generated.resources.admin_push_setting_title
import listenup.composeapp.generated.resources.admin_rating_sources_hint
import listenup.composeapp.generated.resources.admin_rating_sources_title
import listenup.composeapp.generated.resources.admin_registration_policy
import listenup.composeapp.generated.resources.admin_remote_url
import listenup.composeapp.generated.resources.admin_server_name
import listenup.composeapp.generated.resources.admin_server_settings
import listenup.composeapp.generated.resources.admin_store_region_hint
import listenup.composeapp.generated.resources.admin_store_region_title
import listenup.composeapp.generated.resources.common_about
import listenup.composeapp.generated.resources.common_account
import listenup.composeapp.generated.resources.common_administration
import listenup.composeapp.generated.resources.common_categories
import listenup.composeapp.generated.resources.common_library
import listenup.composeapp.generated.resources.common_playback
import listenup.composeapp.generated.resources.common_server
import listenup.composeapp.generated.resources.common_sign_out
import listenup.composeapp.generated.resources.common_storage
import listenup.composeapp.generated.resources.common_theme
import listenup.composeapp.generated.resources.devices_manage_active_sessions
import listenup.composeapp.generated.resources.devices_sign_out_all_others
import listenup.composeapp.generated.resources.devices_title
import listenup.composeapp.generated.resources.hardcover_disconnect
import listenup.composeapp.generated.resources.hardcover_kept_off_title
import listenup.composeapp.generated.resources.hardcover_row_title
import listenup.composeapp.generated.resources.hardcover_screen_title
import listenup.composeapp.generated.resources.hardcover_share_mode_label
import listenup.composeapp.generated.resources.hardcover_sync_now
import listenup.composeapp.generated.resources.notifications_settings_row_subtitle
import listenup.composeapp.generated.resources.notifications_settings_row_title
import listenup.composeapp.generated.resources.notifications_type_campfire_invite
import listenup.composeapp.generated.resources.notifications_type_hardcover_api_token_unusable
import listenup.composeapp.generated.resources.notifications_type_hardcover_reconnect
import listenup.composeapp.generated.resources.notifications_type_registration_approval
import listenup.composeapp.generated.resources.notifications_type_registration_decision
import listenup.composeapp.generated.resources.rating_source_hardcover
import listenup.composeapp.generated.resources.settings_app_version
import listenup.composeapp.generated.resources.settings_appearance
import listenup.composeapp.generated.resources.settings_assistant_access
import listenup.composeapp.generated.resources.settings_assistant_access_subtitle
import listenup.composeapp.generated.resources.settings_autorewind_on_resume
import listenup.composeapp.generated.resources.settings_bedtime
import listenup.composeapp.generated.resources.settings_bedtime_ends
import listenup.composeapp.generated.resources.settings_bedtime_off_hint
import listenup.composeapp.generated.resources.settings_bedtime_on_hint
import listenup.composeapp.generated.resources.settings_bedtime_sleep_after
import listenup.composeapp.generated.resources.settings_bedtime_starts
import listenup.composeapp.generated.resources.settings_boost_used_for_new_books
import listenup.composeapp.generated.resources.settings_choose_light_dark_or_follow
import listenup.composeapp.generated.resources.settings_default_boost
import listenup.composeapp.generated.resources.settings_default_speed
import listenup.composeapp.generated.resources.settings_default_timer
import listenup.composeapp.generated.resources.settings_default_timer_hint
import listenup.composeapp.generated.resources.settings_devices
import listenup.composeapp.generated.resources.settings_downloads
import listenup.composeapp.generated.resources.settings_duration_when_pressing_skip_backward
import listenup.composeapp.generated.resources.settings_duration_when_pressing_skip_forward
import listenup.composeapp.generated.resources.settings_dynamic_colors
import listenup.composeapp.generated.resources.settings_haptic_feedback
import listenup.composeapp.generated.resources.settings_haptic_feedback_subtitle
import listenup.composeapp.generated.resources.settings_hide_series_with_only_one
import listenup.composeapp.generated.resources.settings_hide_singlebook_series
import listenup.composeapp.generated.resources.settings_ignore_articles_when_sorting
import listenup.composeapp.generated.resources.settings_listening_stats
import listenup.composeapp.generated.resources.settings_manage_storage
import listenup.composeapp.generated.resources.settings_open_source_licenses
import listenup.composeapp.generated.resources.settings_rewind_a_few_seconds_when
import listenup.composeapp.generated.resources.settings_search_keywords_app_version
import listenup.composeapp.generated.resources.settings_search_keywords_assistant_access
import listenup.composeapp.generated.resources.settings_search_keywords_auto_rewind
import listenup.composeapp.generated.resources.settings_search_keywords_bedtime
import listenup.composeapp.generated.resources.settings_search_keywords_bedtime_ends
import listenup.composeapp.generated.resources.settings_search_keywords_bedtime_sleep_after
import listenup.composeapp.generated.resources.settings_search_keywords_bedtime_starts
import listenup.composeapp.generated.resources.settings_search_keywords_categories
import listenup.composeapp.generated.resources.settings_search_keywords_default_sleep_timer
import listenup.composeapp.generated.resources.settings_search_keywords_default_speed
import listenup.composeapp.generated.resources.settings_search_keywords_default_volume_boost
import listenup.composeapp.generated.resources.settings_search_keywords_devices
import listenup.composeapp.generated.resources.settings_search_keywords_dynamic_colors
import listenup.composeapp.generated.resources.settings_search_keywords_file_organization
import listenup.composeapp.generated.resources.settings_search_keywords_haptic_feedback
import listenup.composeapp.generated.resources.settings_search_keywords_hardcover
import listenup.composeapp.generated.resources.settings_search_keywords_hardcover_api_token
import listenup.composeapp.generated.resources.settings_search_keywords_hardcover_disconnect
import listenup.composeapp.generated.resources.settings_search_keywords_hardcover_kept_off
import listenup.composeapp.generated.resources.settings_search_keywords_hardcover_metadata
import listenup.composeapp.generated.resources.settings_search_keywords_hardcover_share_mode
import listenup.composeapp.generated.resources.settings_search_keywords_hardcover_sync_now
import listenup.composeapp.generated.resources.settings_search_keywords_hide_single_book_series
import listenup.composeapp.generated.resources.settings_search_keywords_hold_new_books
import listenup.composeapp.generated.resources.settings_search_keywords_ignore_articles
import listenup.composeapp.generated.resources.settings_search_keywords_library_settings
import listenup.composeapp.generated.resources.settings_search_keywords_licenses
import listenup.composeapp.generated.resources.settings_search_keywords_logs
import listenup.composeapp.generated.resources.settings_search_keywords_manage_storage
import listenup.composeapp.generated.resources.settings_search_keywords_notifications
import listenup.composeapp.generated.resources.settings_search_keywords_notify_campfire_invites
import listenup.composeapp.generated.resources.settings_search_keywords_notify_hardcover_api_token
import listenup.composeapp.generated.resources.settings_search_keywords_notify_hardcover_connection
import listenup.composeapp.generated.resources.settings_search_keywords_notify_pending_registrations
import listenup.composeapp.generated.resources.settings_search_keywords_notify_registration_decisions
import listenup.composeapp.generated.resources.settings_search_keywords_rating_sources
import listenup.composeapp.generated.resources.settings_search_keywords_registration
import listenup.composeapp.generated.resources.settings_search_keywords_remote_url
import listenup.composeapp.generated.resources.settings_search_keywords_server_address
import listenup.composeapp.generated.resources.settings_search_keywords_server_name
import listenup.composeapp.generated.resources.settings_search_keywords_server_push_notifications
import listenup.composeapp.generated.resources.settings_search_keywords_server_version
import listenup.composeapp.generated.resources.settings_search_keywords_sign_out
import listenup.composeapp.generated.resources.settings_search_keywords_sign_in_device
import listenup.composeapp.generated.resources.settings_search_keywords_sign_out_other_devices
import listenup.composeapp.generated.resources.device_sign_in_row_text
import listenup.composeapp.generated.resources.device_sign_in_row_title
import listenup.composeapp.generated.resources.settings_search_keywords_skip_backward
import listenup.composeapp.generated.resources.settings_search_keywords_skip_forward
import listenup.composeapp.generated.resources.settings_search_keywords_store_region
import listenup.composeapp.generated.resources.settings_search_keywords_theme
import listenup.composeapp.generated.resources.settings_search_keywords_time_zone
import listenup.composeapp.generated.resources.settings_search_keywords_time_zone_automatic
import listenup.composeapp.generated.resources.settings_search_keywords_wifi_only_downloads
import listenup.composeapp.generated.resources.settings_server_version
import listenup.composeapp.generated.resources.settings_share_logs
import listenup.composeapp.generated.resources.settings_share_logs_subtitle
import listenup.composeapp.generated.resources.settings_skip_backward
import listenup.composeapp.generated.resources.settings_skip_forward
import listenup.composeapp.generated.resources.settings_sleep_timer
import listenup.composeapp.generated.resources.settings_sort_ignoring_leading_articles_a
import listenup.composeapp.generated.resources.settings_speed_used_for_new_books
import listenup.composeapp.generated.resources.settings_time_zone
import listenup.composeapp.generated.resources.settings_time_zone_auto
import listenup.composeapp.generated.resources.settings_time_zone_auto_support
import listenup.composeapp.generated.resources.settings_view_and_manage_downloaded_audiobooks
import listenup.composeapp.generated.resources.settings_view_thirdparty_licenses
import listenup.composeapp.generated.resources.settings_wifi_only_downloads
import listenup.composeapp.generated.resources.settings_wifi_only_downloads_subtitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The page a setting's row is on. */
enum class SettingPage {
    SETTINGS,
    TIME_ZONE,
    DEVICES,
    HARDCOVER,
    NOTIFICATIONS,
    ADMIN,
}

/** A setting that can be searched for: its [entry], the [page] its row is on, and the tile its result wears. */
internal data class IndexedSetting(
    val entry: SettingEntry,
    val page: SettingPage,
    val icon: ImageVector,
    val accent: Color,
)

/**
 * What decides which rows Settings has here and now, and what they say, beyond who the listener is.
 *
 * @property hardcover What the Hardcover row shows, or null while it isn't there.
 */
internal data class SettingsShown(
    val state: SettingsUiState,
    val dynamicColors: Boolean,
    val assistantAccess: Boolean,
    val hardcover: HardcoverRowState?,
)

/**
 * Every setting this device has, in the order Settings shows them, with Administration first. In each section the rows
 * on Settings itself come before the ones on the pages it leads to.
 *
 * The words are the rows' own, so a result reads as the row it leads to.
 */
@Composable
internal fun settingsIndex(shown: SettingsShown): List<IndexedSetting> =
    serverSettings() +
        ratingSources() +
        storeRegion() +
        serverHardcover() +
        serverManagement() +
        appearanceSettings(shown) +
        playbackSettings() +
        sleepTimerSettings(shown.state) +
        librarySettings() +
        timeZoneRow(shown.state) +
        timeZonePage() +
        accountSettings(shown) +
        devicesPage() +
        hardcoverPage() +
        downloadSettings() +
        storageSettings() +
        aboutSettings(shown.state) +
        notificationSettings()

@Composable
private fun serverSettings(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_administration),
            page = SettingPage.ADMIN,
            pages = [stringResource(Res.string.admin_server_settings)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.SERVER_NAME,
                title = Res.string.admin_server_name,
                keywords = Res.string.settings_search_keywords_server_name,
                icon = ListenUpIcons.Badge,
            ),
            item(
                id = SettingId.REMOTE_URL,
                title = Res.string.admin_remote_url,
                keywords = Res.string.settings_search_keywords_remote_url,
                icon = ListenUpIcons.CloudDownload,
            ),
            item(
                id = SettingId.REGISTRATION,
                title = Res.string.admin_registration_policy,
                keywords = Res.string.settings_search_keywords_registration,
                icon = ListenUpIcons.HowToReg,
            ),
            item(
                id = SettingId.HOLD_NEW_BOOKS,
                title = Res.string.admin_inbox_setting_title,
                description = stringResource(Res.string.admin_inbox_setting_subtitle),
                keywords = Res.string.settings_search_keywords_hold_new_books,
                icon = ListenUpIcons.Inbox,
            ),
            item(
                id = SettingId.SERVER_PUSH_NOTIFICATIONS,
                title = Res.string.admin_push_setting_title,
                description = stringResource(Res.string.admin_push_setting_subtitle),
                keywords = Res.string.settings_search_keywords_server_push_notifications,
                icon = ListenUpIcons.Notifications,
            ),
        ]
    }

@Composable
private fun ratingSources(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_administration),
            page = SettingPage.ADMIN,
            pages = [stringResource(Res.string.admin_rating_sources_title)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.RATING_SOURCES,
                title = Res.string.admin_rating_sources_title,
                description = stringResource(Res.string.admin_rating_sources_hint),
                keywords = Res.string.settings_search_keywords_rating_sources,
                icon = ListenUpIcons.Star,
            ),
        ]
    }

@Composable
private fun storeRegion(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_administration),
            page = SettingPage.ADMIN,
            pages = [stringResource(Res.string.admin_store_region_title)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.STORE_REGION,
                title = Res.string.admin_store_region_title,
                description = stringResource(Res.string.admin_store_region_hint),
                keywords = Res.string.settings_search_keywords_store_region,
                icon = ListenUpIcons.Language,
            ),
        ]
    }

@Composable
private fun serverHardcover(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_administration),
            page = SettingPage.ADMIN,
            pages = [stringResource(Res.string.rating_source_hardcover)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.HARDCOVER_API_TOKEN,
                title = Res.string.admin_hardcover_token_label,
                keywords = Res.string.settings_search_keywords_hardcover_api_token,
                icon = ListenUpIcons.Lock,
            ),
            item(
                id = SettingId.HARDCOVER_METADATA,
                title = Res.string.admin_hardcover_metadata_title,
                description = stringResource(Res.string.admin_hardcover_metadata_subtitle),
                keywords = Res.string.settings_search_keywords_hardcover_metadata,
                icon = ListenUpIcons.Category,
            ),
        ]
    }

@Composable
private fun serverManagement(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_administration),
            page = SettingPage.ADMIN,
            pages = [stringResource(Res.string.admin_management)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.LIBRARY_SETTINGS,
                title = Res.string.admin_library_settings,
                description = stringResource(Res.string.admin_library_settings_subtitle),
                keywords = Res.string.settings_search_keywords_library_settings,
                icon = ListenUpIcons.FolderOpen,
            ),
            item(
                id = SettingId.FILE_ORGANIZATION,
                title = Res.string.admin_organize,
                description = stringResource(Res.string.admin_organize_subtitle),
                keywords = Res.string.settings_search_keywords_file_organization,
                icon = ListenUpIcons.DriveFileMove,
            ),
        ]
    }

@Composable
private fun appearanceSettings(shown: SettingsShown): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.settings_appearance),
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        listOfNotNull(
            item(
                id = SettingId.THEME,
                title = Res.string.common_theme,
                description = stringResource(Res.string.settings_choose_light_dark_or_follow),
                keywords = Res.string.settings_search_keywords_theme,
                icon = ListenUpIcons.DarkModeFilled,
            ),
            ifOrNull(shown.dynamicColors) {
                item(
                    id = SettingId.DYNAMIC_COLORS,
                    title = Res.string.settings_dynamic_colors,
                    description = DYNAMIC_COLORS_SUBTITLE,
                    keywords = Res.string.settings_search_keywords_dynamic_colors,
                    icon = ListenUpIcons.PaletteFilled,
                )
            },
        )
    }

@Composable
private fun playbackSettings(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_playback),
            accent = MaterialTheme.colorScheme.tertiary,
        ),
    ) {
        [
            item(
                id = SettingId.DEFAULT_SPEED,
                title = Res.string.settings_default_speed,
                description = stringResource(Res.string.settings_speed_used_for_new_books),
                keywords = Res.string.settings_search_keywords_default_speed,
                icon = ListenUpIcons.SpeedFilled,
            ),
            item(
                id = SettingId.DEFAULT_VOLUME_BOOST,
                title = Res.string.settings_default_boost,
                description = stringResource(Res.string.settings_boost_used_for_new_books),
                keywords = Res.string.settings_search_keywords_default_volume_boost,
                icon = ListenUpIcons.VolumeUpFilled,
            ),
            item(
                id = SettingId.SKIP_FORWARD,
                title = Res.string.settings_skip_forward,
                description = stringResource(Res.string.settings_duration_when_pressing_skip_forward),
                keywords = Res.string.settings_search_keywords_skip_forward,
                icon = ListenUpIcons.Forward30Filled,
            ),
            item(
                id = SettingId.SKIP_BACKWARD,
                title = Res.string.settings_skip_backward,
                description = stringResource(Res.string.settings_duration_when_pressing_skip_backward),
                keywords = Res.string.settings_search_keywords_skip_backward,
                icon = ListenUpIcons.Replay10Filled,
            ),
            item(
                id = SettingId.AUTO_REWIND,
                title = Res.string.settings_autorewind_on_resume,
                description = stringResource(Res.string.settings_rewind_a_few_seconds_when),
                keywords = Res.string.settings_search_keywords_auto_rewind,
                icon = ListenUpIcons.HistoryFilled,
            ),
        ]
    }

@Composable
private fun sleepTimerSettings(state: SettingsUiState): List<IndexedSetting> {
    val bedtimeHint =
        if (state.bedtime.enabled) Res.string.settings_bedtime_on_hint else Res.string.settings_bedtime_off_hint
    return with(
        SettingsShelf(
            section = stringResource(Res.string.settings_sleep_timer),
            accent = MaterialTheme.colorScheme.secondary,
        ),
    ) {
        [
            item(
                id = SettingId.DEFAULT_SLEEP_TIMER,
                title = Res.string.settings_default_timer,
                description = stringResource(Res.string.settings_default_timer_hint),
                keywords = Res.string.settings_search_keywords_default_sleep_timer,
                icon = ListenUpIcons.TimerFilled,
            ),
            item(
                id = SettingId.BEDTIME,
                title = Res.string.settings_bedtime,
                description = stringResource(bedtimeHint),
                keywords = Res.string.settings_search_keywords_bedtime,
                icon = ListenUpIcons.BedtimeFilled,
            ),
            item(
                id = SettingId.BEDTIME_STARTS,
                title = Res.string.settings_bedtime_starts,
                keywords = Res.string.settings_search_keywords_bedtime_starts,
                icon = ListenUpIcons.BedtimeFilled,
            ),
            item(
                id = SettingId.BEDTIME_ENDS,
                title = Res.string.settings_bedtime_ends,
                keywords = Res.string.settings_search_keywords_bedtime_ends,
                icon = ListenUpIcons.BedtimeFilled,
            ),
            item(
                id = SettingId.BEDTIME_SLEEP_AFTER,
                title = Res.string.settings_bedtime_sleep_after,
                keywords = Res.string.settings_search_keywords_bedtime_sleep_after,
                icon = ListenUpIcons.BedtimeFilled,
            ),
        ]
    }
}

@Composable
private fun librarySettings(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_library),
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.IGNORE_ARTICLES,
                title = Res.string.settings_ignore_articles_when_sorting,
                description = stringResource(Res.string.settings_sort_ignoring_leading_articles_a),
                keywords = Res.string.settings_search_keywords_ignore_articles,
                icon = ListenUpIcons.SortByAlphaFilled,
            ),
            item(
                id = SettingId.HIDE_SINGLE_BOOK_SERIES,
                title = Res.string.settings_hide_singlebook_series,
                description = stringResource(Res.string.settings_hide_series_with_only_one),
                keywords = Res.string.settings_search_keywords_hide_single_book_series,
                icon = ListenUpIcons.FilterNoneFilled,
            ),
            item(
                id = SettingId.CATEGORIES,
                title = Res.string.common_categories,
                description = stringResource(Res.string.admin_categories_curate_subtitle),
                keywords = Res.string.settings_search_keywords_categories,
                icon = ListenUpIcons.CategoryFilled,
            ),
        ]
    }

@Composable
private fun timeZoneRow(state: SettingsUiState): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.settings_listening_stats),
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.TIME_ZONE,
                title = Res.string.settings_time_zone,
                description = timeZoneSummary(state),
                keywords = Res.string.settings_search_keywords_time_zone,
                icon = ListenUpIcons.Language,
            ),
        ]
    }

@Composable
private fun timeZonePage(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.settings_listening_stats),
            page = SettingPage.TIME_ZONE,
            pages = [stringResource(Res.string.settings_time_zone)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.TIME_ZONE_AUTOMATIC,
                title = Res.string.settings_time_zone_auto,
                description = stringResource(Res.string.settings_time_zone_auto_support),
                keywords = Res.string.settings_search_keywords_time_zone_automatic,
                icon = ListenUpIcons.Language,
            ),
        ]
    }

@Composable
private fun accountSettings(shown: SettingsShown): List<IndexedSetting> {
    val hasServer = shown.state.serverUrl != null
    val hardcoverSubtitle = shown.hardcover?.let { hardcoverRowSubtitle(it) }
    return with(
        SettingsShelf(
            section = stringResource(Res.string.common_account),
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        listOfNotNull(
            ifOrNull(hasServer) {
                item(
                    id = SettingId.SERVER_ADDRESS,
                    title = Res.string.common_server,
                    keywords = Res.string.settings_search_keywords_server_address,
                    icon = ListenUpIcons.DnsFilled,
                )
            },
            item(
                id = SettingId.DEVICES,
                title = Res.string.settings_devices,
                description = stringResource(Res.string.devices_manage_active_sessions),
                keywords = Res.string.settings_search_keywords_devices,
                icon = ListenUpIcons.DevicesFilled,
            ),
            item(
                id = SettingId.HARDCOVER,
                title = Res.string.hardcover_row_title,
                description = hardcoverSubtitle,
                keywords = Res.string.settings_search_keywords_hardcover,
                icon = ListenUpIcons.MenuBook,
            ),
            ifOrNull(shown.assistantAccess) {
                item(
                    id = SettingId.ASSISTANT_ACCESS,
                    title = Res.string.settings_assistant_access,
                    description = stringResource(Res.string.settings_assistant_access_subtitle),
                    keywords = Res.string.settings_search_keywords_assistant_access,
                    icon = ListenUpIcons.AutoAwesome,
                )
            },
            item(
                id = SettingId.HAPTIC_FEEDBACK,
                title = Res.string.settings_haptic_feedback,
                description = stringResource(Res.string.settings_haptic_feedback_subtitle),
                keywords = Res.string.settings_search_keywords_haptic_feedback,
                icon = ListenUpIcons.VibrationFilled,
            ),
            item(
                id = SettingId.SIGN_OUT,
                title = Res.string.common_sign_out,
                keywords = Res.string.settings_search_keywords_sign_out,
                icon = ListenUpIcons.LogoutFilled,
            ),
        )
    }
}

@Composable
private fun devicesPage(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_account),
            page = SettingPage.DEVICES,
            pages = [stringResource(Res.string.devices_title)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.SIGN_IN_DEVICE,
                title = Res.string.device_sign_in_row_title,
                keywords = Res.string.settings_search_keywords_sign_in_device,
                icon = ListenUpIcons.KeyboardFilled,
                description = stringResource(Res.string.device_sign_in_row_text),
            ),
            item(
                id = SettingId.SIGN_OUT_OTHER_DEVICES,
                title = Res.string.devices_sign_out_all_others,
                keywords = Res.string.settings_search_keywords_sign_out_other_devices,
                icon = ListenUpIcons.DevicesFilled,
            ),
        ]
    }

@Composable
private fun hardcoverPage(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_account),
            page = SettingPage.HARDCOVER,
            pages = [stringResource(Res.string.hardcover_screen_title)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.HARDCOVER_SHARE_MODE,
                title = Res.string.hardcover_share_mode_label,
                keywords = Res.string.settings_search_keywords_hardcover_share_mode,
                icon = ListenUpIcons.MenuBook,
            ),
            item(
                id = SettingId.HARDCOVER_SYNC_NOW,
                title = Res.string.hardcover_sync_now,
                keywords = Res.string.settings_search_keywords_hardcover_sync_now,
                icon = ListenUpIcons.MenuBook,
            ),
            item(
                id = SettingId.HARDCOVER_KEPT_OFF,
                title = Res.string.hardcover_kept_off_title,
                keywords = Res.string.settings_search_keywords_hardcover_kept_off,
                icon = ListenUpIcons.MenuBook,
            ),
            item(
                id = SettingId.HARDCOVER_DISCONNECT,
                title = Res.string.hardcover_disconnect,
                keywords = Res.string.settings_search_keywords_hardcover_disconnect,
                icon = ListenUpIcons.MenuBook,
            ),
        ]
    }

@Composable
private fun downloadSettings(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.settings_downloads),
            accent = MaterialTheme.colorScheme.tertiary,
        ),
    ) {
        [
            item(
                id = SettingId.WIFI_ONLY_DOWNLOADS,
                title = Res.string.settings_wifi_only_downloads,
                description = stringResource(Res.string.settings_wifi_only_downloads_subtitle),
                keywords = Res.string.settings_search_keywords_wifi_only_downloads,
                icon = ListenUpIcons.WifiFilled,
            ),
        ]
    }

@Composable
private fun storageSettings(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_storage),
            accent = MaterialTheme.colorScheme.tertiary,
        ),
    ) {
        [
            item(
                id = SettingId.MANAGE_STORAGE,
                title = Res.string.settings_manage_storage,
                description = stringResource(Res.string.settings_view_and_manage_downloaded_audiobooks),
                keywords = Res.string.settings_search_keywords_manage_storage,
                icon = ListenUpIcons.DownloadFilled,
            ),
        ]
    }

@Composable
private fun aboutSettings(state: SettingsUiState): List<IndexedSetting> {
    val hasServerVersion = state.serverVersion != null
    return with(
        SettingsShelf(
            section = stringResource(Res.string.common_about),
            accent = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        listOfNotNull(
            item(
                id = SettingId.APP_VERSION,
                title = Res.string.settings_app_version,
                keywords = Res.string.settings_search_keywords_app_version,
                icon = ListenUpIcons.VerifiedFilled,
            ),
            ifOrNull(hasServerVersion) {
                item(
                    id = SettingId.SERVER_VERSION,
                    title = Res.string.settings_server_version,
                    keywords = Res.string.settings_search_keywords_server_version,
                    icon = ListenUpIcons.DnsFilled,
                )
            },
            item(
                id = SettingId.LICENSES,
                title = Res.string.settings_open_source_licenses,
                description = stringResource(Res.string.settings_view_thirdparty_licenses),
                keywords = Res.string.settings_search_keywords_licenses,
                icon = ListenUpIcons.GavelFilled,
            ),
            item(
                id = SettingId.LOGS,
                title = Res.string.settings_share_logs,
                description = stringResource(Res.string.settings_share_logs_subtitle),
                keywords = Res.string.settings_search_keywords_logs,
                icon = ListenUpIcons.ShareFilled,
            ),
            item(
                id = SettingId.NOTIFICATIONS,
                title = Res.string.notifications_settings_row_title,
                description = stringResource(Res.string.notifications_settings_row_subtitle),
                keywords = Res.string.settings_search_keywords_notifications,
                icon = ListenUpIcons.NotificationsFilled,
            ),
        )
    }
}

@Composable
private fun notificationSettings(): List<IndexedSetting> =
    with(
        SettingsShelf(
            section = stringResource(Res.string.common_about),
            page = SettingPage.NOTIFICATIONS,
            pages = [stringResource(Res.string.notifications_settings_row_title)],
            accent = MaterialTheme.colorScheme.primary,
        ),
    ) {
        [
            item(
                id = SettingId.NOTIFY_CAMPFIRE_INVITES,
                title = Res.string.notifications_type_campfire_invite,
                keywords = Res.string.settings_search_keywords_notify_campfire_invites,
                icon = notificationTypeIcon("campfire_invite"),
            ),
            item(
                id = SettingId.NOTIFY_REGISTRATION_DECISIONS,
                title = Res.string.notifications_type_registration_decision,
                keywords = Res.string.settings_search_keywords_notify_registration_decisions,
                icon = notificationTypeIcon("registration_decision"),
            ),
            item(
                id = SettingId.NOTIFY_PENDING_REGISTRATIONS,
                title = Res.string.notifications_type_registration_approval,
                keywords = Res.string.settings_search_keywords_notify_pending_registrations,
                icon = notificationTypeIcon("registration_approval"),
            ),
            item(
                id = SettingId.NOTIFY_HARDCOVER_CONNECTION,
                title = Res.string.notifications_type_hardcover_reconnect,
                keywords = Res.string.settings_search_keywords_notify_hardcover_connection,
                icon = notificationTypeIcon("hardcover_reconnect"),
            ),
            item(
                id = SettingId.NOTIFY_HARDCOVER_API_TOKEN,
                title = Res.string.notifications_type_hardcover_api_token_unusable,
                keywords = Res.string.settings_search_keywords_notify_hardcover_api_token,
                icon = notificationTypeIcon("hardcover_api_token_unusable"),
            ),
        ]
    }

/** Where a run of settings sits: the same [section], [page], way there ([pages]) and [accent] for each. */
private class SettingsShelf(
    private val section: String,
    private val accent: Color,
    private val page: SettingPage = SettingPage.SETTINGS,
    private val pages: List<String> = [],
) {
    @Composable
    fun item(
        id: SettingId,
        title: StringResource,
        keywords: StringResource,
        icon: ImageVector,
        description: String? = null,
    ): IndexedSetting =
        IndexedSetting(
            entry =
                SettingEntry(
                    id = id,
                    title = stringResource(title),
                    description = description,
                    section = section,
                    pages = pages,
                    keywords = stringResource(keywords),
                ),
            page = page,
            icon = icon,
            accent = accent,
        )
}
