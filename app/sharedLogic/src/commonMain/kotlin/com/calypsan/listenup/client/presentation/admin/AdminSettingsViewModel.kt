package com.calypsan.listenup.client.presentation.admin

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.admin.HardcoverSourceStatus
import com.calypsan.listenup.api.dto.admin.RatingSourceStatus
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.metadata.MetadataLocale
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ExternalRatingSource
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.client.domain.usecase.admin.LoadServerSettingsUseCase
import com.calypsan.listenup.client.domain.usecase.admin.UpdateServerSettingsUseCase
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * ViewModel for admin server settings screen.
 *
 * Manages server-identity settings: display name and optional public remote URL.
 * The text fields are local-only until the user taps the Save FAB ([saveAll]);
 * the inbox quarantine toggle, being a switch, persists immediately on tap
 * ([setHoldNewBooksForReview]) and reverts if the server rejects it.
 */
class AdminSettingsViewModel(
    private val loadServerSettingsUseCase: LoadServerSettingsUseCase,
    private val updateServerSettingsUseCase: UpdateServerSettingsUseCase,
    private val errorBus: ErrorBus,
    availabilities: FeatureAvailabilities,
) : ViewModel() {
    val state: StateFlow<AdminSettingsUiState>
        field = MutableStateFlow<AdminSettingsUiState>(AdminSettingsUiState.Loading)

    /** Whether the server can keep the inbox switch and the store region; held live, so settings loaded later know. */
    private val holdNewBooks: StateFlow<FeatureAvailability> =
        availabilities
            .observe(ServerFeature.HOLD_NEW_BOOKS)
            .stateIn(viewModelScope, SharingStarted.Eagerly, FeatureAvailability.Available)
    private val metadataRegion: StateFlow<FeatureAvailability> =
        availabilities
            .observe(ServerFeature.METADATA_REGION)
            .stateIn(viewModelScope, SharingStarted.Eagerly, FeatureAvailability.Available)

    /** Baseline values from the server, used to compute dirty state. */
    private var savedServerName: String = ""
    private var savedRemoteUrl: String = ""
    private var savedHoldNewBooksForReview: Boolean = false
    private var savedPushNotificationsEnabled: Boolean = true
    private var savedMetadataRegion: String = MetadataLocale.DEFAULT.region

    init {
        loadSettings()
        holdNewBooks
            .onEach { availability -> updateReady { it.copy(holdNewBooksAvailability = availability) } }
            .launchIn(viewModelScope)
        metadataRegion
            .onEach { availability -> updateReady { it.copy(metadataRegionAvailability = availability) } }
            .launchIn(viewModelScope)
    }

    fun loadSettings() {
        viewModelScope.launch { refreshNow() }
    }

    /** [loadSettings], but suspending until the fetch has finished (success or failure), so a pull spinner can wait for it. */
    suspend fun refreshNow() {
        when (val result = loadServerSettingsUseCase()) {
            is AppResult.Success -> {
                savedServerName = result.data.serverName
                savedRemoteUrl = result.data.remoteUrl.orEmpty()
                savedHoldNewBooksForReview = result.data.holdNewBooksForReview
                savedPushNotificationsEnabled = result.data.pushNotificationsEnabled
                savedMetadataRegion = result.data.metadataRegion
                state.update { current ->
                    if (current is AdminSettingsUiState.Ready) {
                        current.copy(
                            serverName = result.data.serverName,
                            remoteUrl = result.data.remoteUrl.orEmpty(),
                            holdNewBooksForReview = result.data.holdNewBooksForReview,
                            pushNotificationsEnabled = result.data.pushNotificationsEnabled,
                            metadataRegion = result.data.metadataRegion,
                            error = null,
                        )
                    } else {
                        AdminSettingsUiState.Ready(
                            serverName = result.data.serverName,
                            remoteUrl = result.data.remoteUrl.orEmpty(),
                            holdNewBooksForReview = result.data.holdNewBooksForReview,
                            pushNotificationsEnabled = result.data.pushNotificationsEnabled,
                            metadataRegion = result.data.metadataRegion,
                            holdNewBooksAvailability = holdNewBooks.value,
                            metadataRegionAvailability = metadataRegion.value,
                        )
                    }
                }
                loadRatingSources()
                loadHardcoverSource()
                updateReady { it.copy(areSourcesSettled = true) }
            }

            is AppResult.Failure -> {
                logger.error { "Failed to load server settings: ${result.error}" }
                state.update { current ->
                    if (current is AdminSettingsUiState.Ready) {
                        current.copy(error = result.error)
                    } else {
                        AdminSettingsUiState.Error(result.error)
                    }
                }
            }
        }
    }

    /** Loaded alongside the rest of the settings — see [loadSettings]. */
    private suspend fun loadRatingSources() {
        when (val result = loadServerSettingsUseCase.ratingSources()) {
            is AppResult.Success -> {
                updateReady { it.copy(ratingSources = result.data).withDirty() }
            }

            is AppResult.Failure -> {
                errorBus.emit(result.error)
                logger.error { "Failed to load rating sources: ${result.error}" }
            }
        }
    }

    /** Loaded alongside the rest of the settings — see [loadSettings]. A failure leaves the section out. */
    private suspend fun loadHardcoverSource() {
        when (val result = loadServerSettingsUseCase.hardcoverSource()) {
            is AppResult.Success -> {
                updateReady { it.copy(hardcoverSource = result.data) }
            }

            is AppResult.Failure -> {
                errorBus.emit(result.error)
                logger.error { "Failed to load the Hardcover source: ${result.error.code}" }
            }
        }
    }

    /**
     * Update the server display name (local only).
     */
    fun setServerName(name: String) {
        updateReady { it.copy(serverName = name).withDirty() }
    }

    /**
     * Update the remote access URL (local only).
     */
    fun setRemoteUrl(url: String) {
        updateReady { it.copy(remoteUrl = url).withDirty() }
    }

    /**
     * Toggle the server-wide inbox quarantine gate. Unlike the batched text fields, a switch applies
     * on tap: this optimistically reflects the flip, persists it immediately, and reverts to the last
     * server-confirmed value if the save fails.
     */
    fun setHoldNewBooksForReview(enabled: Boolean) {
        if (!readyState { holdNewBooksAvailability.isAvailable }) return
        // Optimistically reflect the flip so the switch tracks the tap.
        updateReady { it.copy(holdNewBooksForReview = enabled).withDirty() }
        viewModelScope.launch {
            when (val result = updateServerSettingsUseCase.updateHoldNewBooksForReview(enabled)) {
                is AppResult.Success -> {
                    savedHoldNewBooksForReview = enabled
                    logger.info { "Inbox setting saved: $enabled" }
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    logger.error { "Failed to save inbox setting: ${result.error}" }
                    // Revert the optimistic flip to the last server-confirmed value.
                    updateReady { ready ->
                        ready
                            .copy(
                                holdNewBooksForReview = savedHoldNewBooksForReview,
                                error = result.error,
                            ).withDirty()
                    }
                }
            }
        }
    }

    /**
     * Toggle server-wide push notifications. Like [setHoldNewBooksForReview], a switch applies on tap:
     * this optimistically reflects the flip, persists it immediately, and reverts to the last
     * server-confirmed value if the save fails.
     */
    fun setPushNotificationsEnabled(enabled: Boolean) {
        // Optimistically reflect the flip so the switch tracks the tap.
        updateReady { it.copy(pushNotificationsEnabled = enabled).withDirty() }
        viewModelScope.launch {
            when (val result = updateServerSettingsUseCase.updatePushNotificationsEnabled(enabled)) {
                is AppResult.Success -> {
                    savedPushNotificationsEnabled = enabled
                    logger.info { "Push notifications setting saved: $enabled" }
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    logger.error { "Failed to save push notifications setting: ${result.error}" }
                    // Revert the optimistic flip to the last server-confirmed value.
                    updateReady { ready ->
                        ready
                            .copy(
                                pushNotificationsEnabled = savedPushNotificationsEnabled,
                                error = result.error,
                            ).withDirty()
                    }
                }
            }
        }
    }

    /**
     * Sets the library's Audible store. Like the switches, a choice applies at once: optimistic, and
     * reverted to the last server-confirmed store if the save fails.
     */
    fun setMetadataRegion(region: String) {
        if (!readyState { metadataRegionAvailability.isAvailable }) return
        updateReady { it.copy(metadataRegion = region) }
        viewModelScope.launch {
            when (val result = updateServerSettingsUseCase.updateMetadataRegion(region)) {
                is AppResult.Success -> {
                    savedMetadataRegion = result.data.metadataRegion
                    updateReady { it.copy(metadataRegion = result.data.metadataRegion) }
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    logger.error { "Failed to save the store region: ${result.error.code}" }
                    updateReady { it.copy(metadataRegion = savedMetadataRegion, error = result.error) }
                }
            }
        }
    }

    /**
     * Switch [source] on or off. Like [setHoldNewBooksForReview], a switch applies on tap: this
     * optimistically flips just that source's row, persists it immediately, and reverts to the
     * last server-confirmed list if the save fails.
     */
    fun setRatingSourceEnabled(
        source: ExternalRatingSource,
        enabled: Boolean,
    ) {
        val previous = (state.value as? AdminSettingsUiState.Ready)?.ratingSources ?: return
        updateReady { ready ->
            val flipped =
                ready.ratingSources.map { status ->
                    if (status.source == source) status.copy(enabled = enabled) else status
                }
            ready.copy(ratingSources = flipped).withDirty()
        }
        viewModelScope.launch {
            when (val result = updateServerSettingsUseCase.setRatingSourceEnabled(source, enabled)) {
                is AppResult.Success -> {
                    updateReady { it.copy(ratingSources = result.data).withDirty() }
                    logger.info { "Rating source $source set to enabled=$enabled" }
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    logger.error { "Failed to set rating source $source enabled=$enabled: ${result.error}" }
                    // Revert the optimistic flip to the last server-confirmed list.
                    updateReady { it.copy(ratingSources = previous, error = result.error).withDirty() }
                }
            }
        }
    }

    /**
     * Sends [token] to be checked with Hardcover and stored on the server (#1542). It is never kept here
     * and never logged: it goes out once, and only its owner comes back. A refusal is shown beside the
     * field ([HardcoverTokenSave.Refused]) and not on the error bus, which would say it twice.
     */
    fun saveHardcoverApiToken(token: String) {
        val ready = state.value as? AdminSettingsUiState.Ready ?: return
        if (token.isBlank() || ready.hardcoverTokenSave == HardcoverTokenSave.Busy) return
        updateReady { it.copy(hardcoverTokenSave = HardcoverTokenSave.Busy) }
        viewModelScope.launch {
            when (val result = updateServerSettingsUseCase.setHardcoverApiToken(token)) {
                is AppResult.Success -> {
                    updateReady { it.copy(hardcoverSource = result.data, hardcoverTokenSave = HardcoverTokenSave.Idle) }
                }

                is AppResult.Failure -> {
                    logger.warn { "Hardcover API token not saved: ${result.error.code}" }
                    updateReady { it.copy(hardcoverTokenSave = HardcoverTokenSave.Refused(result.error)) }
                }
            }
        }
    }

    /** Removes the server's Hardcover API token. The screens confirm before calling this. */
    fun removeHardcoverApiToken() {
        updateReady { it.copy(hardcoverTokenSave = HardcoverTokenSave.Busy) }
        viewModelScope.launch {
            when (val result = updateServerSettingsUseCase.clearHardcoverApiToken()) {
                is AppResult.Success -> {
                    updateReady { it.copy(hardcoverSource = result.data, hardcoverTokenSave = HardcoverTokenSave.Idle) }
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    logger.error { "Failed to remove the Hardcover API token: ${result.error.code}" }
                    updateReady { it.copy(hardcoverTokenSave = HardcoverTokenSave.Idle, error = result.error) }
                }
            }
        }
    }

    /**
     * Switches Hardcover metadata on or off. Like the other switches it applies on tap: optimistic, and
     * reverted to the last server-confirmed status if the save fails.
     */
    fun setHardcoverMetadataEnabled(enabled: Boolean) {
        val previous = (state.value as? AdminSettingsUiState.Ready)?.hardcoverSource ?: return
        updateReady { it.copy(hardcoverSource = previous.copy(metadataEnabled = enabled)) }
        viewModelScope.launch {
            when (val result = updateServerSettingsUseCase.setHardcoverMetadataEnabled(enabled)) {
                is AppResult.Success -> {
                    updateReady { it.copy(hardcoverSource = result.data) }
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    logger.error { "Failed to set Hardcover metadata enabled=$enabled: ${result.error.code}" }
                    updateReady { it.copy(hardcoverSource = previous, error = result.error) }
                }
            }
        }
    }

    /** The admin is editing the token again, so the last refusal no longer applies. */
    fun clearHardcoverTokenError() {
        updateReady { ready ->
            if (ready.hardcoverTokenSave is HardcoverTokenSave.Refused) {
                ready.copy(
                    hardcoverTokenSave = HardcoverTokenSave.Idle,
                )
            } else {
                ready
            }
        }
    }

    /**
     * Persist all current settings to the server.
     *
     * Each changed field is saved independently. A failure in any one field
     * surfaces as a transient error on [AdminSettingsUiState.Ready] and aborts
     * the remaining saves — the error is also forwarded to the global error bus.
     */
    @Suppress("ReturnCount")
    fun saveAll() {
        val ready = state.value as? AdminSettingsUiState.Ready ?: return

        viewModelScope.launch {
            updateReady { it.copy(isSaving = true, error = null) }

            // Save server name if changed
            if (ready.serverName != savedServerName) {
                when (val result = updateServerSettingsUseCase.updateServerName(ready.serverName)) {
                    is AppResult.Success -> {
                        savedServerName = result.data.serverName
                        logger.info { "Server name saved: ${result.data.serverName}" }
                    }

                    is AppResult.Failure -> {
                        errorBus.emit(result.error)
                        logger.error { "Failed to save server name: ${result.error}" }
                        updateReady { latest ->
                            latest
                                .copy(
                                    isSaving = false,
                                    error = result.error,
                                ).withDirty()
                        }
                        return@launch
                    }
                }
            }

            // Save remote URL if changed
            if (ready.remoteUrl != savedRemoteUrl) {
                when (val result = updateServerSettingsUseCase.updateRemoteUrl(ready.remoteUrl)) {
                    is AppResult.Success -> {
                        savedRemoteUrl = ready.remoteUrl
                        logger.info { "Remote URL saved: ${ready.remoteUrl}" }
                    }

                    is AppResult.Failure -> {
                        errorBus.emit(result.error)
                        logger.error { "Failed to save remote URL: ${result.error}" }
                        updateReady { latest ->
                            latest
                                .copy(
                                    isSaving = false,
                                    error = result.error,
                                ).withDirty()
                        }
                        return@launch
                    }
                }
            }

            // Note: the inbox toggle is NOT saved here — [setHoldNewBooksForReview] persists it immediately on tap.

            updateReady { it.copy(isSaving = false).withDirty() }
        }
    }

    fun clearError() {
        updateReady { it.copy(error = null) }
    }

    /**
     * Apply [transform] to state only if it is currently [AdminSettingsUiState.Ready].
     * No-ops when state is [AdminSettingsUiState.Loading] or [AdminSettingsUiState.Error].
     */
    private fun updateReady(transform: (AdminSettingsUiState.Ready) -> AdminSettingsUiState.Ready) {
        state.update { current ->
            if (current is AdminSettingsUiState.Ready) transform(current) else current
        }
    }

    /** Whether the page has loaded and [condition] holds for what it shows. */
    private inline fun readyState(condition: AdminSettingsUiState.Ready.() -> Boolean): Boolean =
        (state.value as? AdminSettingsUiState.Ready)?.condition() == true

    /**
     * Recompute [AdminSettingsUiState.Ready.isDirty] by comparing the edit-buffer fields
     * against the saved baseline captured from the server.
     */
    private fun AdminSettingsUiState.Ready.withDirty(): AdminSettingsUiState.Ready =
        copy(
            isDirty =
                serverName != savedServerName ||
                    remoteUrl != savedRemoteUrl,
        )
}

/**
 * UI state for the admin server settings screen.
 *
 * Sealed hierarchy:
 * - [Loading] before the first `LoadServerSettingsUseCase` response.
 * - [Ready] once settings have loaded; carries the edit-buffer fields
 *   (`serverName`, `remoteUrl`) that the user mutates before tapping Save,
 *   plus the `isDirty` flag (recomputed on every edit-buffer mutation),
 *   the `isSaving` overlay, and a transient `error` surfaced via snackbar.
 * - [Error] terminal state when the initial load fails. Refresh failures
 *   after reaching [Ready] surface via the transient `error` field on
 *   [Ready] instead.
 */
sealed interface AdminSettingsUiState {
    data object Loading : AdminSettingsUiState

    /**
     * Settings have loaded; carries edit-buffer fields, `isDirty`, `isSaving`,
     * and a transient `error`.
     *
     * @property ratingSources every outside rating source, with its enabled flag and last-fetch
     *   health — loaded alongside the rest of the settings, toggled immediately on tap like
     *   [holdNewBooksForReview].
     * @property hardcoverSource Admin → Hardcover (#1542): the API token's state and the metadata switch;
     *   null until loaded, and the section is left out while it is.
     * @property hardcoverTokenSave whether a token is being checked, or why the last one was refused.
     * @property metadataRegion the library's Audible store token, saved on choice.
     * @property areSourcesSettled whether [ratingSources] and [hardcoverSource] have both been asked for and
     *   answered, or failed to: until then those sections may still appear, and nothing on the page can be counted
     *   on to stay where it is. A load that is cancelled settles nothing. It stays true through a later refresh.
     * @property holdNewBooksAvailability whether the server can keep [holdNewBooksForReview].
     * @property metadataRegionAvailability whether the server can keep [metadataRegion].
     */
    data class Ready(
        val serverName: String = "",
        val remoteUrl: String = "",
        val holdNewBooksForReview: Boolean = false,
        val pushNotificationsEnabled: Boolean = true,
        val ratingSources: List<RatingSourceStatus> = [],
        val hardcoverSource: HardcoverSourceStatus? = null,
        val hardcoverTokenSave: HardcoverTokenSave = HardcoverTokenSave.Idle,
        val isDirty: Boolean = false,
        val isSaving: Boolean = false,
        val error: AppError? = null,
        val metadataRegion: String = MetadataLocale.DEFAULT.region,
        val areSourcesSettled: Boolean = false,
        val holdNewBooksAvailability: FeatureAvailability = FeatureAvailability.Available,
        val metadataRegionAvailability: FeatureAvailability = FeatureAvailability.Available,
    ) : AdminSettingsUiState

    /** Terminal state when the initial settings load fails. */
    data class Error(
        val error: AppError,
    ) : AdminSettingsUiState
}
