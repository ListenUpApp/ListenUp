package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import com.calypsan.listenup.client.data.auth.SessionParking
import com.calypsan.listenup.client.data.connection.ServerHere
import com.calypsan.listenup.client.domain.model.awaitsStoredSignIn
import com.calypsan.listenup.client.domain.model.listenerId
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.PendingRegistration
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.repository.ServerChoice
import com.calypsan.listenup.client.domain.repository.ServerConfig
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import com.calypsan.listenup.client.domain.model.AuthState as DomainAuthState

private val logger = KotlinLogging.logger {}

/**
 * Owns the client-side authentication slice: token storage, the reactive
 * `authState` flow, server-status checks that drive that flow, and the
 * pending-registration sidecar storage.
 *
 * Extracted from `SettingsRepositoryImpl` so the latter can focus on user
 * preferences and server-URL plumbing.
 *
 * @param serverHere whose server answers at this device's address. Another than the library's own refuses every token,
 *   which says nothing about the session.
 * @param dropConnections closes what still carries a token that isn't to be used any more.
 */
internal class AuthSessionStore(
    private val secureStorage: SecureStorage,
    private val serverConfig: ServerConfig,
    private val instanceRepository: InstanceRepository,
    // Lazy to break the Koin construction cycle: the policy stream pulls ApiClientFactory, whose
    // auth-refresh path resolves back to this AuthSession. The stream is only touched later, once
    // the login screen shows, by which point the graph is fully built. Mirrors SettingsRepositoryImpl's
    // Lazy<AuthSession>.
    policyStream: Lazy<RegistrationPolicyStream>,
    private val scope: CoroutineScope,
    private val serverHere: suspend () -> ServerHere = { ServerHere.Own },
    private val dropConnections: suspend () -> Unit = {},
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : AuthSession,
    ServerChoice,
    SessionParking {
    private val policyStream by policyStream
    override val authState: StateFlow<DomainAuthState>
        field = MutableStateFlow<DomainAuthState>(DomainAuthState.Initializing)

    /**
     * Serializes the auth-epoch check/bump with the credential writes it guards, so the epoch a
     * refresh captured can't change between [saveAuthTokens]'s guard read and its writes (C8/C9).
     */
    private val credentialMutex = Mutex()
    private var authEpoch: Long = 0

    /** Guards [newestCheck] together with the state its answer decides. */
    private val checkMutex = Mutex()

    /** Which server check is current: an older one's answer, perhaps the old server's, no longer counts. */
    private var newestCheck = 0

    /** What was on screen when somebody went to look for another server, while [turnBack] can still show it. */
    @Volatile
    private var beforeChoosing: DomainAuthState? = null

    override val canTurnBack: Boolean get() = beforeChoosing != null

    @Volatile
    override var hasTurnedBack: Boolean = false
        private set

    override fun begin() {
        val before = authState.getAndUpdate { DomainAuthState.NeedsServerUrl }
        if (before != DomainAuthState.NeedsServerUrl) beforeChoosing = before
    }

    override fun turnBack() {
        val before = beforeChoosing ?: return
        beforeChoosing = null
        if (authState.compareAndSet(DomainAuthState.NeedsServerUrl, before)) hasTurnedBack = true
    }

    /** When a parked session last went on. */
    private var wentOnAt: TimeMark? = null

    override suspend fun currentAuthEpoch(): Long = credentialMutex.withLock { authEpoch }

    init {
        observeRegistrationPolicy()
    }

    /**
     * Keeps `openRegistration` live while the login screen is showing: subscribes to the server's
     * registration-policy RPC watch only in [DomainAuthState.NeedsLogin] and flips the Sign Up
     * affordance the instant an admin closes (or reopens) registration — no relaunch, no
     * pull-to-refresh.
     *
     * Scoped to NeedsLogin via [flatMapLatest] over a `NeedsLogin?`-boolean so our own state writes
     * don't churn the subscription. A dropped connection retries with backoff (still never-stranded:
     * [refreshOpenRegistration]'s one-shot fetch and the cached value remain the fallback).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeRegistrationPolicy() {
        scope.launch {
            authState
                .map { it is DomainAuthState.NeedsLogin }
                .distinctUntilChanged()
                .flatMapLatest { onLoginScreen ->
                    // streamPolicy() owns reconnect (resubscribe with capped exponential backoff),
                    // so a dropped watch self-heals — no bespoke retryWhen here.
                    if (onLoginScreen) policyStream.streamPolicy() else emptyFlow()
                }.collect { policy ->
                    applyOpenRegistration(policy != RegistrationPolicy.CLOSED)
                }
        }
    }

    /**
     * Persists the cached flag and, when still on the login screen, flips the live auth state, without forgetting why
     * the login screen is showing.
     */
    private suspend fun applyOpenRegistration(open: Boolean) {
        cacheOpenRegistration(open)
        authState.update { if (it is DomainAuthState.NeedsLogin) it.copy(openRegistration = open) else it }
    }

    override suspend fun saveAuthTokens(
        access: AccessToken,
        refresh: RefreshToken,
        sessionId: String,
        userId: String,
        ifEpoch: Long?,
    ) {
        credentialMutex.withLock {
            // Epoch guard (C8): a refresh that captured an epoch which a logout has since bumped must
            // NOT resurrect the signed-out session. Login/register/setup pass null → unconditional.
            if (ifEpoch != null && ifEpoch != authEpoch) {
                logger.info {
                    "saveAuthTokens skipped: auth epoch advanced ($ifEpoch → $authEpoch) — session ended mid-refresh"
                }
                return
            }

            // Write order (C9): refresh → session → user → access. The access token is the readiness
            // signal a concurrent reader keys on, so it lands LAST — never a new access token paired
            // with a stale refresh token.
            //
            // The server's lost-reply rule makes this order load-bearing for the session itself: a
            // process death after writing the new access token but before the new refresh token would
            // leave the OLD refresh token beside an access token that confirms the new rotation, and
            // the next refresh would then revoke the whole family. Refresh first (each save durable)
            // rules that out; a torn write lands the recoverable way round — new refresh, old access.
            // Writing both atomically would remove even that; don't reorder these lines.
            secureStorage.save(KEY_REFRESH_TOKEN, refresh.value)
            secureStorage.save(KEY_SESSION_ID, sessionId)
            secureStorage.save(KEY_USER_ID, userId)
            secureStorage.save(KEY_ACCESS_TOKEN, access.value)

            authState.value = DomainAuthState.Authenticated(UserId(userId), SessionId(sessionId))
            if (ifEpoch == null) forgetParked()
        }
    }

    override suspend fun getAccessToken(): AccessToken? = secureStorage.read(KEY_ACCESS_TOKEN)?.let { AccessToken(it) }

    /**
     * Null only when no refresh token is stored. One that is stored but unreadable right now throws
     * [com.calypsan.listenup.core.SecureStorageUnavailableException]: read as absent, it ended the
     * session over a Keystore blip.
     */
    override suspend fun getRefreshToken(): RefreshToken? =
        secureStorage.readCredential(KEY_REFRESH_TOKEN)?.let { RefreshToken(it) }

    override suspend fun getSessionId(): String? = secureStorage.read(KEY_SESSION_ID)

    override suspend fun getUserId(): String? = secureStorage.read(KEY_USER_ID)

    override suspend fun updateAccessToken(token: AccessToken) {
        secureStorage.save(KEY_ACCESS_TOKEN, token.value)
    }

    /**
     * Full credential wipe (tokens AND user id) routing to NeedsLogin, without a network call.
     * This is the deliberate-wall path: explicit sign-out, account deletion, and server-instance
     * change (a different server ⇒ broken data provenance). Same-server session expiry goes
     * through [clearSessionCredentials] instead, which keeps the user id and never walls.
     */
    override suspend fun clearAuthTokens() {
        credentialMutex.withLock { clearAuthTokensLocked() }
    }

    /**
     * Full credential wipe under the [credentialMutex]. Bumps the auth epoch so an in-flight refresh can't resurrect.
     * Whatever storage refused to delete, nobody is signed in any more: the next sign-in deletes or replaces it.
     */
    private suspend fun clearAuthTokensLocked() {
        authEpoch++
        val refusal = deleteEach([KEY_ACCESS_TOKEN, KEY_REFRESH_TOKEN, KEY_SESSION_ID, KEY_USER_ID] + PARKED_KEYS)
        authState.value = DomainAuthState.NeedsLogin(openRegistration = getCachedOpenRegistration())
        refusal?.let { throw it }
    }

    /** Deletes every one of [keys], so one refused can't keep the others, and answers with the first refusal. */
    private suspend fun deleteEach(keys: List<String>): Exception? {
        var refusal: Exception? = null
        for (key in keys) {
            try {
                secureStorage.delete(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                refusal = refusal ?: e
            }
        }
        return refusal
    }

    override suspend fun clearSessionCredentials() {
        if (isKept()) return
        credentialMutex.withLock {
            if (wentOnAt?.let { it.elapsedNow() < LATE_REFUSALS } == true) {
                logger.info { "Refused just as the session went on; the next refusal counts" }
                return
            }
            val userId =
                try {
                    secureStorage.readCredential(KEY_USER_ID)
                } catch (e: SecureStorageUnavailableException) {
                    // Someone is named there, which is not "nobody": the state says who, unless it is undecided too.
                    logger.warn { "The session ended while '${e.key}' can't be read" }
                    forgetCopyOfLive()
                    endSessionLocked(authState.value.listenerId)
                    return
                }
            if (userId == null) {
                // No persisted identity to lapse into (fresh install / already signed out) —
                // fall back to the full clear rather than invent a SessionLapsed without a user.
                clearAuthTokensLocked()
                return
            }
            forgetCopyOfLive()
            endSessionLocked(userId)
        }
    }

    /**
     * Whether a refused session goes on: parked, if another server refused it, or as it is, while nobody says whose
     * refused it. The next refusal asks again. One that isn't whole has ended either way.
     */
    private suspend fun isKept(): Boolean =
        try {
            when (serverHere()) {
                ServerHere.Own -> false
                is ServerHere.Another -> parkWhole()
                ServerHere.Unknown -> secureStorage.readCredential(KEY_REFRESH_TOKEN) != null
            }
        } catch (e: SecureStorageUnavailableException) {
            logger.warn { "Can't tell whose server refused the session while '${e.key}' can't be read" }
            false
        }

    override suspend fun park() {
        val _ = parkWhole()
    }

    /**
     * Parks the session, or answers false when there is no whole one. Not cancellable, like [unpark]: closing the
     * connections may stop whoever called this, and half a session is none.
     */
    private suspend fun parkWhole(): Boolean =
        withContext(NonCancellable) {
            val isDone = credentialMutex.withLock { parkLocked() }
            if (isDone) dropConnectionsSoon()
            isDone
        }

    private suspend fun parkLocked(): Boolean {
        val access = secureStorage.readCredential(KEY_ACCESS_TOKEN) ?: return false
        val refresh = secureStorage.readCredential(KEY_REFRESH_TOKEN) ?: return false
        val sessionId = secureStorage.readCredential(KEY_SESSION_ID) ?: return false
        val userId = secureStorage.readCredential(KEY_USER_ID) ?: return false
        logger.info { "Another server answers at this address; the session waits for its own" }
        // Copied before the original goes. Cut short in between, it is simply parked again.
        secureStorage.save(KEY_PARKED_REFRESH_TOKEN, refresh)
        secureStorage.save(KEY_PARKED_SESSION_ID, sessionId)
        secureStorage.save(KEY_PARKED_ACCESS_TOKEN, access)
        endSessionLocked(userId)
        return true
    }

    override suspend fun unpark() =
        withContext(NonCancellable) {
            val isBack =
                credentialMutex.withLock {
                    secureStorage.readCredential(KEY_ACCESS_TOKEN) == null && goOnWithParked()
                }
            if (isBack) dropConnectionsSoon()
        }

    /**
     * Puts the parked tokens back under the [credentialMutex], in the order [saveAuthTokens] writes them, or answers
     * false when there are none.
     */
    private suspend fun goOnWithParked(): Boolean {
        val access = secureStorage.readCredential(KEY_PARKED_ACCESS_TOKEN) ?: return false
        val refresh = secureStorage.readCredential(KEY_PARKED_REFRESH_TOKEN) ?: return false
        val sessionId = secureStorage.readCredential(KEY_PARKED_SESSION_ID) ?: return false
        val userId = secureStorage.readCredential(KEY_USER_ID) ?: return false
        logger.info { "This library's own server is back; its session goes on" }
        secureStorage.save(KEY_REFRESH_TOKEN, refresh)
        secureStorage.save(KEY_SESSION_ID, sessionId)
        secureStorage.save(KEY_ACCESS_TOKEN, access)
        val restored = DomainAuthState.Authenticated(UserId(userId), SessionId(sessionId))
        // Somebody may be choosing a server meanwhile, and turn back.
        if (beforeChoosing is DomainAuthState.SessionLapsed) beforeChoosing = restored
        wentOnAt = timeSource.markNow()
        authState.update { if (it is DomainAuthState.SessionLapsed) restored else it }
        forgetParked()
        return true
    }

    /**
     * A live session's parked copy is left from a parking that was cut short, and ends with it. Without a live one it
     * is the only copy, which nobody has refused.
     */
    private suspend fun forgetCopyOfLive() {
        if (authState.value is DomainAuthState.Authenticated) forgetParked()
    }

    /** What storage refuses to delete stays unused: a parked session never replaces one that is there. */
    private suspend fun forgetParked() {
        deleteEach(PARKED_KEYS)?.let { logger.warn(it) { "Couldn't delete a parked session" } }
    }

    /** Not awaited: the caller may be running on one of them. */
    private fun dropConnectionsSoon() {
        scope.launch { dropConnections() }
    }

    /**
     * Drops the session under the [credentialMutex] and lapses to [userId], whatever storage refused to delete: the
     * session is over either way. With no [userId] to name, the state stays undecided until storage says who it was.
     */
    private suspend fun endSessionLocked(userId: String?) {
        // A late refresh that captured the old epoch must not re-persist over this lapse (C8).
        authEpoch++
        val refusal = deleteEach([KEY_ACCESS_TOKEN, KEY_REFRESH_TOKEN, KEY_SESSION_ID])
        if (userId != null) authState.value = DomainAuthState.SessionLapsed(UserId(userId))
        refusal?.let { throw it }
    }

    override suspend fun isAuthenticated(): Boolean = getAccessToken() != null

    /**
     * Recompute auth state on boot.
     *
     * Offline for every state a signed-in device can be in — invalid tokens surface later as 401s
     * and trigger re-auth, rather than being probed for here. The one branch that reaches the
     * network is the terminal one, where no session exists at all and only the server can say
     * whether the reader should be setting the instance up or signing in to it. See
     * [readStoredSignIn].
     *
     * Storage that holds a sign-in it can't read right now (Apple's Keychain before first unlock, a
     * Keystore outage) decides nothing: the state stays as it was and every credential stays where it
     * is, for a later call to read. While the state still waits for the stored sign-in, at launch or on
     * the sign-in screen an unreadable store fell back to, it also gives way to anything that landed
     * while this was reading, in the same step that applies it.
     */
    override suspend fun initializeAuthState() {
        val before = authState.value
        val stored =
            try {
                readStoredSignIn(before)
            } catch (e: SecureStorageUnavailableException) {
                logger.warn {
                    "'${e.key}' is stored but still unreadable after every retry; the sign-in stays as it was"
                }
                return
            }
        // Nobody is signed in on this device, so "set this server up, or sign in to it?" is a
        // question only the server can answer — and it is the one boot where the reader's very next
        // action needs the network anyway. Every signed-in boot was answered from storage, so this
        // costs nothing in the common case.
        //
        // This used to be answered from a cached flag, which stranded the reader in both
        // directions. A stale "true" — cached on a first boot against an empty server, outliving an
        // admin created anywhere else — offered to create an admin the server already had;
        // `SetupViewModel` has no init that re-checks, only a `handleFailure` branch for
        // `SetupAlreadyComplete`, so the reader discovered it by filling in the whole form and
        // being told it was pointless. A stale "false" hid setup on a server whose users had been
        // wiped, pinning them to a sign-in screen no account could satisfy. There is no cached
        // answer to go stale now.
        //
        // [checkServerStatus] falls back to sign-in when the server cannot be reached, which is the
        // safe direction: with no answer available a sign-in screen is merely useless, where a
        // setup form would be actively wrong.
        when {
            !before.awaitsStoredSignIn -> {
                if (stored == null) askServer(from = { true }) else authState.value = stored
            }

            stored != null -> {
                authState.update { if (it.awaitsStoredSignIn) stored else it }
            }

            else -> {
                askServer(from = { it.awaitsStoredSignIn })
            }
        }
    }

    override suspend fun fallBackToSignIn() =
        askServer(from = { it is DomainAuthState.Initializing }) { answer ->
            // Even from a server asking to be set up: this device holds a sign-in, which says someone has been here.
            DomainAuthState.NeedsLogin(
                openRegistration = answer is DomainAuthState.NeedsLogin && answer.openRegistration,
                storedSignInUnreadable = true,
            )
        }

    /**
     * The sign-in this device's storage holds, or null when it holds none and only the server can say
     * what comes next. [before] is the state the reading started from.
     *
     * @throws SecureStorageUnavailableException when something stored stays unreadable past every retry.
     */
    private suspend fun readStoredSignIn(before: DomainAuthState): DomainAuthState? {
        if (!retryingUnreadable { serverIsConfigured() }) {
            beforeChoosing = null
            return DomainAuthState.NeedsServerUrl
        }

        val (hasToken = hasAccessToken, userId, sessionId) = retryingUnreadable { readSessionCredentials() }

        if (hasToken && userId != null && sessionId != null) {
            return DomainAuthState.Authenticated(UserId(userId), SessionId(sessionId))
        }

        // Token present without userId/sessionId means a partial save or storage
        // corruption — clear and require fresh login rather than render placeholders.
        // Unless a sign-in has landed since: the tokens there now are that one's, and whole.
        if (hasToken) {
            return credentialMutex.withLock {
                if (authState.value == before) clearAuthTokensLocked()
                authState.value
            }
        }

        // Persisted identity without an access token = a lapsed session: the user was signed in
        // on this device and their local data is intact. Shell stays mounted; sync parks; the
        // banner offers sign-in (M2/M3). A fresh install has no userId and falls through to the
        // login screen — the one locked cold-start exception.
        if (userId != null) {
            return DomainAuthState.SessionLapsed(UserId(userId))
        }

        return retryingUnreadable { getPendingRegistration() }?.let { pending ->
            DomainAuthState.PendingApproval(userId = UserId(pending.userId), email = pending.email)
        }
    }

    /**
     * Whether this device has a server. [ServerConfig.getServerUrl] may fold an address it can't read
     * into null (Android does), so a null is confirmed against storage before it counts as "none".
     */
    private suspend fun serverIsConfigured(): Boolean =
        serverConfig.getServerUrl() != null || secureStorage.readCredential(KEY_SERVER_URL) != null

    /** What cold start knows about the held session: whether an access token is stored, and whose. */
    private data class SessionCredentials(
        val hasAccessToken: Boolean,
        val userId: String?,
        val sessionId: String?,
    )

    /**
     * Reads the session's credentials for [readStoredSignIn] without mistaking "unreadable right now"
     * for "absent" — the difference between a Keystore blip and a wipe. Through the folding `read()`,
     * a blip on `user_id` beside a readable access token looked like the corruption branch and
     * cleared every credential; a blip on the access token looked like a lapsed session.
     *
     * An access token that can't be read is still a stored one: its bytes are on disk, so the session
     * is held and the next authenticated call decides. An identity that can't be read throws — never
     * "absent": the corruption self-heal (`clearAuthTokens`) is only for data that is genuinely
     * missing, because wiping on an outage destroys a session whose bytes are all intact.
     */
    private suspend fun readSessionCredentials(): SessionCredentials =
        SessionCredentials(
            hasAccessToken = accessTokenIsStored(),
            userId = secureStorage.readCredential(KEY_USER_ID),
            sessionId = secureStorage.readCredential(KEY_SESSION_ID),
        )

    /** [read], tried again on [UNREADABLE_RETRY_DELAYS] while storage is unreadable; the last try's failure stands. */
    private suspend fun <T> retryingUnreadable(read: suspend () -> T): T {
        for (wait in UNREADABLE_RETRY_DELAYS) {
            try {
                return read()
            } catch (e: SecureStorageUnavailableException) {
                logger.warn { "Couldn't read '${e.key}' yet; retrying in $wait" }
                delay(wait)
            }
        }
        return read()
    }

    private suspend fun accessTokenIsStored(): Boolean =
        try {
            secureStorage.readCredential(KEY_ACCESS_TOKEN) != null
        } catch (_: SecureStorageUnavailableException) {
            true
        }

    /**
     * Hit the server's instance endpoint to learn whether setup is required.
     *
     * `setupRequired` is used and discarded, never persisted: it is true only of the instant it was
     * read, and a remembered copy strands the reader the moment the server stops agreeing with it
     * (see [initializeAuthState]). `openRegistration` IS cached, because it only decides whether to
     * show a "Create account" link — being wrong about it costs a dead link, not a dead end.
     *
     * On network failure we stay in NeedsLogin — never blow away the URL automatically. The same goes
     * for a storage fault on the way to the answer: this is where a device whose storage can't be read
     * ends up, so it must land somewhere the listener can act.
     *
     * See [askServer] for which answer applies. A signed-in listener is past the question and keeps their session.
     */
    override suspend fun checkServerStatus(): DomainAuthState {
        askServer(from = { it !is DomainAuthState.Authenticated })
        return authState.value
    }

    /**
     * Asks the server what this device needs, if the state is one to ask [from], and applies what [answeredAs] makes of
     * its answer.
     *
     * The asking runs in the store's own [scope]: an invite dismissed or a screen torn down mid-check would otherwise
     * take it down too, and leave the app on [DomainAuthState.CheckingServer] with nothing to move it on. Only the
     * newest check's answer applies, since an older one may come from a server the listener has left, and only while
     * the check is still what the state says: a sign-in that lands while the server is being asked is newer than
     * anything the server has to say about signing in.
     */
    private suspend fun askServer(
        from: (DomainAuthState) -> Boolean,
        answeredAs: (DomainAuthState) -> DomainAuthState = { it },
    ) {
        val check =
            checkMutex.withLock {
                val before = authState.getAndUpdate { if (from(it)) DomainAuthState.CheckingServer else it }
                if (!from(before)) return
                ++newestCheck
            }
        scope
            .launch {
                val answer = answeredAs(askServerWhatIsNeeded() ?: signInUnasked())
                checkMutex.withLock {
                    if (check == newestCheck) authState.compareAndSet(DomainAuthState.CheckingServer, answer)
                }
            }.join()
    }

    override suspend fun askAgainIfNotSetUp() {
        val check =
            checkMutex.withLock {
                if (authState.value != DomainAuthState.NeedsSetup) return
                ++newestCheck
            }
        scope
            .launch {
                val answer = askServerWhatIsNeeded() ?: return@launch
                checkMutex.withLock {
                    if (check == newestCheck) authState.compareAndSet(DomainAuthState.NeedsSetup, answer)
                }
            }.join()
    }

    /** Signing in, for a server that can't say what it needs. */
    private suspend fun signInUnasked() = DomainAuthState.NeedsLogin(openRegistration = getCachedOpenRegistration())

    /** What the server says this device needs, or null when it can't be asked. */
    private suspend fun askServerWhatIsNeeded(): DomainAuthState? {
        logger.info { "checkServerStatus: Starting" }
        val startMark = TimeSource.Monotonic.markNow()
        val result =
            try {
                instanceRepository.getServerInfo(forceRefresh = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "checkServerStatus: couldn't ask the server (${startMark.elapsedNow()})" }
                return null
            }
        return when (result) {
            is AppResult.Success -> {
                logger.info { "checkServerStatus: getServerInfo succeeded (${startMark.elapsedNow()})" }
                val openRegistration = result.data.registrationPolicy != RegistrationPolicy.CLOSED
                cacheOpenRegistration(openRegistration)
                if (result.data.setupRequired) {
                    DomainAuthState.NeedsSetup
                } else {
                    DomainAuthState.NeedsLogin(openRegistration = openRegistration)
                }
            }

            is AppResult.Failure -> {
                logger.info { "checkServerStatus: getServerInfo failed (${startMark.elapsedNow()}): ${result.message}" }
                null
            }
        }
    }

    /** Remembers the flag for an offline launch. Only a hint, so storage that refuses the write loses nothing else. */
    private suspend fun cacheOpenRegistration(open: Boolean) {
        try {
            secureStorage.save(KEY_OPEN_REGISTRATION, open.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Couldn't remember whether the server takes registrations" }
        }
    }

    private suspend fun getCachedOpenRegistration(): Boolean =
        try {
            secureStorage.read(KEY_OPEN_REGISTRATION)?.toBooleanStrictOrNull() == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Couldn't read whether the server took registrations" }
            false
        }

    override suspend fun refreshOpenRegistration() {
        val currentState = authState.value
        if (currentState !is DomainAuthState.NeedsLogin) return

        when (val result = instanceRepository.getServerInfo(forceRefresh = true)) {
            is AppResult.Success -> {
                val openRegistration = result.data.registrationPolicy != RegistrationPolicy.CLOSED
                applyOpenRegistration(openRegistration)
            }

            is AppResult.Failure -> {
                // Silently fail — keep the cached value.
            }
        }
    }

    override suspend fun savePendingRegistration(
        userId: String,
        email: String,
    ) {
        secureStorage.save(KEY_PENDING_USER_ID, userId)
        secureStorage.save(KEY_PENDING_EMAIL, email)

        authState.value =
            DomainAuthState.PendingApproval(
                userId = UserId(userId),
                email = email,
            )
    }

    override suspend fun getPendingRegistration(): PendingRegistration? {
        val userId = secureStorage.readCredential(KEY_PENDING_USER_ID) ?: return null
        val email = secureStorage.readCredential(KEY_PENDING_EMAIL) ?: return null
        return PendingRegistration(userId, email)
    }

    override suspend fun clearPendingRegistration() {
        secureStorage.delete(KEY_PENDING_USER_ID)
        secureStorage.delete(KEY_PENDING_EMAIL)
        // Leaving the pending-approval state must drive navigation onward — back to login — so the
        // user is never stranded on the pending screen (e.g. tapping Cancel). Navigation is
        // AuthState-driven, so flip the state here rather than relying on a screen-level callback.
        authState.value = DomainAuthState.NeedsLogin(openRegistration = getCachedOpenRegistration())
    }

    private companion object {
        /**
         * How long after a session went on a refusal may still be about what was asked without it. One that is really
         * over is refused again after that.
         */
        val LATE_REFUSALS = 10.seconds

        /** Waits between cold-start reads while secure storage is unreadable: ~5 s in all. */
        val UNREADABLE_RETRY_DELAYS = [250.milliseconds, 1.seconds, 4.seconds]

        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_SESSION_ID = "session_id"
        const val KEY_USER_ID = "user_id"
        const val KEY_PARKED_ACCESS_TOKEN = "parked_access_token"
        const val KEY_PARKED_REFRESH_TOKEN = "parked_refresh_token"
        const val KEY_PARKED_SESSION_ID = "parked_session_id"
        val PARKED_KEYS = [KEY_PARKED_ACCESS_TOKEN, KEY_PARKED_REFRESH_TOKEN, KEY_PARKED_SESSION_ID]
        const val KEY_OPEN_REGISTRATION = "open_registration"
        const val KEY_PENDING_USER_ID = "pending_user_id"
        const val KEY_PENDING_EMAIL = "pending_email"
    }
}
