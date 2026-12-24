package com.calypsan.listenup.client.features.settings

import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import listenup.composeapp.generated.resources.settings_time_zone
import com.calypsan.listenup.client.design.components.ExplainedOption
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.SectionColumnMinWidth
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.stats.TimeZoneCatalog
import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.client.presentation.settings.SettingsViewModel
import com.calypsan.listenup.domain.stats.StatsTimeZone
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_back
import listenup.composeapp.generated.resources.settings_time_zone_all
import listenup.composeapp.generated.resources.settings_time_zone_current_location
import listenup.composeapp.generated.resources.settings_time_zone_matches
import listenup.composeapp.generated.resources.settings_time_zone_matches_plural
import listenup.composeapp.generated.resources.settings_time_zone_no_match
import listenup.composeapp.generated.resources.settings_time_zone_search
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * The zone list behind Settings → Time zone: every zone, searchable by city, region or GMT offset. Picking one
 * counts listening days in it from now on, then [onPicked] closes the list. Should the server turn out not to keep a zone
 * while the list is open, a pick explains that instead.
 *
 * @param onBack Leaves without changing the zone.
 * @param onPicked Invoked after a pick is saved.
 * @param viewModel The Settings ViewModel, provided via Koin.
 */
@Composable
fun TimeZonePickerScreen(
    onBack: () -> Unit,
    onPicked: () -> Unit,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TimeZonePickerPage(
        state = state,
        onPick = { zone ->
            viewModel.setStatsTimeZone(zone)
            onPicked()
        },
        onBack = onBack,
    )
}

/**
 * The zone list for [state].
 *
 * @param onPick Invoked with a zone the server can keep. A pick explains instead once it no longer can.
 */
@Composable
internal fun TimeZonePickerPage(
    state: SettingsUiState,
    onPick: (StatsTimeZone) -> Unit,
    onBack: () -> Unit,
) {
    val entries = remember { TimeZoneCatalog.entries() }
    ExplainedOption(
        name = stringResource(Res.string.settings_time_zone),
        availability = state.statsTimeZoneAvailability,
    ) { explain ->
        TimeZonePicker(
            currentId = (state.statsTimeZone as? StatsTimeZone.Manual)?.zoneId ?: state.deviceZone?.id,
            deviceZone = state.deviceZone,
            entries = entries,
            onPick = { id -> explain?.invoke() ?: onPick(StatsTimeZone.Manual(id)) },
            onBack = onBack,
        )
    }
}

/**
 * The zone list: a search field that leads with Back, then — before a search — this device's zone under Current
 * location, then every zone (or the matches, counted). The chosen zone is tinted and checked wherever it appears.
 * From the medium width up the zones flow into as many columns as fit.
 *
 * @param currentId The chosen zone's id, or null when none is known.
 * @param deviceZone This device's zone, or null when the tz database doesn't know it.
 * @param entries Every zone, in the order to list them.
 * @param onPick Invoked with the id of the zone tapped.
 * @param onBack Leaves the list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeZonePicker(
    currentId: String?,
    deviceZone: TimeZoneEntry?,
    entries: List<TimeZoneEntry>,
    onPick: (String) -> Unit,
    onBack: () -> Unit,
) {
    val textState = rememberTextFieldState()
    val query = textState.text.toString()
    val shown = remember(entries, query) { TimeZoneCatalog.search(entries, query) }
    ListenUpScaffold(
        topBar = {
            val searchLabel = stringResource(Res.string.settings_time_zone_search)
            val searchBarState = rememberSearchBarState()
            val haptics = LocalHaptics.current
            SearchBar(
                state = searchBarState,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = Spacing.md),
                inputField = {
                    SearchBarDefaults.InputField(
                        textFieldState = textState,
                        searchBarState = searchBarState,
                        onSearch = {},
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = searchLabel },
                        placeholder = { Text(searchLabel) },
                        leadingIcon = {
                            IconButton(
                                onClick = {
                                    haptics.press()
                                    onBack()
                                },
                            ) {
                                Icon(
                                    ListenUpIcons.ArrowBack,
                                    contentDescription = stringResource(Res.string.common_back),
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    )
                },
            )
        },
    ) { padding ->
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(Spacing.xxl), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(Res.string.settings_time_zone_no_match, query.trim()),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            return@ListenUpScaffold
        }
        val searching = query.isNotBlank()
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = SectionColumnMinWidth),
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            if (!searching && deviceZone != null) {
                header(key = "current") { stringResource(Res.string.settings_time_zone_current_location) }
                fullWidthItem(key = "device") {
                    ZoneRow(
                        entry = deviceZone,
                        selected = deviceZone.id == currentId,
                        onClick = { onPick(deviceZone.id) },
                    )
                }
            }
            header(key = "all") {
                when {
                    !searching -> stringResource(Res.string.settings_time_zone_all)
                    shown.size == 1 -> stringResource(Res.string.settings_time_zone_matches, shown.size)
                    else -> stringResource(Res.string.settings_time_zone_matches_plural, shown.size)
                }
            }
            items(shown, key = { it.id }) { entry ->
                ZoneRow(entry = entry, selected = entry.id == currentId, onClick = { onPick(entry.id) })
            }
        }
    }
}

/** A row the width of the whole grid. */
private fun LazyGridScope.fullWidthItem(
    key: String,
    content: @Composable () -> Unit,
) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** A list subheader across the whole grid: `titleSmall` in `primary`, as a SectionGroup's are. */
private fun LazyGridScope.header(
    key: String,
    text: @Composable () -> String,
) = fullWidthItem(key = key) {
    Text(
        text = text(),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier =
            Modifier
                .padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.lg, bottom = Spacing.xs)
                .semantics { heading() },
    )
}

/**
 * One zone: its city over its region and offset. The chosen zone sits on a `secondaryContainer` tint with a check;
 * the row is one selectable node, so TalkBack reads it whole and says whether it is selected.
 */
@Composable
private fun ZoneRow(
    entry: TimeZoneEntry,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm)
                .clip(MaterialTheme.shapes.large)
                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .selectable(selected = selected) {
                    haptics.press()
                    onClick()
                }.heightIn(min = ZONE_ROW_MIN_HEIGHT)
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.city,
                style = MaterialTheme.typography.bodyLarge,
                color =
                    if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
            )
            Text(
                text = "${entry.region} · ${entry.offsetLabel}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected) {
            Icon(ListenUpIcons.CheckFilled, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Material's two-line list item height (m3.material.io/components/lists/specs). */
private val ZONE_ROW_MIN_HEIGHT = 64.dp
