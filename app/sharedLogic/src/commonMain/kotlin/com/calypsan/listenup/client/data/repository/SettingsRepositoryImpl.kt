package com.calypsan.listenup.client.data.repository

import io.github.oshai.kotlinlogging.KotlinLogging
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.client.data.connection.ServerAbilities
import com.calypsan.listenup.client.data.connection.ServerAbilitiesStore
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.client.domain.repository.AuthSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import com.calypsan.listenup.client.domain.model.isDecided
import com.calypsan.listenup.client.domain.model.signedInUserId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlin.time.TimeSource
import kotlinx.serialization.SerializationException

private val logger = KotlinLogging.logger {}

/** Where the server's address is stored; [AuthSessionStore] reads it too, to tell "none" from "unreadable". */
internal const val KEY_SERVER_URL = "server_url"

/**
 * Single source of truth for everything *non-auth* in app configuration:
 * server URL plumbing (local/remote/active), library identity, library display
 * preferences, and device-local UI preferences. Playback defaults are NOT here —
 * they are server-synced and live in
 * [com.calypsan.listenup.client.domain.repository.UserPreferencesRepository]. The authentication
 * slice (tokens, AuthState flow, pending-registration) lives in
 * `AuthSessionStore` — Settings calls into it for the cross-system seams
 * (set/clear server URL must update auth state).
 *
 * `authSession` is injected as `Lazy<AuthSession>` to break the
 * construction-time cycle: `SettingsRepositoryImpl` → `AuthSession` →
 * `AuthSessionStore(serverConfig)` → `ServerConfig` → `SettingsRepositoryImpl`.
 * `authSession` is only dereferenced inside suspend methods, never at
 * construction or in `init`, so the lazy wrapper is safe.
 *
 * All sensitive values are stored via `SecureStorage` (encrypted at rest).
 *
 * `allowsFallback` is asked before the active URL moves to the other of the local/remote addresses.
 * It is a function rather than an `InstanceRepository` because the instance repository reads this
 * class's storage, and a direct dependency would close that cycle.
 */
internal class SettingsRepositoryImpl(
    private val secureStorage: SecureStorage,
    authSession: Lazy<AuthSession>,
    private val allowsFallback: suspend (candidateUrl: String, currentUrl: String?) -> Boolean,
) : com.calypsan.listenup.client.domain.repository.ServerConfig,
    com.calypsan.listenup.client.domain.repository.LibrarySync,
    com.calypsan.listenup.client.domain.repository.LibraryPreferences,
    com.calypsan.listenup.client.domain.repository.LocalPreferences,
    com.calypsan.listenup.client.domain.repository.LoadedBookStore,
    com.calypsan.listenup.client.domain.repository.AssistantAccessPreference,
    ServerAbilitiesStore {
    // Deferred to first suspend-method use; never read at construction time.
    private val authSession by authSession

    // Reactive change-signal for the active URL; authoritative read remains getActiveUrl().
    override val activeUrl: StateFlow<ServerUrl?>
        field = MutableStateFlow<ServerUrl?>(null)

    // Local preferences StateFlows (device-specific, NOT synced)
    override val themeMode: StateFlow<ThemeMode>
        field = MutableStateFlow(ThemeMode.SYSTEM)

    override val dynamicColorsEnabled: StateFlow<Boolean>
        field = MutableStateFlow(true)

    override val autoRewindEnabled: StateFlow<Boolean>
        field = MutableStateFlow(true)

    override val wifiOnlyDownloads: StateFlow<Boolean>
        field = MutableStateFlow(true)

    override val hapticFeedbackEnabled: StateFlow<Boolean>
        field = MutableStateFlow(true)

    override val peerServerVersion: StateFlow<String?>
        field = MutableStateFlow(null)

    override val peerServerApi: StateFlow<String?>
        field = MutableStateFlow(null)

    override val serverAbilities: StateFlow<ServerAbilities?>
        field = MutableStateFlow(null)

    override val outdatedDismissedFor: StateFlow<Pair<String, String>?>
        field = MutableStateFlow(null)

    companion object {
        private const val KEY_REMOTE_URL = "server_remote_url"
        private const val KEY_ACTIVE_URL = "active_url"

        // Library identity (for detecting server reinstalls/resets)
        private const val KEY_CONNECTED_LIBRARY_ID = "connected_library_id"

        // Stable mDNS instance id of the connected server (for LAN IP-follow)
        private const val KEY_CONNECTED_SERVER_ID = "connected_server_id"

        // Not cleared by disconnectFromServer: it records where the local library came from.
        private const val KEY_LIBRARY_SERVER_ID = "library_server_id"

        // Library sort preferences (per-tab)
        private const val KEY_SORT_BOOKS = "sort_books"
        private const val KEY_SORT_SERIES = "sort_series"
        private const val KEY_SORT_AUTHORS = "sort_authors"
        private const val KEY_SORT_NARRATORS = "sort_narrators"

        // Title sort article handling
        private const val KEY_IGNORE_TITLE_ARTICLES = "ignore_title_articles"

        // Series display preferences
        private const val KEY_HIDE_SINGLE_BOOK_SERIES = "hide_single_book_series"

        // Local preferences (device-specific, NOT synced)
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLORS = "dynamic_colors"
        private const val KEY_AUTO_REWIND = "auto_rewind"
        private const val KEY_WIFI_ONLY_DOWNLOADS = "wifi_only_downloads"
        private const val KEY_HAPTIC_FEEDBACK = "haptic_feedback"
        private const val KEY_ASSISTANT_ACCESS_OWNER = "assistant_access_owner"
        private const val KEY_LOADED_BOOK = "loaded_book_id"
        private const val KEY_LOADED_BOOK_MIGRATED = "loaded_book_migrated"

        // Connection health (peer version + outdated-hint dismissal)
        private const val KEY_PEER_SERVER_VERSION = "peer_server_version"
        private const val KEY_PEER_SERVER_API = "peer_server_api"
        private const val KEY_SERVER_ABILITIES = "server_abilities"
        private const val KEY_OUTDATED_DISMISSED = "outdated_dismissed"
    }

    // The loaded book (device-local, NOT synced)

    override suspend fun readLoadedBookId(): String? = secureStorage.read(KEY_LOADED_BOOK)

    override suspend fun saveLoadedBookId(bookId: String?) {
        if (bookId == null) secureStorage.delete(KEY_LOADED_BOOK) else secureStorage.save(KEY_LOADED_BOOK, bookId)
    }

    override suspend fun readLoadedBookMigrated(): Boolean =
        secureStorage.read(KEY_LOADED_BOOK_MIGRATED)?.toBooleanStrictOrNull() == true

    override suspend fun saveLoadedBookMigrated() {
        secureStorage.save(KEY_LOADED_BOOK_MIGRATED, true.toString())
    }

    // Server configuration

    /** Recompute and publish the active URL after a mutation. Authoritative source is [getActiveUrl]. */
    private suspend fun publishActiveUrl() {
        activeUrl.value = getActiveUrl()
    }

    /**
     * Persist a new server URL and refresh the auth state to match.
     *
     * A change of HOST is a change of identity: the tokens on this device were issued by the old
     * server and mean nothing to the new one, yet the HTTP client rewrites every request's host from
     * the persisted URL and attaches those tokens regardless — so keeping them would send live
     * credentials to an address the user has just moved to. They are therefore wiped first, along
     * with the connected-instance id and the active/remote URLs that were paired with the old host
     * (a stale pairing would let the fallback path bounce between two unrelated servers). Same-host
     * writes (a port change, an http→https upgrade, an IP-follow re-resolve) keep the session:
     * that is the offline-first behaviour the old comment described, and it is preserved.
     *
     * The address being replaced is read as a credential is: one that can't be read right now throws, rather than
     * passing for "no server yet" and letting the old one's tokens follow the listener to the new one.
     *
     * This mirrors what [com.calypsan.listenup.client.data.connection.ReconnectionSupervisor] already
     * does when it observes a changed server instance id.
     */
    override suspend fun setServerUrl(url: ServerUrl) {
        val startMark = TimeSource.Monotonic.markNow()
        val previous = secureStorage.readCredential(KEY_SERVER_URL)
        val hostChanged = previous != null && previous.hostOfUrl() != url.value.hostOfUrl()
        if (hostChanged) {
            logger.info { "setServerUrl: host changed; clearing credentials and stale URL pairing" }
            authSession.clearAuthTokens()
            forgetConnectedServer()
            secureStorage.delete(KEY_ACTIVE_URL)
            secureStorage.delete(KEY_REMOTE_URL)
            // So a new address that can't be stored leaves no address, rather than the old server's.
            secureStorage.delete(KEY_SERVER_URL)
        }
        secureStorage.save(KEY_SERVER_URL, url.value)
        logger.info { "setServerUrl: URL saved (${startMark.elapsedNow()})" }

        try {
            if (authSession.isAuthenticated()) {
                authSession.initializeAuthState()
                logger.info { "setServerUrl: Derived auth state (${startMark.elapsedNow()})" }
            } else {
                logger.info { "setServerUrl: Calling checkServerStatus (${startMark.elapsedNow()})" }
                authSession.checkServerStatus()
                logger.info { "setServerUrl: checkServerStatus completed (${startMark.elapsedNow()})" }
            }
        } finally {
            // The URL is saved whatever becomes of the caller (an invite dismissed mid-check), so whoever holds a
            // connection to the old server still has to hear of it.
            withContext(NonCancellable) { publishActiveUrl() }
        }
    }

    override suspend fun getServerUrl(): ServerUrl? = secureStorage.read(KEY_SERVER_URL)?.let { ServerUrl(it) }

    override suspend fun setRemoteUrl(url: String?) {
        if (url != null) {
            secureStorage.save(KEY_REMOTE_URL, url)
        } else {
            secureStorage.delete(KEY_REMOTE_URL)
        }
        publishActiveUrl()
    }

    /**
     * Unlike [getActiveUrl]'s and [getServerUrl]'s values, which the app only writes after validating them,
     * the remote URL arrives from the server's settings; a malformed stored value reads as none.
     */
    override suspend fun getRemoteUrl(): ServerUrl? =
        secureStorage.read(KEY_REMOTE_URL)?.let { stored ->
            try {
                ServerUrl(stored)
            } catch (_: IllegalArgumentException) {
                logger.warn { "Stored $KEY_REMOTE_URL is not a valid http(s) URL; treating it as unset" }
                null
            }
        }

    override suspend fun getActiveUrl(): ServerUrl? {
        val activeUrl = secureStorage.read(KEY_ACTIVE_URL)
        if (activeUrl != null) return ServerUrl(activeUrl)
        return getServerUrl() ?: getRemoteUrl()
    }

    override suspend fun switchToFallbackUrl(): ServerUrl? {
        val currentActive = secureStorage.read(KEY_ACTIVE_URL) ?: secureStorage.read(KEY_SERVER_URL)
        val localUrl = secureStorage.read(KEY_SERVER_URL)
        val remoteUrl = secureStorage.read(KEY_REMOTE_URL)

        val fallback =
            when (currentActive) {
                localUrl -> remoteUrl
                remoteUrl -> localUrl
                else -> remoteUrl ?: localUrl
            } ?: return null

        if (!allowsFallback(fallback, currentActive)) {
            logger.info { "Fallback address did not identify as this server; staying on the current one" }
            return null
        }

        secureStorage.save(KEY_ACTIVE_URL, fallback)
        logger.info { "Switched active URL to: $fallback" }
        publishActiveUrl()
        return ServerUrl(fallback)
    }

    override suspend fun setActiveUrl(url: ServerUrl) {
        secureStorage.save(KEY_ACTIVE_URL, url.value)
        publishActiveUrl()
    }

    override suspend fun setConnectedServerId(id: String?) {
        if (id != null) {
            secureStorage.save(KEY_CONNECTED_SERVER_ID, id)
            if (serverAbilities.value?.instanceId != id) forgetServerAbilities()
        } else {
            forgetConnectedServer()
        }
    }

    private suspend fun forgetConnectedServer() {
        secureStorage.delete(KEY_CONNECTED_SERVER_ID)
        forgetServerAbilities()
    }

    private suspend fun forgetServerAbilities() {
        serverAbilities.value = null
        secureStorage.delete(KEY_SERVER_ABILITIES)
    }

    override suspend fun setServerAbilities(abilities: ServerAbilities) {
        val connectedId = getConnectedServerId()
        if (connectedId != null && connectedId != abilities.instanceId) return
        serverAbilities.value = abilities
        secureStorage.save(
            KEY_SERVER_ABILITIES,
            contractJson.encodeToString(ServerAbilities.serializer(), abilities),
        )
    }

    override suspend fun getConnectedServerId(): String? = secureStorage.readCredential(KEY_CONNECTED_SERVER_ID)

    override suspend fun getLibraryServerId(): String? = secureStorage.readCredential(KEY_LIBRARY_SERVER_ID)

    override suspend fun setLibraryServerId(id: String) {
        secureStorage.save(KEY_LIBRARY_SERVER_ID, id)
    }

    override suspend fun updateLocalUrl(url: ServerUrl) {
        secureStorage.save(KEY_SERVER_URL, url.value)
        publishActiveUrl()
    }

    override suspend fun forgetServerAddress() {
        secureStorage.delete(KEY_SERVER_URL)
        secureStorage.delete(KEY_REMOTE_URL)
        secureStorage.delete(KEY_ACTIVE_URL)
        activeUrl.value = null
    }

    override suspend fun hasServerConfigured(): Boolean = getServerUrl() != null

    /**
     * Explicit user-driven server disconnect. Drops auth + URL plumbing +
     * library identity, leaves device-local preferences alone, and lands us
     * back on the server-selection screen. Network errors should *not* call
     * this — they let the user retry or work offline.
     */
    override suspend fun disconnectFromServer() =
        // Forgetting the sign-in already takes the screen that asked for this away, and its coroutine with it.
        withContext(NonCancellable) {
            // The connection is forgotten below, but the library on the device still came from that
            // server. An install from before the origin was recorded has only the connection to say so
            // — keep it as the library's origin first, or the next server can't tell it is different.
            // An id that can't be read is not "none", so that stops the disconnect before it forgets anything.
            if (getLibraryServerId() == null) getConnectedServerId()?.let { setLibraryServerId(it) }
            authSession.clearAuthTokens()
            authSession.clearPendingRegistration()
            forgetServerAddress()
            secureStorage.delete(KEY_CONNECTED_LIBRARY_ID)
            forgetConnectedServer()
            authSession.initializeAuthState()
        }

    // Library sync identity

    override suspend fun getConnectedLibraryId(): String? = secureStorage.read(KEY_CONNECTED_LIBRARY_ID)

    override suspend fun setConnectedLibraryId(libraryId: String) {
        secureStorage.save(KEY_CONNECTED_LIBRARY_ID, libraryId)
    }

    override suspend fun clearConnectedLibraryId() {
        secureStorage.delete(KEY_CONNECTED_LIBRARY_ID)
    }

    // Library sort preferences (stored as "category:direction", e.g. "title:ascending")

    override suspend fun getBooksSortState(): String? = secureStorage.read(KEY_SORT_BOOKS)

    override suspend fun setBooksSortState(persistenceKey: String) {
        secureStorage.save(KEY_SORT_BOOKS, persistenceKey)
    }

    override suspend fun getSeriesSortState(): String? = secureStorage.read(KEY_SORT_SERIES)

    override suspend fun setSeriesSortState(persistenceKey: String) {
        secureStorage.save(KEY_SORT_SERIES, persistenceKey)
    }

    override suspend fun getAuthorsSortState(): String? = secureStorage.read(KEY_SORT_AUTHORS)

    override suspend fun setAuthorsSortState(persistenceKey: String) {
        secureStorage.save(KEY_SORT_AUTHORS, persistenceKey)
    }

    override suspend fun getNarratorsSortState(): String? = secureStorage.read(KEY_SORT_NARRATORS)

    override suspend fun setNarratorsSortState(persistenceKey: String) {
        secureStorage.save(KEY_SORT_NARRATORS, persistenceKey)
    }

    // Title sort article handling

    override suspend fun getIgnoreTitleArticles(): Boolean =
        secureStorage.read(KEY_IGNORE_TITLE_ARTICLES)?.toBooleanStrictOrNull() != false

    override suspend fun setIgnoreTitleArticles(ignore: Boolean) {
        secureStorage.save(KEY_IGNORE_TITLE_ARTICLES, ignore.toString())
    }

    // Series display preferences

    override suspend fun getHideSingleBookSeries(): Boolean =
        secureStorage.read(KEY_HIDE_SINGLE_BOOK_SERIES)?.toBooleanStrictOrNull() != false

    override suspend fun setHideSingleBookSeries(hide: Boolean) {
        secureStorage.save(KEY_HIDE_SINGLE_BOOK_SERIES, hide.toString())
    }

    // Local preferences (device-specific, NOT synced)

    /**
     * Storage that is out at launch leaves the defaults standing in for the listener's choices, so they are read again
     * once the sign-in is decided: it is held back by the same outage and tried until that ends.
     */
    override suspend fun initializeLocalPreferences() {
        if (localPreferencesWereRead()) return
        val _ = authSession.authState.first { it.isDecided }
        // Still unreadable, the defaults stand until the next start.
        val _ = localPreferencesWereRead()
    }

    private suspend fun localPreferencesWereRead(): Boolean =
        try {
            readLocalPreferences()
            true
        } catch (e: SecureStorageUnavailableException) {
            logger.warn { "'${e.key}' can't be read yet, so the preferences after it keep their defaults" }
            false
        }

    /** @throws SecureStorageUnavailableException when something stored can't be read right now. */
    private suspend fun readLocalPreferences() {
        // getActiveUrl folds an address it can't read into null, so ask for it by its own name first.
        val _ = secureStorage.readCredential(KEY_SERVER_URL)
        // Seed the reactive activeUrl projection from the authoritative store (getActiveUrl) so it is
        // not a lossy `null` at startup for an already-configured server (SOT-1). Without this, a
        // consumer reading activeUrl.value or its first emission sees "no server configured" while
        // one is set — the only current consumer dodges it by reading getActiveUrl() directly.
        activeUrl.value = getActiveUrl()
        themeMode.value = ThemeMode.fromString(secureStorage.readCredential(KEY_THEME_MODE))
        dynamicColorsEnabled.value =
            secureStorage.readCredential(KEY_DYNAMIC_COLORS)?.toBooleanStrictOrNull() != false
        autoRewindEnabled.value =
            secureStorage.readCredential(KEY_AUTO_REWIND)?.toBooleanStrictOrNull() != false
        wifiOnlyDownloads.value =
            secureStorage.readCredential(KEY_WIFI_ONLY_DOWNLOADS)?.toBooleanStrictOrNull() != false
        hapticFeedbackEnabled.value =
            secureStorage.readCredential(KEY_HAPTIC_FEEDBACK)?.toBooleanStrictOrNull() != false
        serverAbilities.value = storedServerAbilities()
        peerServerVersion.value = secureStorage.readCredential(KEY_PEER_SERVER_VERSION)
        peerServerApi.value = secureStorage.readCredential(KEY_PEER_SERVER_API)
        outdatedDismissedFor.value =
            secureStorage.readCredential(KEY_OUTDATED_DISMISSED)?.let { raw ->
                ifOrNull(raw.contains("|")) {
                    val [clientVersion, serverVersion] = raw.split("|", limit = 2)
                    clientVersion to serverVersion
                }
            }
    }

    /**
     * What the connected server said last. An answer that can't be decoded counts as none, and so does one from another
     * server, which the device may have been moved to while this profile was closed: the server is asked again when the
     * app connects.
     */
    private suspend fun storedServerAbilities(): ServerAbilities? {
        val stored = secureStorage.readCredential(KEY_SERVER_ABILITIES) ?: return null
        val connectedId = getConnectedServerId()
        return try {
            contractJson
                .decodeFromString(ServerAbilities.serializer(), stored)
                .takeIf { connectedId == null || it.instanceId == connectedId }
        } catch (e: SerializationException) {
            logger.warn(e) { "Stored $KEY_SERVER_ABILITIES can't be read; treating it as unset" }
            null
        }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        secureStorage.save(KEY_THEME_MODE, mode.toStorageString())
        themeMode.value = mode
    }

    override suspend fun setDynamicColorsEnabled(enabled: Boolean) {
        secureStorage.save(KEY_DYNAMIC_COLORS, enabled.toString())
        dynamicColorsEnabled.value = enabled
    }

    override suspend fun setAutoRewindEnabled(enabled: Boolean) {
        secureStorage.save(KEY_AUTO_REWIND, enabled.toString())
        autoRewindEnabled.value = enabled
    }

    override suspend fun setWifiOnlyDownloads(enabled: Boolean) {
        secureStorage.save(KEY_WIFI_ONLY_DOWNLOADS, enabled.toString())
        wifiOnlyDownloads.value = enabled
    }

    override suspend fun setHapticFeedbackEnabled(enabled: Boolean) {
        secureStorage.save(KEY_HAPTIC_FEEDBACK, enabled.toString())
        hapticFeedbackEnabled.value = enabled
    }

    override suspend fun setPeerServerVersion(
        version: String,
        api: String,
    ) {
        secureStorage.save(KEY_PEER_SERVER_VERSION, version)
        secureStorage.save(KEY_PEER_SERVER_API, api)
        peerServerVersion.value = version
        peerServerApi.value = api
    }

    override suspend fun setOutdatedDismissedFor(pair: Pair<String, String>?) {
        if (pair != null) {
            secureStorage.save(KEY_OUTDATED_DISMISSED, "${pair.first}|${pair.second}")
        } else {
            secureStorage.delete(KEY_OUTDATED_DISMISSED)
        }
        outdatedDismissedFor.value = pair
    }

    // The assistants switch (device-local, NOT synced): who turned it on, as stored. Null until storage has been read.

    private val assistantAccessOwner = MutableStateFlow<StoredOwner?>(null)

    // Storage is read on first collection rather than in initializeLocalPreferences: the system can start the process
    // for an assistant's call with no screen, and a default standing in for the stored choice would switch it off.
    // The switch belongs to whoever turned it on, so it reads on only while they are the one signed in: credentials
    // cleared by a path that never touches it (changing server from the login screens) leave it off for anyone else.
    override val assistantAccessEnabled: Flow<Boolean> =
        flow {
            readAssistantAccessOwner()
            // `this@` reaches the lazily resolved session, not the constructor's Lazy of the same name.
            val signedIn =
                this@SettingsRepositoryImpl
                    .authSession.authState
                    .signedInUserId()
                    .onEach { readAssistantAccessOwner() }
            emitAll(
                combine(assistantAccessOwner.filterNotNull(), signedIn) { owner, me ->
                    me != null && owner.userId == me
                }.distinctUntilChanged(),
            )
        }

    /**
     * Reads who turned the switch on, if that isn't known yet. A choice that can't be read right now is no answer and
     * is not remembered as one: whoever collects next, or the next sign-in, reads it again.
     */
    private suspend fun readAssistantAccessOwner() {
        if (assistantAccessOwner.value != null) return
        try {
            val stored = StoredOwner(secureStorage.readCredential(KEY_ASSISTANT_ACCESS_OWNER))
            // A choice made while storage was being read is newer than what was read, so it wins.
            assistantAccessOwner.compareAndSet(null, stored)
        } catch (e: SecureStorageUnavailableException) {
            logger.warn { "'${e.key}' can't be read yet; the assistants switch waits for it" }
        }
    }

    override suspend fun setAssistantAccessEnabled(enabled: Boolean) {
        val owner = if (enabled) authSession.authState.signedInUserId().first() else null
        if (owner == null) {
            secureStorage.delete(KEY_ASSISTANT_ACCESS_OWNER)
        } else {
            secureStorage.save(KEY_ASSISTANT_ACCESS_OWNER, owner)
        }
        assistantAccessOwner.value = StoredOwner(owner)
    }

    /** The listener who turned the assistants switch on, or null userId while it is off; read from storage. */
    private data class StoredOwner(
        val userId: String?,
    )
}
