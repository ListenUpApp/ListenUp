package com.calypsan.listenup.web.features.settings

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.settings.search.SettingEntry
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchUiState
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchViewModel
import com.calypsan.listenup.web.nav.RouteSession
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin

/**
 * Search in Settings, open for as long as the reader is in Settings or on a page under it, so coming back from a
 * deeper page finds the results as they were instead of asking the server about Hardcover again.
 *
 * It does not hold the query: the address does, and [onQuery] tells the search what the address says.
 */
class SettingsSearchSession(
    val results: StateFlow<SettingsSearchUiState>,
    val onEntries: (List<SettingEntry>) -> Unit,
    val onQuery: (String) -> Unit,
    override val close: () -> Unit,
) : RouteSession

/** How Settings gets its search. */
typealias OpenSettingsSearch = () -> SettingsSearchSession

/** The production source: the shared [SettingsSearchViewModel] over the started graph. */
fun graphSettingsSearch(koin: Koin): OpenSettingsSearch =
    {
        val viewModel = koin.get<SettingsSearchViewModel>()
        val store = ViewModelStore().apply { put("settings-search", viewModel) }
        SettingsSearchSession(
            results = viewModel.uiState,
            onEntries = viewModel::setEntries,
            onQuery = viewModel::setQuery,
            close = store::clear,
        )
    }
