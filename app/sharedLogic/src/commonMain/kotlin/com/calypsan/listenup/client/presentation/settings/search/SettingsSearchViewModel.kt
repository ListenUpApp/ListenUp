package com.calypsan.listenup.client.presentation.settings.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Search in Settings. The platform hands over the settings it has ([setEntries]) and what is typed ([setQuery]), and
 * draws [uiState]. Only settings this listener can use are ever found, and the results follow along when their role,
 * their Hardcover connection or Bedtime changes.
 *
 * Keep one instance for as long as Settings is open, the pages under it included: it holds the [query], so coming
 * back from a deeper page finds the results as they were. A result on Settings itself has an empty
 * [SettingMatch.path]; choosing it ends the search, with an empty [setQuery].
 */
class SettingsSearchViewModel(
    userRepository: UserRepository,
    permissionsRepository: PermissionsRepository,
    hardcoverRepository: HardcoverRepository,
    userPreferencesRepository: UserPreferencesRepository,
) : ViewModel() {
    /** What is typed in the field, exactly as typed. */
    val query: StateFlow<String>
        field = MutableStateFlow("")

    private val entries = MutableStateFlow<List<SettingEntry>>([])

    /**
     * Its own state flow, so it keeps the last answer while a deeper page is open: waiting for the server again on the
     * way back would drop the Hardcover results for a moment.
     */
    private val hardcover: StateFlow<HardcoverConnection?> =
        hardcoverRepository.observeConnection().stateIn(viewModelScope, WhileSubscribedForUi, null)

    private val searchable =
        combine(
            flow = entries,
            flow2 = userRepository.observeIsAdmin(),
            flow3 = permissionsRepository.observeCan(Permission.CURATE_LIBRARY),
            flow4 = userPreferencesRepository.observePreferences(),
            flow5 = hardcover,
        ) { entries, isAdmin, canCurateLibrary, preferences, hardcover ->
            val access =
                SettingAccess(
                    isAdmin = isAdmin,
                    canCurateLibrary = canCurateLibrary,
                    isBedtimeOn = preferences.bedtime.enabled,
                    hardcover = hardcover,
                )
            Searchable(findable = entries.findableWith(access), undecided = entries.awaitingHardcover(access))
        }

    /** What to show for [query]. */
    val uiState: StateFlow<SettingsSearchUiState> =
        combine(searchable, query) { settings, query -> searchSettings(settings.findable, query, settings.undecided) }
            .stateIn(viewModelScope, WhileSubscribedForUi, SettingsSearchUiState.Idle)

    /**
     * The settings this platform and device have, in the order its Settings shows them. Call it again when that
     * changes; who may find each one is not the caller's to decide.
     */
    fun setEntries(entries: List<SettingEntry>) {
        this.entries.value = entries
    }

    /** What the listener has typed; empty ends the search. */
    fun setQuery(query: String) {
        this.query.value = query
    }

    /** The settings to search, and the [undecided] ones, which only keep "no matches" from being said too soon. */
    private data class Searchable(
        val findable: List<SearchableSetting>,
        val undecided: List<SearchableSetting>,
    )
}
