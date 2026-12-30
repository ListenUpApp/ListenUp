package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.awaitsStoredSignIn
import com.calypsan.listenup.client.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

// region Segregated Interfaces (ISP)

/**
 * Persistence record for a registration awaiting admin approval.
 *
 * `userId` keys the server-side approval-status watch (RPC stream);
 * `email` is shown on the pending-approval screen. No credentials are kept —
 * once approved the user retries `login()` normally.
 */
data class PendingRegistration(
    val userId: String,
    val email: String,
)

/**
 * Contract for authentication and session management.
 *
 * Used by components that need to manage auth tokens, session state,
 * or observe authentication changes (ApiClientFactory, navigation, token providers).
 */
interface AuthSession {
    /** Reactive authentication state. */
    val authState: StateFlow<AuthState>

    /**
     * Monotonic auth epoch (C8). Captured at the start of a token refresh and passed back to
     * [saveAuthTokens] as `ifEpoch`; a logout ([clearAuthTokens] / [clearSessionCredentials]) bumps
     * it, so an in-flight refresh completing AFTER logout can't resurrect the session.
     */
    suspend fun currentAuthEpoch(): Long

    /**
     * Save authentication tokens after successful login or token refresh.
     *
     * [ifEpoch] is the epoch captured by the refresh path via [currentAuthEpoch] at its start. When
     * non-null and no longer current (a logout intervened), the save is a no-op — this is the guard
     * that stops a late refresh from resurrecting a signed-out session (C8). Login/register/setup pass
     * null (unconditional). Writes land refresh → session → user → access so the access token — the
     * readiness signal a concurrent reader keys on — is never paired with a stale refresh token (C9).
     */
    suspend fun saveAuthTokens(
        access: AccessToken,
        refresh: RefreshToken,
        sessionId: String,
        userId: String,
        ifEpoch: Long? = null,
    )

    suspend fun getAccessToken(): AccessToken?

    /**
     * The stored refresh token, or null when none is stored.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when one is stored but
     *   can't be read right now — a retryable condition, never a reason to end the session.
     */
    suspend fun getRefreshToken(): RefreshToken?

    suspend fun getSessionId(): String?

    suspend fun getUserId(): String?

    /** Update only the access token (used during automatic token refresh). */
    suspend fun updateAccessToken(token: AccessToken)

    /** Clear authentication tokens (soft logout). */
    suspend fun clearAuthTokens()

    /**
     * Soft-expire the session: drop access token, refresh token, and session id but KEEP the
     * persisted user id, landing in [AuthState.SessionLapsed]. Used when the same server rejected
     * our credentials (expiry / dead refresh token) — the cached library's provenance is intact,
     * so the user must never be walled. Falls back to [clearAuthTokens] when no user id is
     * persisted; one that can't be read right now is kept, not taken for none. Contrast with
     * [clearAuthTokens], the full wipe for deliberate sign-out, account deletion, and
     * server-instance change.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when a token can't be deleted right now. The
     *   session has ended all the same; calling again finishes the deleting.
     */
    suspend fun clearSessionCredentials()

    /** Check if user has stored authentication tokens. */
    suspend fun isAuthenticated(): Boolean

    /**
     * Decides [authState] from what this device has stored, asking the server only when nobody is signed in here.
     *
     * Leaves the state as it was when storage holds a sign-in it can't read right now: that is neither signed in nor
     * signed out, and nothing stored is touched. At launch the state is then still [AuthState.Initializing].
     *
     * A state still waiting for the stored sign-in ([awaitsStoredSignIn]) gives way to whatever else lands while it is
     * being read; any other state was decided before, so this is a deliberate change and what storage holds applies.
     */
    suspend fun initializeAuthState()

    /**
     * Shows a listener looking at the app somewhere to go when the stored sign-in can't be read: asks the server as
     * [checkServerStatus] does, and lands on an [AuthState.NeedsLogin] that remembers why. Does nothing once the state
     * is past [AuthState.Initializing].
     */
    suspend fun fallBackToSignIn()

    /**
     * Check server status to determine if setup is required. The result is also published as the
     * current auth state, so a caller that only needs the state refreshed may drop it.
     *
     * Once begun the check outlives its caller, and only the newest one's answer counts.
     */
    @IgnorableReturnValue
    suspend fun checkServerStatus(): AuthState

    /**
     * Asks a server found without an administrator whether it has one by now. The state stays [AuthState.NeedsSetup]
     * meanwhile, and after an answer that says the same or can't be had, so a form begun on that screen survives. Does
     * nothing in any other state.
     */
    suspend fun askAgainIfNotSetUp()

    /**
     * Refresh the open registration status from the server.
     * Updates the NeedsLogin state with the latest value without showing loading state.
     * Call this when entering the login screen to ensure the "Create Account" link is shown.
     */
    suspend fun refreshOpenRegistration()

    /**
     * Persist that this device has a registration awaiting admin approval.
     *
     * `userId` keys the server-side approval-status watch (RPC stream);
     * `email` is shown on the pending-approval screen. No credentials are
     * stored — once approved, the user logs in normally.
     */
    suspend fun savePendingRegistration(
        userId: String,
        email: String,
    )

    /**
     * Get the pending registration on this device, or null when none is in flight.
     */
    suspend fun getPendingRegistration(): PendingRegistration?

    /**
     * Clear pending registration state.
     * Called after the user logs in, cancels, or is denied.
     */
    suspend fun clearPendingRegistration()
}

/**
 * Contract for server URL configuration.
 *
 * Used by components that need to know the server URL
 * (sync clients, DownloadWorker, ImageApi, API clients).
 */
interface ServerConfig {
    /**
     * Reactive change-signal for the active URL. Emits the current [getActiveUrl] value
     * after every URL mutation. The authoritative read is still [getActiveUrl]; observers
     * use this only to react to changes (e.g. invalidating cached connections).
     */
    val activeUrl: StateFlow<ServerUrl?>

    /**
     * Stores the server's address and re-derives the sign-in for it; a change of host clears the old one's credentials.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when secure storage is out.
     */
    suspend fun setServerUrl(url: ServerUrl)

    suspend fun getServerUrl(): ServerUrl?

    suspend fun hasServerConfigured(): Boolean

    /** Set the remote URL learned from instance API or mDNS discovery. */
    suspend fun setRemoteUrl(url: String?)

    /** Get the stored remote URL. */
    suspend fun getRemoteUrl(): ServerUrl?

    /**
     * Get the currently active URL for API requests.
     * Defaults to localUrl, falls back to remoteUrl on network failure.
     */
    suspend fun getActiveUrl(): ServerUrl?

    /**
     * Switch the active URL (called on network failure to try the other URL).
     * Returns the new active URL, or null if no fallback is available.
     */
    suspend fun switchToFallbackUrl(): ServerUrl?

    /**
     * Set the active URL explicitly (e.g. after a reachability probe picks the live address).
     * Persists it and publishes [activeUrl]. Pass the resolved local or remote URL.
     */
    suspend fun setActiveUrl(url: ServerUrl)

    /** Persist the stable mDNS instance id of the connected server (null clears it). Used to follow LAN IP changes. */
    suspend fun setConnectedServerId(id: String?)

    /**
     * The stable mDNS instance id of the connected server, or null if none/manual.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException as [getLibraryServerId] does.
     */
    suspend fun getConnectedServerId(): String?

    /**
     * The instance id of the server the LOCAL LIBRARY came from — its provenance, kept apart from
     * [getConnectedServerId]. Change Server forgets the connection (IP-follow must not relocate a
     * disconnected app back to the old server) but the library on the device still belongs to that
     * server; adopting a different one must know to start clean. Null before the first adoption on
     * an install that predates this record.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when it is recorded but can't be
     *   read right now. Taken for "none", the next server would inherit the old one's library.
     */
    suspend fun getLibraryServerId(): String?

    /** Records which server the local library now belongs to. */
    suspend fun setLibraryServerId(id: String)

    /** Refresh only the stored local (LAN) URL and publish [activeUrl] — no auth side effects. Used by IP-follow. */
    suspend fun updateLocalUrl(url: ServerUrl)

    /** Forgets every address of the current server and nothing else. Only deletes, so an unreadable store can't stop it. */
    suspend fun forgetServerAddress()

    /**
     * Disconnect from current server (clears URL and auth data).
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when the server the local library came
     *   from can't be read or recorded right now. Nothing has been forgotten then.
     */
    suspend fun disconnectFromServer()
}

/**
 * Contract for library identity and sync verification.
 *
 * Used by SyncManager to detect when the server's library has changed
 * (e.g., server reinstalled, database wiped) and trigger appropriate
 * resync flows.
 */
internal interface LibrarySync {
    /**
     * Get the library ID this client is currently synced with.
     * Returns null if this is the first sync (no library connected yet).
     */
    suspend fun getConnectedLibraryId(): String?

    /**
     * Store the library ID after successful sync verification.
     * This becomes the reference point for future mismatch detection.
     */
    suspend fun setConnectedLibraryId(libraryId: String)

    /**
     * Clear the connected library ID.
     * Called when switching servers or after detecting a mismatch.
     */
    suspend fun clearConnectedLibraryId()
}

/**
 * Contract for library display and sort preferences.
 *
 * Used by LibraryViewModel and SettingsViewModel for managing
 * how books, series, and contributors are displayed and sorted.
 */
interface LibraryPreferences {
    // Sort state per tab
    suspend fun getBooksSortState(): String?

    suspend fun setBooksSortState(persistenceKey: String)

    suspend fun getSeriesSortState(): String?

    suspend fun setSeriesSortState(persistenceKey: String)

    suspend fun getAuthorsSortState(): String?

    suspend fun setAuthorsSortState(persistenceKey: String)

    suspend fun getNarratorsSortState(): String?

    suspend fun setNarratorsSortState(persistenceKey: String)

    // Display options
    suspend fun getIgnoreTitleArticles(): Boolean

    suspend fun setIgnoreTitleArticles(ignore: Boolean)

    suspend fun getHideSingleBookSeries(): Boolean

    suspend fun setHideSingleBookSeries(hide: Boolean)
}

/**
 * The player's read-only view of the user's server-synced playback defaults.
 *
 * These are the values a book falls back to when it carries no per-book override — the same
 * values the Settings screen shows, read from the same store ([UserPreferencesRepository],
 * backed by Room). There is no device-local copy: a second store meant the player could
 * disagree with Settings whenever the two drifted (an app-storage wipe, an offline session),
 * and playing a 2x book at 1x is exactly that drift made audible.
 *
 * Reads never touch the network — the Room cache answers, and an uncached account degrades to
 * the stock constants below rather than blocking or failing. Writes belong to
 * [UserPreferencesRepository], which owns the optimistic-cache + outbox path.
 */
interface PlaybackPreferences {
    companion object {
        /** Default playback speed for new books (1.0x = normal speed). */
        const val DEFAULT_PLAYBACK_SPEED = 1.0f

        /** Default volume boost for books without a custom boost, in decibels (0 means no boost). */
        const val DEFAULT_VOLUME_BOOST_DB = 0.0f

        /** Default skip-forward interval in seconds. */
        const val DEFAULT_SKIP_FORWARD_SEC = 30

        /** Default skip-backward interval in seconds. */
        const val DEFAULT_SKIP_BACKWARD_SEC = 10
    }

    /**
     * Reactively observe the default playback speed.
     *
     * Emits the currently synced value on first collect, then re-emits whenever it changes —
     * a Settings edit on this device or a cross-device change landing through sync. Use this in
     * ViewModels' combine chains so the now-playing surface follows without manual coordination.
     */
    fun observeDefaultPlaybackSpeed(): Flow<Float>

    /**
     * Get the default playback speed a book with no per-book override plays at.
     * @return Playback speed multiplier (e.g., 1.0, 1.25, 1.5). [DEFAULT_PLAYBACK_SPEED] when
     *   nothing is cached for the signed-in user.
     */
    suspend fun getDefaultPlaybackSpeed(): Float

    /**
     * Reactively observe the default volume boost.
     *
     * Emits the currently synced value on first collect, then re-emits on every change.
     */
    fun observeDefaultVolumeBoostDb(): Flow<Float>

    /**
     * Get the default volume boost for books with no per-book override.
     * @return Volume boost in decibels. [DEFAULT_VOLUME_BOOST_DB] when nothing is cached.
     */
    suspend fun getDefaultVolumeBoostDb(): Float

    /**
     * Reactively observe the default skip-forward interval (seconds).
     *
     * Emits the currently synced value on first collect, then re-emits on every change.
     */
    fun observeDefaultSkipForwardSec(): Flow<Int>

    /**
     * Reactively observe the default skip-backward interval (seconds).
     *
     * Emits the currently synced value on first collect, then re-emits on every change.
     */
    fun observeDefaultSkipBackwardSec(): Flow<Int>

    /** Get the default skip-forward interval in seconds. [DEFAULT_SKIP_FORWARD_SEC] when uncached. */
    suspend fun getDefaultSkipForwardSec(): Int

    /** Get the default skip-backward interval in seconds. [DEFAULT_SKIP_BACKWARD_SEC] when uncached. */
    suspend fun getDefaultSkipBackwardSec(): Int

    /**
     * Reactively observe the default sleep timer, in minutes; `null` means Off. The sleep sheet starts from it.
     *
     * Emits the currently synced value on first collect, then re-emits on every change.
     */
    fun observeDefaultSleepTimerMin(): Flow<Int?>
}

/**
 * Contract for local device preferences.
 *
 * These settings do NOT sync to the server - they're device-specific.
 * Examples: theme, dynamic colors, haptics, download behavior.
 */
interface LocalPreferences {
    // Appearance

    /** Reactive theme mode preference. */
    val themeMode: StateFlow<ThemeMode>

    /** Reactive dynamic colors preference (Material You). */
    val dynamicColorsEnabled: StateFlow<Boolean>

    /** Set the theme mode (system/light/dark). */
    suspend fun setThemeMode(mode: ThemeMode)

    /** Set whether to use dynamic (wallpaper-based) colors. Android 12+ only. */
    suspend fun setDynamicColorsEnabled(enabled: Boolean)

    // Playback (local settings)

    /** Reactive auto-rewind preference. */
    val autoRewindEnabled: StateFlow<Boolean>

    /** Set whether to auto-rewind when resuming playback. */
    suspend fun setAutoRewindEnabled(enabled: Boolean)

    // Downloads

    /** Reactive WiFi-only downloads preference. */
    val wifiOnlyDownloads: StateFlow<Boolean>

    /** Set whether to only download on WiFi. */
    suspend fun setWifiOnlyDownloads(enabled: Boolean)

    // Controls

    /** Reactive haptic feedback preference. */
    val hapticFeedbackEnabled: StateFlow<Boolean>

    /** Set whether to enable haptic feedback on controls. */
    suspend fun setHapticFeedbackEnabled(enabled: Boolean)

    // Connection health (peer version + outdated-hint dismissal)

    /** The peer server's version observed on a response header / ServerInfo (null until first contact). */
    val peerServerVersion: StateFlow<String?>

    /** The peer server's API contract version observed alongside [peerServerVersion]. */
    val peerServerApi: StateFlow<String?>

    /** The (clientVersion, serverVersion) pair the user dismissed the Outdated hint for, if any. */
    val outdatedDismissedFor: StateFlow<Pair<String, String>?>

    /** Persist the peer server's version + API contract version. */
    suspend fun setPeerServerVersion(
        version: String,
        api: String,
    )

    /** Persist (or clear, when null) the dismissed (clientVersion, serverVersion) pair. */
    suspend fun setOutdatedDismissedFor(pair: Pair<String, String>?)

    /**
     * Initialize local preferences from storage. Call on app startup. While secure storage is out this suspends, the
     * defaults standing, until the sign-in is decided, and reads them then.
     */
    suspend fun initializeLocalPreferences()
}

// endregion
