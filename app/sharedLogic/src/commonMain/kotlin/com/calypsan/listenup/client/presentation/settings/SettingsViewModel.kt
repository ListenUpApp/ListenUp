package com.calypsan.listenup.client.presentation.settings

import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.Channel
import com.calypsan.listenup.client.domain.repository.PushRepository
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.api.dto.auth.Permission
import kotlinx.coroutines.flow.map
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onFailure
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.LibraryPreferences
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeWindow
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.client.presentation.savePreference
import com.calypsan.listenup.client.domain.stats.TimeZoneCatalog
import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.domain.stats.StatsTimeZone
import kotlinx.datetime.TimeZoneContext

private val logger = KotlinLogging.logger {}

private const val HARDCOVER_ROW_TIMEOUT_MS = 5_000L

/**
 * Intermediate data class for type-safe combine of local display settings.
 * Used to avoid unsafe casts when combining more than 5 flows.
 */
private data class LocalDisplaySettings(
    val themeMode: ThemeMode,
    val dynamicColorsEnabled: Boolean,
    val autoRewindEnabled: Boolean,
    val wifiOnlyDownloads: Boolean,
)

/**
 * UI state for the Settings screen.
 *
 * Settings are divided into:
 * - Synced settings: Stored on server, follow user across devices
 * - Local settings: Device-specific, stored locally only
 */
data class SettingsUiState(
    // Loading state
    val isLoading: Boolean = true,
    val isSyncing: Boolean = false,
    val syncError: String? = null,
    // Synced settings (server storage)
    val defaultPlaybackSpeed: Float = PlaybackPreferences.DEFAULT_PLAYBACK_SPEED,
    val defaultVolumeBoostDb: Float = PlaybackPreferences.DEFAULT_VOLUME_BOOST_DB,
    val defaultSkipForwardSec: Int = 30,
    val defaultSkipBackwardSec: Int = 10,
    val defaultSleepTimerMin: Int? = null,
    val bedtime: BedtimeSettings = BedtimeSettings.DEFAULT,
    // The zone listening days are counted in, and the device's own zone (what Automatic means
    // here); null only when the device reports a zone the tz database doesn't know.
    val statsTimeZone: StatsTimeZone = StatsTimeZone.Automatic,
    val deviceZone: TimeZoneEntry? = null,
    // Local settings (device storage) - populated from StateFlows
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorsEnabled: Boolean = true,
    val autoRewindEnabled: Boolean = true,
    val wifiOnlyDownloads: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    // Library display settings (local)
    val ignoreTitleArticles: Boolean = true,
    val hideSingleBookSeries: Boolean = true,
    // Server info (read-only)
    val serverUrl: String? = null,
    val serverVersion: String? = null,
    // This build (read-only). Known at construction, so never a placeholder.
    val appVersion: String = "",
)

/**
 * ViewModel for the Settings screen.
 *
 * Manages both synced settings (fetched from/pushed to server) and
 * local settings (device-specific preferences).
 *
 * Synced settings use optimistic updates: UI updates immediately,
 * server sync happens in background. Failures are logged but don't
 * revert local state.
 */
@Suppress("LongParameterList") // DI constructor: each param is a distinct domain responsibility.
class SettingsViewModel(
    private val libraryPreferences: LibraryPreferences,
    private val localPreferences: LocalPreferences,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val instanceRepository: InstanceRepository,
    private val serverConfig: ServerConfig,
    private val logoutUseCase: LogoutUseCase,
    private val pushRepository: PushRepository,
    hardcoverRepository: HardcoverRepository,
    permissionsRepository: PermissionsRepository,
    private val assistantAccess: AssistantAccessPreference,
    appVersion: String,
    private val errorBus: ErrorBus,
    private val appScope: CoroutineScope,
    private val deviceZoneId: () -> String = { TimeZoneContext.System.currentTimeZone().id },
) : ViewModel() {
    // Internal mutable state for settings that aren't reactive StateFlows
    private val testNotificationEvents = Channel<SettingsEvent>(Channel.BUFFERED)

    /**
     * One-shot outcomes the screen shows once (the test-notification result). A [Channel] per the
     * one-shot-events rule — a `StateFlow` would replay the toast on every recomposition.
     */
    val events: Flow<SettingsEvent> = testNotificationEvents.receiveAsFlow()

    /** Whether Settings offers the Categories screen: members with Curate library, and admins. */
    val canCurateLibrary: StateFlow<Boolean> =
        permissionsRepository
            .observeCan(Permission.CURATE_LIBRARY)
            .stateIn(viewModelScope, WhileSubscribedForUi, false)

    private val internalState = MutableStateFlow(SettingsUiState(appVersion = appVersion))

    /**
     * Combined UI state that merges:
     * - Internal state (synced settings, loading states)
     * - Reactive local preferences from LocalPreferences
     *
     * Uses nested combine to stay within the 5-parameter type-safe overload.
     */
    val state: StateFlow<SettingsUiState> =
        combine(
            flow = internalState,
            // Combine first group of local settings (5-param overload)
            flow2 =
                combine(
                    flow = localPreferences.themeMode,
                    flow2 = localPreferences.dynamicColorsEnabled,
                    flow3 = localPreferences.autoRewindEnabled,
                    flow4 = localPreferences.wifiOnlyDownloads,
                ) { theme, dynamicColors, autoRewind, wifiOnly ->
                    LocalDisplaySettings(
                        themeMode = theme,
                        dynamicColorsEnabled = dynamicColors,
                        autoRewindEnabled = autoRewind,
                        wifiOnlyDownloads = wifiOnly,
                    )
                },
            flow3 = localPreferences.hapticFeedbackEnabled,
            // Synced preferences from the Room-backed repository: a change made on another device
            // (or this one) lands here live, so the screen never needs a re-open to catch up.
            flow4 = userPreferencesRepository.observePreferences(),
        ) { internal, localDisplay, haptics, synced ->
            internal.copy(
                defaultPlaybackSpeed = synced.defaultPlaybackSpeed,
                defaultVolumeBoostDb = synced.defaultVolumeBoostDb,
                defaultSkipForwardSec = synced.defaultSkipForwardSec,
                defaultSkipBackwardSec = synced.defaultSkipBackwardSec,
                defaultSleepTimerMin = synced.defaultSleepTimerMin,
                bedtime = synced.bedtime,
                statsTimeZone = synced.statsTimeZone,
                deviceZone = TimeZoneCatalog.entry(deviceZoneId()),
                themeMode = localDisplay.themeMode,
                dynamicColorsEnabled = localDisplay.dynamicColorsEnabled,
                autoRewindEnabled = localDisplay.autoRewindEnabled,
                wifiOnlyDownloads = localDisplay.wifiOnlyDownloads,
                hapticFeedbackEnabled = haptics,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = SettingsUiState(appVersion = appVersion),
        )

    /**
     * The Account → Hardcover row. Null hides it: before the server's first answer, and for good on
     * a server with no Hardcover app, so nobody is offered a dead end.
     */
    val hardcoverRow: StateFlow<HardcoverRowState?> =
        hardcoverRepository
            .observeConnection()
            .map { it.toRowState() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(HARDCOVER_ROW_TIMEOUT_MS),
                initialValue = null,
            )

    /**
     * This device's "Let assistants use ListenUp" switch, shown on Android; null until the stored choice is known, so
     * the row can wait rather than show off and then flick on.
     */
    val assistantAccessEnabled: StateFlow<Boolean?> =
        assistantAccess.assistantAccessEnabled.stateIn(viewModelScope, WhileSubscribedForUi, null)

    /** Turn "Let assistants use ListenUp" on or off on this device. */
    fun setAssistantAccessEnabled(enabled: Boolean) {
        savePreference(errorBus) { assistantAccess.setAssistantAccessEnabled(enabled) }
    }

    init {
        loadSettings()
    }

    /**
     * Load all settings on initialization.
     * - Synced settings: Fetch from server, fall back to local cache
     * - Local settings: Read from secure storage
     * - Server info: Fetch from instance endpoint
     */
    private fun loadSettings() {
        viewModelScope.launch {
            // Load local settings that aren't reactive StateFlows. The synced playback fields
            // (speed/skip/sleep/shake) are sourced reactively from observePreferences() in the
            // combine above, so they are not seeded here.
            val ignoreTitleArticles = libraryPreferences.getIgnoreTitleArticles()
            val hideSingleBookSeries = libraryPreferences.getHideSingleBookSeries()

            // Load server URL from local storage
            val serverUrl = serverConfig.getServerUrl()?.value

            internalState.update { current ->
                current.copy(
                    ignoreTitleArticles = ignoreTitleArticles,
                    hideSingleBookSeries = hideSingleBookSeries,
                    serverUrl = serverUrl,
                )
            }

            // Fetch synced settings and server info from server
            fetchSyncedSettings()
            fetchServerInfo()
        }
    }

    /**
     * Fetch server instance info to get version.
     */
    private suspend fun fetchServerInfo() {
        when (val result = instanceRepository.getServerInfo()) {
            is AppResult.Success -> {
                internalState.update {
                    it.copy(serverVersion = result.data.version)
                }
            }

            is AppResult.Failure -> {
                logger.warn { "Failed to fetch server info: ${result.message}" }
            }
        }
    }

    /**
     * Refresh synced settings from the server. The repository writes the result through to its Room
     * cache, which the `observePreferences()` flow folded into [state] picks up reactively — so this
     * method only triggers the fetch and toggles the loading flags. On failure the cached values
     * already in [state] stay put (offline-first); we just clear the spinner.
     */
    private suspend fun fetchSyncedSettings() {
        internalState.update { it.copy(isSyncing = true, syncError = null) }

        when (val result = userPreferencesRepository.getPreferences()) {
            is AppResult.Success -> {
                internalState.update { it.copy(isLoading = false, isSyncing = false) }
            }

            is AppResult.Failure -> {
                logger.warn { "Failed to fetch synced settings: ${result.message}" }
                internalState.update { it.copy(isLoading = false, isSyncing = false) }
            }
        }
    }

    // region Synced Settings (server storage)

    /**
     * Set the default playback speed for new books.
     * Updates locally immediately (optimistic), syncs to server in background.
     */
    fun setDefaultPlaybackSpeed(speed: Float) {
        viewModelScope.launch {
            // The repository writes Room optimistically (driving observePreferences() → state, and the
            // player's PlaybackPreferences projection with it) then pushes to the server — so the change
            // reaches every surface instantly, from one write.
            userPreferencesRepository
                .setDefaultPlaybackSpeed(speed)
                .onFailure { logger.warn { "Failed to sync default playback speed to server: ${it.message}" } }
        }
    }

    /** Set the default volume boost for books without a custom boost. */
    fun setDefaultVolumeBoostDb(boostDb: Float) {
        viewModelScope.launch {
            userPreferencesRepository
                .setDefaultVolumeBoostDb(boostDb)
                .onFailure { logger.warn { "Failed to sync default volume boost to server: ${it.message}" } }
        }
    }

    /**
     * Set the default skip forward duration.
     * Updates locally immediately (optimistic), syncs to server in background.
     */
    fun setDefaultSkipForwardSec(seconds: Int) {
        viewModelScope.launch {
            userPreferencesRepository
                .setDefaultSkipForwardSec(seconds)
                .onFailure { logger.warn { "Failed to sync default skip-forward to server: ${it.message}" } }
        }
    }

    /**
     * Set the default skip backward duration.
     * Updates locally immediately (optimistic), syncs to server in background.
     */
    fun setDefaultSkipBackwardSec(seconds: Int) {
        viewModelScope.launch {
            userPreferencesRepository
                .setDefaultSkipBackwardSec(seconds)
                .onFailure { logger.warn { "Failed to sync default skip-backward to server: ${it.message}" } }
        }
    }

    /**
     * Set the default sleep timer duration.
     * Pass null to disable the default sleep timer.
     */
    fun setDefaultSleepTimerMin(minutes: Int?) {
        viewModelScope.launch {
            // The repository's optimistic Room write drives the UI via observePreferences().
            userPreferencesRepository
                .setDefaultSleepTimerMin(minutes)
                .onFailure { logger.warn { "Failed to sync default sleep-timer to server: ${it.message}" } }
        }
    }

    /** Bedtime on or off. The first time it goes on, its length starts from the default sleep timer if one is set. */
    fun setBedtimeEnabled(enabled: Boolean) {
        val current = state.value
        val untouched = current.bedtime.copy(enabled = false) == BedtimeSettings.DEFAULT
        val length =
            if (enabled && untouched) {
                current.defaultSleepTimerMin?.let { SleepTimerMode.Duration(it) } ?: current.bedtime.length
            } else {
                current.bedtime.length
            }
        writeBedtime(current.bedtime.copy(enabled = enabled, length = length))
    }

    /** New bedtime hours; a window that starts and ends at the same minute is ignored (the UI prevents it). */
    fun setBedtimeWindow(
        startMinute: Int,
        endMinute: Int,
    ) {
        val window = BedtimeWindow.orNull(startMinute, endMinute) ?: return
        writeBedtime(state.value.bedtime.copy(window = window))
    }

    /** New bedtime length: a duration within the custom bounds, or end of chapter. */
    fun setBedtimeLength(length: SleepTimerMode) {
        val bounded =
            (length as? SleepTimerMode.Duration)
                ?.let { duration ->
                    SleepTimerMode.Duration(
                        duration.minutes
                            .coerceIn(SleepTimerChoices.CUSTOM_MIN_MINUTES, SleepTimerChoices.CUSTOM_MAX_MINUTES),
                    )
                } ?: length
        writeBedtime(state.value.bedtime.copy(length = bounded))
    }

    private fun writeBedtime(bedtime: BedtimeSettings) {
        viewModelScope.launch {
            userPreferencesRepository
                .setBedtime(bedtime)
                .onFailure { logger.warn { "Failed to sync bedtime to server: ${it.message}" } }
        }
    }

    /**
     * Count listening days in [zone]: Automatic (the device) or a manual IANA zone. Runs on [appScope], not
     * viewModelScope: the zone list closes the moment a zone is picked, clearing its ViewModel before the
     * write has run.
     */
    fun setStatsTimeZone(zone: StatsTimeZone) {
        appScope.launch {
            userPreferencesRepository
                .setStatsTimeZone(zone)
                .onFailure { logger.warn { "Failed to sync stats time zone to server: ${it.message}" } }
        }
    }

    /**
     * The "Set automatically" switch. Off pins the device's current zone, so one tap means "where I
     * am now"; a device zone the tz database doesn't know is never written, since the server would
     * refuse it.
     */
    fun setStatsTimeZoneAutomatic(automatic: Boolean) {
        val zone = if (automatic) StatsTimeZone.Automatic else StatsTimeZone.Manual(deviceZoneId())
        if (!zone.isValid()) {
            logger.warn { "Device time zone ${deviceZoneId()} is unknown; stats time zone left unchanged" }
            return
        }
        setStatsTimeZone(zone)
    }

    // endregion

    // region Local Settings (device storage)

    /**
     * Set the theme mode (system/light/dark).
     * Device-local setting, does not sync to server.
     */
    fun setThemeMode(mode: ThemeMode) {
        savePreference(errorBus) {
            localPreferences.setThemeMode(mode)
            // StateFlow update handled by combine
        }
    }

    /**
     * Set whether to use dynamic (wallpaper-based) colors.
     * Device-local setting, does not sync to server.
     */
    fun setDynamicColorsEnabled(enabled: Boolean) {
        savePreference(errorBus) {
            localPreferences.setDynamicColorsEnabled(enabled)
        }
    }

    /**
     * Set whether to auto-rewind when resuming playback.
     * Device-local setting, does not sync to server.
     */
    fun setAutoRewindEnabled(enabled: Boolean) {
        savePreference(errorBus) {
            localPreferences.setAutoRewindEnabled(enabled)
        }
    }

    /**
     * Set whether to only download on WiFi.
     * Device-local setting, does not sync to server.
     */
    fun setWifiOnlyDownloads(enabled: Boolean) {
        savePreference(errorBus) {
            localPreferences.setWifiOnlyDownloads(enabled)
        }
    }

    /**
     * Set whether haptic feedback is enabled.
     * Device-local setting, does not sync to server.
     */
    fun setHapticFeedbackEnabled(enabled: Boolean) {
        savePreference(errorBus) {
            localPreferences.setHapticFeedbackEnabled(enabled)
        }
    }

    /**
     * Set whether to ignore leading articles when sorting titles.
     * Device-local setting for display preference.
     */
    fun setIgnoreTitleArticles(ignore: Boolean) {
        savePreference(errorBus) {
            libraryPreferences.setIgnoreTitleArticles(ignore)
            internalState.update { it.copy(ignoreTitleArticles = ignore) }
        }
    }

    /**
     * Set whether to hide series with only one book.
     * Device-local setting for display preference.
     */
    fun setHideSingleBookSeries(hide: Boolean) {
        savePreference(errorBus) {
            libraryPreferences.setHideSingleBookSeries(hide)
            internalState.update { it.copy(hideSingleBookSeries = hide) }
        }
    }

    // endregion

    // region Account Actions

    /**
     * Sign out the current user.
     *
     * Delegates to [LogoutUseCase], which revokes the session server-side (best-effort)
     * before tearing down local state — stopping real-time sync first so the engine
     * can't reconnect against the now-unauthenticated endpoint, dropping every cached
     * principal-bound RPC proxy, and clearing playback, tokens and cached users.
     *
     * A local-only teardown would leave the refresh token valid server-side and the
     * device listed under Devices, so "Sign Out" would not mean signed out.
     */
    fun signOut() {
        viewModelScope.launch {
            try {
                logoutUseCase()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error(e) { "Sign-out did not finish" }
                errorBus.emit(ErrorMapper.map(e))
            }
        }
    }

    // endregion

    /**
     * Asks the server to push a notification back to this device — the end-to-end proof.
     *
     * Every other push in the app is a side effect of something else happening, so until this
     * existed there was no way to tell a broken relay, a stale token, a disabled server toggle and
     * a revoked OS permission apart: each one simply meant "no notification ever arrived". The
     * contract has described this button since push landed (`PushPayload.TestNotification` — "sent
     * by the Settings test button") and no platform ever had one.
     *
     * Reports only that the send was ACCEPTED. Whether a notification actually appears depends on
     * the relay, the OS and the permission — which is the whole point: the user compares "sent" on
     * screen with what their notification shade does, and the gap between them is the diagnosis.
     */
    fun sendTestNotification() {
        viewModelScope.launch {
            val event =
                when (val result = pushRepository.sendTestNotification()) {
                    is AppResult.Success -> {
                        SettingsEvent.TestNotificationSent
                    }

                    is AppResult.Failure -> {
                        errorBus.emit(result.error)
                        SettingsEvent.TestNotificationFailed(result.error)
                    }
                }
            testNotificationEvents.send(event)
        }
    }
}

/** One-shot outcomes from the Settings screen. */
sealed interface SettingsEvent {
    /** The server accepted the test push. Whether it ARRIVES is what the user is checking. */
    data object TestNotificationSent : SettingsEvent

    /** The server refused it — push disabled, no token registered, or the relay is unreachable. */
    data class TestNotificationFailed(
        val error: AppError,
    ) : SettingsEvent
}

/** The Settings → Account → Hardcover row, when it shows (a null row state hides it). */
sealed interface HardcoverRowState {
    /** Not connected: the row invites connecting. */
    data object NotConnected : HardcoverRowState

    /** Connected as [username]. */
    data class Connected(
        val username: String,
    ) : HardcoverRowState

    /** The connection is broken and needs a reconnect. */
    data object NeedsAttention : HardcoverRowState

    /** A sign-in is waiting for the user to approve it on Hardcover. */
    data object Connecting : HardcoverRowState
}

private fun HardcoverConnection.toRowState(): HardcoverRowState? =
    when (this) {
        HardcoverConnection.NotOffered -> null
        is HardcoverConnection.NotConnected -> HardcoverRowState.NotConnected
        is HardcoverConnection.Linking -> HardcoverRowState.Connecting
        is HardcoverConnection.Connected -> HardcoverRowState.Connected(hardcoverUsername)
        is HardcoverConnection.Broken -> HardcoverRowState.NeedsAttention
    }
