package com.calypsan.listenup.client.presentation.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.NotificationPreferenceDto
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.notifications.NotificationPreference
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.NotificationRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.client.presentation.settings.search.SettingAccess
import com.calypsan.listenup.client.presentation.settings.search.notificationSetting
import com.calypsan.listenup.client.presentation.settings.search.observeSettingAccess
import com.calypsan.listenup.client.presentation.settings.search.requirement
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Screen state for the per-type notification preference toggles. */
sealed interface NotificationPrefsUiState {
    /** Initial state while the first server load is in flight. */
    data object Loading : NotificationPrefsUiState

    /** One row per registered type this listener can be sent, in registry order. */
    data class Data(
        val prefs: List<NotificationPreferenceDto>,
    ) : NotificationPrefsUiState

    /** Load failed — carries the typed error; the screen renders it via AppError.localized(). */
    data class Error(
        val error: AppError,
    ) : NotificationPrefsUiState
}

/**
 * Backs the Settings notification sub-screen: loads the server-resolved per-type preferences and
 * applies toggles optimistically, reverting (and surfacing on the ErrorBus) when the server refuses.
 *
 * The server lists every type to everyone. A type this listener is never sent has no row: what only admins are told,
 * and Hardcover's until the server is known to offer it. Search in Settings goes by the same rule, `SettingAccess.kt`.
 */
class NotificationPrefsViewModel(
    private val repo: NotificationRepository,
    private val errorBus: ErrorBus,
    userRepository: UserRepository,
    permissionsRepository: PermissionsRepository,
    userPreferencesRepository: UserPreferencesRepository,
    hardcoverRepository: HardcoverRepository,
) : ViewModel() {
    /** What the server answered, hidden types included — preferences are online RPC, so this is load-then-toggle. */
    private val loaded = MutableStateFlow<NotificationPrefsUiState>(NotificationPrefsUiState.Loading)

    private val access =
        observeSettingAccess(
            userRepository = userRepository,
            permissionsRepository = permissionsRepository,
            userPreferencesRepository = userPreferencesRepository,
            hardcover = hardcoverRepository.observeConnection().stateIn(viewModelScope, WhileSubscribedForUi, null),
            // No notification depends on the stats time zone.
            statsTimeZoneAvailability = flowOf(FeatureAvailability.Available),
        )

    /** Current preferences state, with the rows this listener has a use for. */
    val uiState: StateFlow<NotificationPrefsUiState> =
        combine(loaded, access) { state, access ->
            when (state) {
                is NotificationPrefsUiState.Data -> state.copy(prefs = state.prefs.filter { access.shows(it) })
                is NotificationPrefsUiState.Loading, is NotificationPrefsUiState.Error -> state
            }
        }.stateIn(viewModelScope, WhileSubscribedForUi, NotificationPrefsUiState.Loading)

    init {
        refresh()
    }

    /** (Re)loads the resolved preferences from the server. */
    fun refresh() {
        viewModelScope.launch {
            when (val result = repo.getPreferences()) {
                is AppResult.Success -> {
                    loaded.value = NotificationPrefsUiState.Data(result.data)
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    loaded.value = NotificationPrefsUiState.Error(result.error)
                }
            }
        }
    }

    /** Optimistically applies the toggle; reverts and surfaces the error if the server refuses. */
    fun setPreference(
        type: String,
        preference: NotificationPreference,
    ) {
        val before = loaded.value as? NotificationPrefsUiState.Data ?: return
        loaded.value =
            NotificationPrefsUiState.Data(
                before.prefs.map { if (it.type == type) it.copy(preference = preference) else it },
            )
        viewModelScope.launch {
            when (val result = repo.updatePreference(type, preference)) {
                is AppResult.Success -> {}

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    loaded.value = before
                }
            }
        }
    }
}

/** Whether [pref] has a row. A type this app doesn't know is left in, for the platform to decide. */
private fun SettingAccess.shows(pref: NotificationPreferenceDto): Boolean {
    val setting = notificationSetting(pref.type) ?: return true
    return meets(setting.requirement)
}
