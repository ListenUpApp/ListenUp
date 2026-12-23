package com.calypsan.listenup.client.features.settings

import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import com.calypsan.listenup.client.design.components.ExplainedOption
import com.calypsan.listenup.client.design.components.UnavailableReasonMenuItem
import com.calypsan.listenup.client.design.components.landingInk
import com.calypsan.listenup.client.design.components.landingHalo
import com.calypsan.listenup.client.design.components.landingViewport
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.features.settings.search.SearchableSettings
import com.calypsan.listenup.client.features.settings.search.SettingLanding
import com.calypsan.listenup.client.features.settings.search.SettingPage
import com.calypsan.listenup.client.features.settings.search.SettingsShown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.components.SectionColumns
import com.calypsan.listenup.client.design.components.SectionGroup
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.SettingNavigationRow
import com.calypsan.listenup.client.design.components.SettingRow
import com.calypsan.listenup.client.design.components.SettingToggleRow
import com.calypsan.listenup.client.design.components.SignOutConfirmDialog
import com.calypsan.listenup.client.design.components.ValuePill
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.client.features.nowplaying.VolumeBoostPresets
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.presentation.settings.SettingsViewModel
import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchViewModel
import listenup.composeapp.generated.resources.hardcover_row_subtitle_connected
import listenup.composeapp.generated.resources.hardcover_row_subtitle_connecting
import listenup.composeapp.generated.resources.hardcover_row_subtitle_needs_attention
import listenup.composeapp.generated.resources.hardcover_row_subtitle_not_connected
import listenup.composeapp.generated.resources.hardcover_row_title
import kotlin.math.roundToInt
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.admin_categories_curate_subtitle
import listenup.composeapp.generated.resources.common_categories
import listenup.composeapp.generated.resources.common_about
import listenup.composeapp.generated.resources.common_account
import listenup.composeapp.generated.resources.common_library
import listenup.composeapp.generated.resources.common_playback
import listenup.composeapp.generated.resources.common_server
import listenup.composeapp.generated.resources.common_sign_out
import listenup.composeapp.generated.resources.common_storage
import listenup.composeapp.generated.resources.common_theme
import listenup.composeapp.generated.resources.devices_manage_active_sessions
import listenup.composeapp.generated.resources.player_boost_db
import listenup.composeapp.generated.resources.player_boost_off
import listenup.composeapp.generated.resources.server_support_option_timer_off
import listenup.composeapp.generated.resources.settings_app_version
import listenup.composeapp.generated.resources.settings_appearance
import listenup.composeapp.generated.resources.settings_autorewind_on_resume
import listenup.composeapp.generated.resources.settings_bedtime_footer
import listenup.composeapp.generated.resources.settings_default_timer_hint
import listenup.composeapp.generated.resources.settings_boost_used_for_new_books
import listenup.composeapp.generated.resources.settings_choose_light_dark_or_follow
import listenup.composeapp.generated.resources.settings_default_boost
import listenup.composeapp.generated.resources.settings_default_speed
import listenup.composeapp.generated.resources.settings_default_timer
import listenup.composeapp.generated.resources.settings_devices
import listenup.composeapp.generated.resources.settings_downloads
import listenup.composeapp.generated.resources.settings_duration_when_pressing_skip_backward
import listenup.composeapp.generated.resources.settings_duration_when_pressing_skip_forward
import listenup.composeapp.generated.resources.settings_haptic_feedback
import listenup.composeapp.generated.resources.settings_haptic_feedback_subtitle
import listenup.composeapp.generated.resources.settings_hide_series_with_only_one
import listenup.composeapp.generated.resources.settings_hide_singlebook_series
import listenup.composeapp.generated.resources.settings_ignore_articles_when_sorting
import listenup.composeapp.generated.resources.notifications_settings_row_subtitle
import listenup.composeapp.generated.resources.notifications_settings_row_title
import listenup.composeapp.generated.resources.settings_manage_storage
import listenup.composeapp.generated.resources.settings_open_source_licenses
import listenup.composeapp.generated.resources.settings_rewind_a_few_seconds_when
import listenup.composeapp.generated.resources.settings_server_version
import listenup.composeapp.generated.resources.settings_share_logs
import listenup.composeapp.generated.resources.settings_share_logs_subtitle
import listenup.composeapp.generated.resources.settings_skip_backward
import listenup.composeapp.generated.resources.settings_skip_forward
import listenup.composeapp.generated.resources.settings_sleep_timer
import listenup.composeapp.generated.resources.settings_sort_ignoring_leading_articles_a
import listenup.composeapp.generated.resources.settings_speed_used_for_new_books
import listenup.composeapp.generated.resources.settings_view_and_manage_downloaded_audiobooks
import listenup.composeapp.generated.resources.settings_view_thirdparty_licenses
import listenup.composeapp.generated.resources.settings_wifi_only_downloads
import listenup.composeapp.generated.resources.settings_wifi_only_downloads_subtitle
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import org.koin.compose.viewmodel.koinViewModel
import listenup.composeapp.generated.resources.settings_dynamic_colors

/** What the Dynamic colors row says. */
internal const val DYNAMIC_COLORS_SUBTITLE = "Use colors from your wallpaper (Material You)"

/** How a skip length reads: `45s`, `2 min`, `1m 30s`. */
private fun formatSkipSeconds(seconds: Int): String =
    when {
        seconds >= 60 && seconds % 60 == 0 -> "${seconds / 60} min"
        seconds >= 60 -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds}s"
    }

/**
 * Settings screen.
 *
 * Displays user-configurable settings organized by category, each as an accent-themed group:
 * - Appearance: Theme, dynamic colors
 * - Playback: Speed, skip intervals, auto-rewind
 * - Sleep Timer: Default duration
 * - Library: Sorting and display options
 * - Listening stats: The time zone listening days are counted in
 * - Account: Server info, devices, sign out
 * - About: Version information, licenses
 *
 * @param onNavigateBack Callback to navigate back
 * @param onOpenSetting Opens a page at a setting on it, chosen in the search; never [SettingPage.SETTINGS], this page
 * @param onNavigateToDevices Optional callback to navigate to the devices screen
 * @param onNavigateToTimeZone Optional callback to open the stats time zone screen; null hides the Listening stats group
 * @param onNavigateToStorage Optional callback to navigate to the storage screen
 * @param onNavigateToLicenses Optional callback to navigate to licenses screen
 * @param onNavigateToNotificationSettings Optional callback to navigate to notification settings
 * @param onNavigateToHardcover Optional callback to navigate to the Hardcover screen; null (Desktop,
 *   which is frozen) hides the row
 * @param onNavigateToCategories Optional callback to open Categories; the row shows only when the user
 *   may curate the library
 * @param showDynamicColors Whether the dynamic-colors toggle is available on this platform
 * @param showAssistantAccess Whether this device can host assistant functions, so Account offers the
 *   "Let assistants use ListenUp" switch (Android 16 and later)
 * @param showSleepTimer Whether the sleep-timer group is shown
 * @param viewModel SettingsViewModel injected via Koin
 * @param searchViewModel What the search field finds, injected via Koin
 */
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onOpenSetting: (SettingPage, SettingLanding) -> Unit,
    onNavigateToDevices: (() -> Unit)? = null,
    onNavigateToTimeZone: (() -> Unit)? = null,
    onNavigateToStorage: (() -> Unit)? = null,
    onNavigateToLicenses: (() -> Unit)? = null,
    onNavigateToNotificationSettings: (() -> Unit)? = null,
    onNavigateToHardcover: (() -> Unit)? = null,
    onNavigateToCategories: (() -> Unit)? = null,
    showDynamicColors: Boolean = false,
    showAssistantAccess: Boolean = false,
    showSleepTimer: Boolean = true,
    viewModel: SettingsViewModel = koinViewModel(),
    searchViewModel: SettingsSearchViewModel = koinViewModel(),
) {
    val platformActions: SettingsPlatformActions = koinInject()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val hardcoverRow by viewModel.hardcoverRow.collectAsStateWithLifecycle()
    val canCurateLibrary by viewModel.canCurateLibrary.collectAsStateWithLifecycle()
    val assistantAccessEnabled by viewModel.assistantAccessEnabled.collectAsStateWithLifecycle()
    var showSignOutDialog by remember { mutableStateOf(false) }

    if (showSignOutDialog) {
        SignOutConfirmDialog(
            onConfirm = {
                viewModel.signOut()
                showSignOutDialog = false
            },
            onDismiss = { showSignOutDialog = false },
        )
    }

    val actions =
        remember(viewModel) {
            SettingsActions(
                onThemeModeChange = viewModel::setThemeMode,
                onDynamicColorsChange = viewModel::setDynamicColorsEnabled,
                onPlaybackSpeedChange = viewModel::setDefaultPlaybackSpeed,
                onVolumeBoostChange = viewModel::setDefaultVolumeBoostDb,
                onSkipForwardChange = viewModel::setDefaultSkipForwardSec,
                onSkipBackwardChange = viewModel::setDefaultSkipBackwardSec,
                onAutoRewindChange = viewModel::setAutoRewindEnabled,
                onSleepTimerChange = viewModel::setDefaultSleepTimerMin,
                onBedtimeEnabledChange = viewModel::setBedtimeEnabled,
                onBedtimeWindowChange = viewModel::setBedtimeWindow,
                onBedtimeLengthChange = viewModel::setBedtimeLength,
                onIgnoreTitleArticlesChange = viewModel::setIgnoreTitleArticles,
                onHideSingleBookSeriesChange = viewModel::setHideSingleBookSeries,
                onHapticFeedbackChange = viewModel::setHapticFeedbackEnabled,
                onWifiOnlyDownloadsChange = viewModel::setWifiOnlyDownloads,
            )
        }

    val assistantAccess = assistantAccessRowValue(showAssistantAccess, assistantAccessEnabled)
    val shownHardcoverRow = hardcoverRow.takeIf { onNavigateToHardcover != null }
    val searchResults by searchViewModel.uiState.collectAsStateWithLifecycle()
    SearchableSettings(
        shown =
            SettingsShown(
                state = state,
                dynamicColors = showDynamicColors,
                assistantAccess = assistantAccess != null,
                hardcover = shownHardcoverRow,
            ),
        results = searchResults,
        onEntriesChange = searchViewModel::setEntries,
        onQueryChange = searchViewModel::setQuery,
        onOpenPage = onOpenSetting,
        onBack = onNavigateBack,
    ) { modifier, searchField ->
        SettingsContent(
            state = state,
            actions = actions,
            showDynamicColors = showDynamicColors,
            showSleepTimer = showSleepTimer,
            onNavigateToDevices = onNavigateToDevices,
            onNavigateToStorage = onNavigateToStorage,
            onNavigateToLicenses = onNavigateToLicenses,
            onNavigateToNotificationSettings = onNavigateToNotificationSettings,
            onSignOutClick = { showSignOutDialog = true },
            onShareLogs = platformActions::shareLogs,
            hardcoverRow = shownHardcoverRow,
            onNavigateToHardcover = { onNavigateToHardcover?.invoke() },
            onNavigateToCategories = onNavigateToCategories.takeIf { canCurateLibrary },
            assistantAccessEnabled = assistantAccess,
            onAssistantAccessChange = viewModel::setAssistantAccessEnabled,
            onNavigateToTimeZone = onNavigateToTimeZone,
            searchField = searchField,
            modifier = modifier,
        )
    }
}

/**
 * The setting changes the Settings sections make, bound once to [SettingsViewModel] by
 * [SettingsScreen] — so [SettingsContent] renders from state alone and can be hosted without Koin.
 */
internal data class SettingsActions(
    val onThemeModeChange: (ThemeMode) -> Unit,
    val onDynamicColorsChange: (Boolean) -> Unit,
    val onPlaybackSpeedChange: (Float) -> Unit,
    val onVolumeBoostChange: (Float) -> Unit,
    val onSkipForwardChange: (Int) -> Unit,
    val onSkipBackwardChange: (Int) -> Unit,
    val onAutoRewindChange: (Boolean) -> Unit,
    val onSleepTimerChange: (Int?) -> Unit,
    val onBedtimeEnabledChange: (Boolean) -> Unit,
    val onBedtimeWindowChange: (startMinute: Int, endMinute: Int) -> Unit,
    val onBedtimeLengthChange: (SleepTimerMode) -> Unit,
    val onIgnoreTitleArticlesChange: (Boolean) -> Unit,
    val onHideSingleBookSeriesChange: (Boolean) -> Unit,
    val onHapticFeedbackChange: (Boolean) -> Unit,
    val onWifiOnlyDownloadsChange: (Boolean) -> Unit,
)

/**
 * The Settings sections under the top bar. A phone gets them as one column; from the medium width
 * up they spread into [SectionColumns] — as many columns as the window affords — so a tablet reads
 * Settings as a page of grouped cards rather than a phone column adrift in the middle.
 */
@Composable
internal fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    showDynamicColors: Boolean,
    showSleepTimer: Boolean,
    onNavigateToDevices: (() -> Unit)?,
    onNavigateToStorage: (() -> Unit)?,
    onNavigateToLicenses: (() -> Unit)?,
    onNavigateToNotificationSettings: (() -> Unit)?,
    onSignOutClick: () -> Unit,
    onShareLogs: () -> Unit,
    modifier: Modifier = Modifier,
    hardcoverRow: HardcoverRowState? = null,
    onNavigateToHardcover: () -> Unit = {},
    onNavigateToCategories: (() -> Unit)? = null,
    assistantAccessEnabled: Boolean? = null,
    onAssistantAccessChange: (Boolean) -> Unit = {},
    onNavigateToTimeZone: (() -> Unit)? = null,
    searchField: @Composable () -> Unit = {},
) {
    val scroll = rememberScrollState()
    val isWide =
        currentWindowAdaptiveInfoV2().windowSizeClass.isWidthAtLeastBreakpoint(
            WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
        )
    val appearance: @Composable () -> Unit = {
        AppearanceSection(state = state, showDynamicColors = showDynamicColors, actions = actions)
    }
    val playback: @Composable () -> Unit = { PlaybackSection(state = state, actions = actions) }
    val sleepTimer: @Composable () -> Unit = { SleepTimerSection(state = state, actions = actions) }
    val library: @Composable () -> Unit = {
        LibrarySection(state = state, actions = actions, onOpenCategories = onNavigateToCategories)
    }
    val account: @Composable () -> Unit = {
        AccountSection(
            state = state,
            onNavigateToDevices = onNavigateToDevices,
            hardcoverRow = hardcoverRow,
            onNavigateToHardcover = onNavigateToHardcover,
            assistantAccessEnabled = assistantAccessEnabled,
            onAssistantAccessChange = onAssistantAccessChange,
            onSignOutClick = onSignOutClick,
            actions = actions,
        )
    }
    val downloads: @Composable () -> Unit = { DownloadsSection(state = state, actions = actions) }
    val about: @Composable () -> Unit = {
        AboutSection(
            state = state,
            onNavigateToLicenses = onNavigateToLicenses,
            onShareLogs = onShareLogs,
            onNavigateToNotificationSettings = onNavigateToNotificationSettings,
        )
    }

    if (isWide) {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .landingViewport(scroll)
                    .verticalScroll(scroll)
                    .padding(horizontal = Spacing.screenMargin)
                    .padding(top = Spacing.sm, bottom = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sectionGap),
        ) {
            searchField()
            SectionColumns {
                section(appearance)
                section(playback)
                if (showSleepTimer) section(sleepTimer)
                section(library)
                onNavigateToTimeZone?.let { section { ListeningStatsSection(state = state, onOpenTimeZone = it) } }
                // The sign-out tile belongs to its account group; one section keeps them together.
                section { Column(verticalArrangement = Arrangement.spacedBy(Spacing.sectionGap)) { account() } }
                section(downloads)
                onNavigateToStorage?.let { section { StorageSection(onNavigateToStorage = it) } }
                section(about)
            }
        }
    } else {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .landingViewport(scroll)
                    .verticalScroll(scroll)
                    .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sectionGap),
        ) {
            searchField()
            appearance()
            playback()
            if (showSleepTimer) sleepTimer()
            library()
            onNavigateToTimeZone?.let { ListeningStatsSection(state = state, onOpenTimeZone = it) }
            account()
            downloads()
            onNavigateToStorage?.let { StorageSection(onNavigateToStorage = it) }
            about()
        }
    }
}

@Composable
private fun AppearanceSection(
    state: SettingsUiState,
    showDynamicColors: Boolean,
    actions: SettingsActions,
) {
    SectionGroup(
        label = stringResource(Res.string.settings_appearance),
    ) {
        SelectorRow(
            icon = ListenUpIcons.DarkModeFilled,
            accent = MaterialTheme.colorScheme.primary,
            title = stringResource(Res.string.common_theme),
            anchor = SettingId.THEME,
            subtitle = stringResource(Res.string.settings_choose_light_dark_or_follow),
            selectedValue = state.themeMode,
            options = ThemeMode.entries.toList(),
            formatValue = { mode ->
                when (mode) {
                    ThemeMode.SYSTEM -> "System"
                    ThemeMode.LIGHT -> "Light"
                    ThemeMode.DARK -> "Dark"
                }
            },
            onValueSelected = actions.onThemeModeChange,
        )
        if (showDynamicColors) {
            SettingToggleRow(
                icon = ListenUpIcons.PaletteFilled,
                accent = MaterialTheme.colorScheme.primary,
                title = stringResource(Res.string.settings_dynamic_colors),
                anchor = SettingId.DYNAMIC_COLORS,
                subtitle = DYNAMIC_COLORS_SUBTITLE,
                checked = state.dynamicColorsEnabled,
                onCheckedChange = actions.onDynamicColorsChange,
            )
        }
    }
}

@Composable
private fun PlaybackSection(
    state: SettingsUiState,
    actions: SettingsActions,
) {
    val accent = MaterialTheme.colorScheme.tertiary
    val pillContainer = MaterialTheme.colorScheme.tertiaryContainer
    val pillContent = MaterialTheme.colorScheme.onTertiaryContainer
    SectionGroup(
        label = stringResource(Res.string.common_playback),
    ) {
        SelectorRow(
            icon = ListenUpIcons.SpeedFilled,
            accent = accent,
            title = stringResource(Res.string.settings_default_speed),
            anchor = SettingId.DEFAULT_SPEED,
            subtitle = stringResource(Res.string.settings_speed_used_for_new_books),
            selectedValue = state.defaultPlaybackSpeed,
            options = PlaybackPresets.speedChoicesIncluding(state.defaultPlaybackSpeed),
            formatValue = { PlaybackPresets.speedLabel(it) },
            onValueSelected = actions.onPlaybackSpeedChange,
            pillContainerColor = pillContainer,
            pillContentColor = pillContent,
        )
        val boostOffLabel = stringResource(Res.string.player_boost_off)
        val boostLabels =
            VolumeBoostPresets.presets.associateWith { db ->
                VolumeBoostPresets.format(
                    db = db,
                    offLabel = boostOffLabel,
                    dbLabel = stringResource(Res.string.player_boost_db, db.roundToInt()),
                )
            }
        // The saved default is clamped to the boost range but never snapped to a preset, so a
        // value synced from another client can fall between the steps the map covers. Formatting
        // it up front keeps the lookup below total.
        val currentBoostLabel =
            VolumeBoostPresets.format(
                db = state.defaultVolumeBoostDb,
                offLabel = boostOffLabel,
                dbLabel = stringResource(Res.string.player_boost_db, state.defaultVolumeBoostDb.roundToInt()),
            )
        SelectorRow(
            icon = ListenUpIcons.VolumeUpFilled,
            accent = accent,
            title = stringResource(Res.string.settings_default_boost),
            anchor = SettingId.DEFAULT_VOLUME_BOOST,
            subtitle = stringResource(Res.string.settings_boost_used_for_new_books),
            selectedValue = state.defaultVolumeBoostDb,
            options = VolumeBoostPresets.presets,
            formatValue = { boostLabels[it] ?: currentBoostLabel },
            onValueSelected = actions.onVolumeBoostChange,
            pillContainerColor = pillContainer,
            pillContentColor = pillContent,
        )
        SelectorRow(
            icon = ListenUpIcons.Forward30Filled,
            accent = accent,
            title = stringResource(Res.string.settings_skip_forward),
            anchor = SettingId.SKIP_FORWARD,
            subtitle = stringResource(Res.string.settings_duration_when_pressing_skip_forward),
            selectedValue = state.defaultSkipForwardSec,
            options = PlaybackPresets.skipForwardChoicesIncluding(state.defaultSkipForwardSec),
            formatValue = ::formatSkipSeconds,
            onValueSelected = actions.onSkipForwardChange,
            pillContainerColor = pillContainer,
            pillContentColor = pillContent,
        )
        SelectorRow(
            icon = ListenUpIcons.Replay10Filled,
            accent = accent,
            title = stringResource(Res.string.settings_skip_backward),
            anchor = SettingId.SKIP_BACKWARD,
            subtitle = stringResource(Res.string.settings_duration_when_pressing_skip_backward),
            selectedValue = state.defaultSkipBackwardSec,
            options = PlaybackPresets.skipBackwardChoicesIncluding(state.defaultSkipBackwardSec),
            formatValue = ::formatSkipSeconds,
            onValueSelected = actions.onSkipBackwardChange,
            pillContainerColor = pillContainer,
            pillContentColor = pillContent,
        )
        SettingToggleRow(
            icon = ListenUpIcons.HistoryFilled,
            accent = accent,
            title = stringResource(Res.string.settings_autorewind_on_resume),
            anchor = SettingId.AUTO_REWIND,
            subtitle = stringResource(Res.string.settings_rewind_a_few_seconds_when),
            checked = state.autoRewindEnabled,
            onCheckedChange = actions.onAutoRewindChange,
        )
    }
}

/** Settings → Sleep timer: the default timer, then bedtime, with bedtime's rule under the group while it is on. */
@Composable
internal fun SleepTimerSection(
    state: SettingsUiState,
    actions: SettingsActions,
) {
    val accent = MaterialTheme.colorScheme.secondary
    SectionGroup(
        label = stringResource(Res.string.settings_sleep_timer),
        footer = if (state.bedtime.enabled) stringResource(Res.string.settings_bedtime_footer) else null,
    ) {
        SelectorRow(
            icon = ListenUpIcons.TimerFilled,
            accent = accent,
            title = stringResource(Res.string.settings_default_timer),
            anchor = SettingId.DEFAULT_SLEEP_TIMER,
            subtitle = stringResource(Res.string.settings_default_timer_hint),
            selectedValue = state.defaultSleepTimerMin,
            options = SleepTimerChoices.defaultChoicesIncluding(state.defaultSleepTimerMin),
            formatValue = { minutes -> minutes?.let { SleepTimerMode.Duration(it).label } ?: "Off" },
            onValueSelected = actions.onSleepTimerChange,
            pillContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            pillContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            // Only "Off" needs a newer server; the whole row waits only while no server has answered yet.
            availability =
                state.sleepTimerOffAvailability.takeIf { it == FeatureAvailability.ServerUnknown }
                    ?: FeatureAvailability.Available,
            limitedChoice =
                LimitedChoice(
                    value = null,
                    name = stringResource(Res.string.server_support_option_timer_off),
                    availability = state.sleepTimerOffAvailability,
                ),
        )
        BedtimeSettingRows(
            bedtime = state.bedtime,
            availability = state.bedtimeAvailability,
            defaultSleepMinutes = state.defaultSleepTimerMin,
            accent = accent,
            actions = actions,
        )
    }
}

@Composable
private fun LibrarySection(
    state: SettingsUiState,
    actions: SettingsActions,
    onOpenCategories: (() -> Unit)?,
) {
    val accent = MaterialTheme.colorScheme.primary
    SectionGroup(
        label = stringResource(Res.string.common_library),
    ) {
        SettingToggleRow(
            icon = ListenUpIcons.SortByAlphaFilled,
            accent = accent,
            title = stringResource(Res.string.settings_ignore_articles_when_sorting),
            anchor = SettingId.IGNORE_ARTICLES,
            subtitle = stringResource(Res.string.settings_sort_ignoring_leading_articles_a),
            checked = state.ignoreTitleArticles,
            onCheckedChange = actions.onIgnoreTitleArticlesChange,
        )
        SettingToggleRow(
            icon = ListenUpIcons.FilterNoneFilled,
            accent = accent,
            title = stringResource(Res.string.settings_hide_singlebook_series),
            anchor = SettingId.HIDE_SINGLE_BOOK_SERIES,
            subtitle = stringResource(Res.string.settings_hide_series_with_only_one),
            checked = state.hideSingleBookSeries,
            onCheckedChange = actions.onHideSingleBookSeriesChange,
        )
        CurationRow(onOpenCategories = onOpenCategories)
    }
}

/** Settings → Library → Categories: only for those who may curate the library (a null [onOpenCategories] draws nothing). */
@Composable
internal fun CurationRow(
    // Nullable on purpose: null draws nothing for those who may not curate.
    @Suppress("CanBeNonNullable")
    onOpenCategories: (() -> Unit)?,
) {
    if (onOpenCategories == null) return
    SettingNavigationRow(
        icon = ListenUpIcons.CategoryFilled,
        accent = MaterialTheme.colorScheme.primary,
        title = stringResource(Res.string.common_categories),
        anchor = SettingId.CATEGORIES,
        subtitle = stringResource(Res.string.admin_categories_curate_subtitle),
        onClick = onOpenCategories,
    )
}

@Composable
private fun AccountSection(
    state: SettingsUiState,
    onNavigateToDevices: (() -> Unit)?,
    hardcoverRow: HardcoverRowState?,
    onNavigateToHardcover: () -> Unit,
    assistantAccessEnabled: Boolean?,
    onAssistantAccessChange: (Boolean) -> Unit,
    onSignOutClick: () -> Unit,
    actions: SettingsActions,
) {
    val accent = MaterialTheme.colorScheme.primary
    SectionGroup(
        label = stringResource(Res.string.common_account),
    ) {
        state.serverUrl?.let { url ->
            InfoRow(
                icon = ListenUpIcons.DnsFilled,
                accent = accent,
                title = stringResource(Res.string.common_server),
                anchor = SettingId.SERVER_ADDRESS,
                value = url.removePrefix("https://").removePrefix("http://"),
            )
        }
        if (onNavigateToDevices != null) {
            SettingNavigationRow(
                icon = ListenUpIcons.DevicesFilled,
                accent = accent,
                title = stringResource(Res.string.settings_devices),
                anchor = SettingId.DEVICES,
                subtitle = stringResource(Res.string.devices_manage_active_sessions),
                onClick = onNavigateToDevices,
            )
        }
        HardcoverSettingsRow(rowState = hardcoverRow, onClick = onNavigateToHardcover)
        // Null where the device can't host assistant functions (no switch that would do nothing), or until the
        // stored choice is known (no off that flicks on).
        assistantAccessEnabled?.let { enabled ->
            AssistantAccessRow(checked = enabled, onCheckedChange = onAssistantAccessChange)
        }
        SettingToggleRow(
            icon = ListenUpIcons.VibrationFilled,
            accent = accent,
            title = stringResource(Res.string.settings_haptic_feedback),
            anchor = SettingId.HAPTIC_FEEDBACK,
            subtitle = stringResource(Res.string.settings_haptic_feedback_subtitle),
            checked = state.hapticFeedbackEnabled,
            onCheckedChange = actions.onHapticFeedbackChange,
        )
    }
    SignOutTile(onClick = onSignOutClick)
}

/**
 * The Account → Hardcover row, its subtitle reading the connection's state. A null [rowState] renders
 * nothing: Hardcover isn't offered on this server (or hasn't answered yet), so there's no dead end.
 */
@Composable
internal fun HardcoverSettingsRow(
    rowState: HardcoverRowState?,
    onClick: () -> Unit,
) {
    val subtitle = rowState?.let { hardcoverRowSubtitle(it) } ?: return
    SettingNavigationRow(
        icon = ListenUpIcons.MenuBook,
        accent = MaterialTheme.colorScheme.primary,
        title = stringResource(Res.string.hardcover_row_title),
        anchor = SettingId.HARDCOVER,
        subtitle = subtitle,
        onClick = onClick,
    )
}

/** What the Hardcover row says about the connection. */
@Composable
internal fun hardcoverRowSubtitle(rowState: HardcoverRowState): String =
    when (rowState) {
        HardcoverRowState.NotConnected -> stringResource(Res.string.hardcover_row_subtitle_not_connected)
        is HardcoverRowState.Connected -> stringResource(Res.string.hardcover_row_subtitle_connected, rowState.username)
        HardcoverRowState.Connecting -> stringResource(Res.string.hardcover_row_subtitle_connecting)
        HardcoverRowState.NeedsAttention -> stringResource(Res.string.hardcover_row_subtitle_needs_attention)
    }

@Composable
private fun DownloadsSection(
    state: SettingsUiState,
    actions: SettingsActions,
) {
    val accent = MaterialTheme.colorScheme.tertiary
    SectionGroup(
        label = stringResource(Res.string.settings_downloads),
    ) {
        SettingToggleRow(
            icon = ListenUpIcons.WifiFilled,
            accent = accent,
            title = stringResource(Res.string.settings_wifi_only_downloads),
            anchor = SettingId.WIFI_ONLY_DOWNLOADS,
            subtitle = stringResource(Res.string.settings_wifi_only_downloads_subtitle),
            checked = state.wifiOnlyDownloads,
            onCheckedChange = actions.onWifiOnlyDownloadsChange,
        )
    }
}

@Composable
private fun StorageSection(onNavigateToStorage: () -> Unit) {
    val accent = MaterialTheme.colorScheme.tertiary
    SectionGroup(
        label = stringResource(Res.string.common_storage),
    ) {
        SettingNavigationRow(
            icon = ListenUpIcons.DownloadFilled,
            accent = accent,
            title = stringResource(Res.string.settings_manage_storage),
            anchor = SettingId.MANAGE_STORAGE,
            subtitle = stringResource(Res.string.settings_view_and_manage_downloaded_audiobooks),
            onClick = onNavigateToStorage,
        )
    }
}

@Composable
private fun AboutSection(
    state: SettingsUiState,
    onNavigateToLicenses: (() -> Unit)?,
    onShareLogs: () -> Unit,
    onNavigateToNotificationSettings: (() -> Unit)?,
) {
    val accent = MaterialTheme.colorScheme.onSurfaceVariant
    SectionGroup(
        label = stringResource(Res.string.common_about),
    ) {
        InfoRow(
            icon = ListenUpIcons.VerifiedFilled,
            accent = accent,
            title = stringResource(Res.string.settings_app_version),
            anchor = SettingId.APP_VERSION,
            value = state.appVersion,
        )
        state.serverVersion?.let { version ->
            InfoRow(
                icon = ListenUpIcons.DnsFilled,
                accent = accent,
                title = stringResource(Res.string.settings_server_version),
                anchor = SettingId.SERVER_VERSION,
                value = version,
            )
        }
        if (onNavigateToLicenses != null) {
            SettingNavigationRow(
                icon = ListenUpIcons.GavelFilled,
                accent = accent,
                title = stringResource(Res.string.settings_open_source_licenses),
                anchor = SettingId.LICENSES,
                subtitle = stringResource(Res.string.settings_view_thirdparty_licenses),
                onClick = onNavigateToLicenses,
            )
        }
        SettingRow(
            icon = ListenUpIcons.ShareFilled,
            accent = accent,
            title = stringResource(Res.string.settings_share_logs),
            anchor = SettingId.LOGS,
            subtitle = stringResource(Res.string.settings_share_logs_subtitle),
            onClick = onShareLogs,
        )
        if (onNavigateToNotificationSettings != null) {
            SettingNavigationRow(
                icon = ListenUpIcons.NotificationsFilled,
                accent = accent,
                title = stringResource(Res.string.notifications_settings_row_title),
                anchor = SettingId.NOTIFICATIONS,
                subtitle = stringResource(Res.string.notifications_settings_row_subtitle),
                onClick = onNavigateToNotificationSettings,
            )
        }
    }
}

/** A setting whose value is one of a few: the value in a pill that opens a menu, the current one checked. */
@Composable
internal fun <T> SelectorRow(
    icon: ImageVector?,
    accent: Color,
    title: String,
    subtitle: String?,
    selectedValue: T,
    options: List<T>,
    formatValue: (T) -> String,
    onValueSelected: (T) -> Unit,
    anchor: Any? = null,
    pillContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    pillContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    availability: FeatureAvailability = FeatureAvailability.Available,
    optionName: String = title,
    limitedChoice: LimitedChoice<T>? = null,
) {
    ExplainedOption(
        name = limitedChoice?.name.orEmpty(),
        availability = limitedChoice?.availability ?: FeatureAvailability.Available,
    ) { explainChoice ->
        SettingRow(
            icon = icon,
            accent = accent,
            title = title,
            subtitle = subtitle,
            anchor = anchor,
            availability = availability,
            optionName = optionName,
        ) {
            SelectorMenu(
                selectedValue = selectedValue,
                options = options,
                formatValue = formatValue,
                onValueSelected = onValueSelected,
                pillContainerColor = pillContainerColor,
                pillContentColor = pillContentColor,
                isOpenable = availability.isAvailable,
                limitedChoice = limitedChoice.takeIf { explainChoice != null },
                onExplainChoice = { explainChoice?.invoke() },
            )
        }
    }
}

/**
 * The one entry of a [SelectorRow]'s menu that not every server can keep. While [availability] says no, it is grayed
 * and the reason stands right under it.
 *
 * @property name What the explanation calls it.
 */
internal data class LimitedChoice<T>(
    val value: T,
    val name: String,
    val availability: FeatureAvailability,
)

/** The value pill of a [SelectorRow] and, when [isOpenable], the menu it opens. */
@Composable
private fun <T> SelectorMenu(
    selectedValue: T,
    options: List<T>,
    formatValue: (T) -> String,
    onValueSelected: (T) -> Unit,
    pillContainerColor: Color,
    pillContentColor: Color,
    isOpenable: Boolean,
    limitedChoice: LimitedChoice<T>?,
    onExplainChoice: () -> Unit,
) {
    val haptics = LocalHaptics.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        ValuePill(
            value = formatValue(selectedValue),
            onClick = if (isOpenable) ({ expanded = true }) else null,
            containerColor = pillContainerColor,
            contentColor = pillContentColor,
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                val isCurrent = option == selectedValue
                val isLimited = limitedChoice != null && option == limitedChoice.value
                DropdownMenuItem(
                    enabled = !isLimited,
                    text = { Text(formatValue(option)) },
                    onClick = {
                        haptics.selectionTick()
                        onValueSelected(option)
                        expanded = false
                    },
                    // The current value is marked, and said: one choice of several.
                    modifier =
                        Modifier.semantics {
                            role = Role.RadioButton
                            selected = isCurrent
                        },
                    trailingIcon =
                        if (isCurrent) {
                            { Icon(ListenUpIcons.CheckFilled, contentDescription = null) }
                        } else {
                            null
                        },
                )
                if (limitedChoice != null && isLimited) {
                    UnavailableReasonMenuItem(limitedChoice.availability) {
                        expanded = false
                        onExplainChoice()
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(
    icon: ImageVector,
    accent: Color,
    title: String,
    value: String,
    anchor: SettingId,
) {
    SettingRow(
        icon = icon,
        accent = accent,
        title = title,
        subtitle = null,
        anchor = anchor,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = landingInk(resting = MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
}

/** Full-width destructive tile that opens the sign-out confirmation dialog. */
@Composable
private fun SignOutTile(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier =
            Modifier
                .landingHalo(SettingId.SIGN_OUT, shape = MaterialTheme.shapes.extraLarge, isControl = true)
                .fillMaxWidth()
                .semantics { role = Role.Button },
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = ListenUpIcons.LogoutFilled,
                contentDescription = null,
            )
            Text(
                text = stringResource(Res.string.common_sign_out),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
