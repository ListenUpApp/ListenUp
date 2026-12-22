package com.calypsan.listenup.client.features.settings.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.LandingHost
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.settings.search.SettingEntry
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchUiState
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_settings
import org.jetbrains.compose.resources.stringResource

/**
 * Settings with its search: the page under its top bar, the results over it while it is searched, and the row a result
 * on this page leads to. Choosing a result only ever goes to the setting; it never changes it.
 *
 * @param shown What decides which settings there are to find.
 * @param results What matches the query last given to [onQueryChange].
 * @param onEntriesChange Invoked with everything that can be found, when the search opens and when that changes.
 * @param onQueryChange Invoked with what is typed, and with nothing when the search ends.
 * @param onOpenPage Opens another page at the setting chosen.
 * @param settings The settings, given the modifier for what scrolls and the resting search field to begin with.
 */
@Composable
internal fun SearchableSettings(
    shown: SettingsShown,
    results: SettingsSearchUiState,
    onEntriesChange: (List<SettingEntry>) -> Unit,
    onQueryChange: (String) -> Unit,
    onOpenPage: (SettingPage, SettingLanding) -> Unit,
    onBack: () -> Unit,
    settings: @Composable (modifier: Modifier, searchField: @Composable () -> Unit) -> Unit,
) {
    val search = rememberSettingsSearchState()
    var barHeight by remember { mutableStateOf(0.dp) }
    Box {
        // Every row is there from the start, also while the settings kept on the server are still being fetched.
        LandingHost(landing = search.landing, isLoaded = true, animateScroll = true) {
            ListenUpScaffold(
                modifier = Modifier.behindSearch(search.isOpen),
                topBar = { ListenUpTopAppBar(title = stringResource(Res.string.common_settings), onBack = onBack) },
            ) { padding ->
                SideEffect { barHeight = padding.calculateTopPadding() }
                settings(Modifier.padding(padding)) { SettingsSearchButton(onClick = search::open) }
            }
        }
        if (search.isOpen) {
            val index = settingsIndex(shown)
            val byId = remember(index) { index.associateBy { it.entry.id } }
            LaunchedEffect(index) { onEntriesChange(index.map { it.entry }) }
            SettingsSearchView(
                search = search,
                results = results,
                tiles = byId,
                dockTop = barHeight + Spacing.sm,
                onChoose = { setting ->
                    val page = byId[setting]?.page ?: SettingPage.SETTINGS
                    if (page == SettingPage.SETTINGS) {
                        search.landOn(setting)
                    } else {
                        onOpenPage(page, SettingLanding.on(setting))
                    }
                },
            )
        }
    }
    val latestOnQueryChange by rememberUpdatedState(onQueryChange)
    LaunchedEffect(search) { snapshotFlow { search.text.text.toString() }.collect { latestOnQueryChange(it) } }
}
