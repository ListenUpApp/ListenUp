package com.calypsan.listenup.client.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.LandingHost
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import com.calypsan.listenup.client.design.components.SectionColumns
import com.calypsan.listenup.client.design.components.SectionGroup
import com.calypsan.listenup.client.design.components.SegmentedGroup
import com.calypsan.listenup.client.design.components.SettingRow
import com.calypsan.listenup.client.design.components.SettingToggleRow
import com.calypsan.listenup.client.design.components.landingViewport
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.stats.TimeZoneCatalog
import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.client.features.settings.search.SettingLanding
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.presentation.settings.SettingsViewModel
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.domain.stats.StatsTimeZone
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.settings_listening_stats
import listenup.composeapp.generated.resources.settings_time_zone
import listenup.composeapp.generated.resources.settings_time_zone_auto
import listenup.composeapp.generated.resources.settings_time_zone_auto_support
import listenup.composeapp.generated.resources.settings_time_zone_automatic_value
import listenup.composeapp.generated.resources.settings_time_zone_away
import listenup.composeapp.generated.resources.settings_time_zone_footer
import listenup.composeapp.generated.resources.settings_time_zone_group_footer
import listenup.composeapp.generated.resources.settings_time_zone_manual_value
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * Settings → Listening stats → Time zone: the Set automatically switch and the zone listening days are counted in.
 *
 * @param onBack Back to Settings.
 * @param onOpenPicker Opens the zone list; only reachable while the switch is off.
 * @param landing The setting to open at, from a search in Settings.
 * @param viewModel The Settings ViewModel, provided via Koin.
 */
@Composable
fun TimeZoneScreen(
    onBack: () -> Unit,
    onOpenPicker: () -> Unit,
    landing: SettingLanding? = null,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LandingHost(landing = landing, isLoaded = true) {
        TimeZonePage(
            state = state,
            onAutomaticChange = viewModel::setStatsTimeZoneAutomatic,
            onOpenPicker = onOpenPicker,
            onBack = onBack,
        )
    }
}

@Composable
private fun TimeZonePage(
    state: SettingsUiState,
    onAutomaticChange: (Boolean) -> Unit,
    onOpenPicker: () -> Unit,
    onBack: () -> Unit,
) {
    ListenUpScaffold(
        topBar = { ListenUpTopAppBar(title = stringResource(Res.string.settings_time_zone), onBack = onBack) },
    ) { padding ->
        val isWide =
            currentWindowAdaptiveInfoV2().windowSizeClass.isWidthAtLeastBreakpoint(
                WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
            )
        val settings: @Composable () -> Unit = {
            TimeZoneSettings(
                state = state,
                onAutomaticChange = onAutomaticChange,
                onOpenPicker = onOpenPicker,
            )
        }
        val scroll = rememberScrollState()
        if (isWide) {
            // One card in the settings masonry, as wide as a Settings column rather than stretched across a tablet.
            SectionColumns(
                modifier =
                    Modifier
                        .padding(padding)
                        .fillMaxSize()
                        .landingViewport(scroll)
                        .verticalScroll(scroll)
                        .padding(horizontal = Spacing.screenMargin, vertical = 16.dp),
            ) { section(settings) }
        } else {
            Column(
                modifier =
                    Modifier
                        .padding(padding)
                        .fillMaxSize()
                        .landingViewport(scroll)
                        .verticalScroll(scroll)
                        .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
            ) { settings() }
        }
    }
}

/**
 * The Time zone screen's group: the switch, then the zone — the device's while the switch is on, shown but not
 * changeable — then what the setting governs and, when the chosen zone isn't this device's, where each one is.
 *
 * @param state Settings, for the stats time zone and the device's zone.
 * @param onAutomaticChange Invoked with the switch's new value.
 * @param onOpenPicker Opens the zone list.
 */
@Composable
internal fun TimeZoneSettings(
    state: SettingsUiState,
    onAutomaticChange: (Boolean) -> Unit,
    onOpenPicker: () -> Unit,
) {
    val manual = state.statsTimeZone as? StatsTimeZone.Manual
    val chosen = if (manual == null) state.deviceZone else rememberZoneEntry(manual.zoneId)
    // A manual zone this device doesn't know is still named, by the city in its id, never as the device's zone.
    val zoneValue =
        when {
            chosen != null -> "${chosen.city} · ${chosen.offsetLabel}"
            manual != null -> cityOf(manual.zoneId)
            else -> null
        }
    Column {
        SegmentedGroup {
            SettingToggleRow(
                title = stringResource(Res.string.settings_time_zone_auto),
                anchor = SettingId.TIME_ZONE_AUTOMATIC,
                subtitle = stringResource(Res.string.settings_time_zone_auto_support),
                checked = manual == null,
                onCheckedChange = onAutomaticChange,
                availability = state.statsTimeZoneAvailability,
            )
            SettingRow(
                title = stringResource(Res.string.settings_time_zone),
                subtitle = zoneValue,
                onClick = onOpenPicker,
                enabled = manual != null,
                isSubtitleValue = true,
                availability = state.statsTimeZoneAvailability,
            )
        }
        FooterNote(stringResource(Res.string.settings_time_zone_footer))
        val device = state.deviceZone
        if (manual != null && chosen != null && device != null && chosen.id != device.id) {
            FooterNote(
                stringResource(
                    Res.string.settings_time_zone_away,
                    device.city,
                    device.offsetLabel,
                    chosen.city,
                    chosen.offsetLabel,
                ),
            )
        }
    }
}

/**
 * Settings → Listening stats: one row naming how the zone is chosen and which it is, under the rule it sets.
 *
 * @param state Settings, for the stats time zone and the device's zone.
 * @param onOpenTimeZone Opens the Time zone screen.
 */
@Composable
internal fun ListeningStatsSection(
    state: SettingsUiState,
    onOpenTimeZone: () -> Unit,
) {
    val subtitle = timeZoneSummary(state)
    SectionGroup(
        label = stringResource(Res.string.settings_listening_stats),
        footer = stringResource(Res.string.settings_time_zone_group_footer),
    ) {
        SettingRow(
            title = stringResource(Res.string.settings_time_zone),
            anchor = SettingId.TIME_ZONE,
            subtitle = subtitle,
            isSubtitleValue = true,
            availability = state.statsTimeZoneAvailability,
            icon = ListenUpIcons.Language,
            accent = MaterialTheme.colorScheme.primary,
            onClick = onOpenTimeZone,
        )
    }
}

/** How the zone is chosen and which it is, "Automatic · London"; null while the device's own is unknown. */
@Composable
internal fun timeZoneSummary(state: SettingsUiState): String? {
    val manual =
        state.statsTimeZone as? StatsTimeZone.Manual
            ?: return state.deviceZone?.let { stringResource(Res.string.settings_time_zone_automatic_value, it.city) }
    val city = rememberZoneEntry(manual.zoneId)?.city ?: cityOf(manual.zoneId)
    return stringResource(Res.string.settings_time_zone_manual_value, city)
}

/** The catalog's entry for [zoneId], with its offset as of now; null for no id or a zone this device doesn't know. */
@Composable
private fun rememberZoneEntry(zoneId: String?): TimeZoneEntry? =
    remember(zoneId) { zoneId?.let(TimeZoneCatalog::entry) }

/** The city a zone id names, as the catalog labels it: `America/Port_of_Spain` is "Port of Spain". */
private fun cityOf(zoneId: String): String = zoneId.substringAfterLast('/').replace('_', ' ')

/** A note under a group, in the style of [SectionGroup]'s footer. */
@Composable
private fun FooterNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm),
    )
}
