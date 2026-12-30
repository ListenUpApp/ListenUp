package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.AuthServiceAuthed
import com.calypsan.listenup.api.AuthServicePublic
import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.dto.auth.LoginRequest
import com.calypsan.listenup.api.dto.auth.RefreshRequest
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.dto.auth.RegisterResult
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.SessionSummary
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.UnexpectedClientError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onSuccess
import com.calypsan.listenup.client.data.connection.ServerHere
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession as ClientAuthSession
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import com.calypsan.listenup.api.error.TransportError
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlin.time.TimeMark
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * Thin adapter over the split auth RPC surface, dispatching through two [RpcChannel]s.
 *
 * The channel split is the recursion firewall, not an organizational nicety: the pre-auth
 * handshake calls (login, register, setupRoot, and — critically — refreshSession) ride
 * [authPublicChannel], an anonymous `RpcPolicy.Public` channel whose recovery is `None`. The
 * bearer-gated session calls (logout, listSessions, revokeSession, revokeOtherSessions) ride
 * [authedChannel], which self-heals a handshake 401 with one refresh + retry. Because the refresh
 * primitive itself rides the Public (never-recover) channel, a 401 during refresh can never loop
 * back into another refresh.
 *
 * Each channel folds transport faults into a typed [AppResult.Failure] (a WS-handshake 401 surfaces
 * as [AuthError.SessionExpired], driving the session-lapse chain) and re-raises
 * `CancellationException` per kotlinx.coroutines convention.
 *
 * [scope] is where [refreshAccessToken]'s actual refresh runs — deliberately NOT the calling
 * coroutine. See that method's KDoc for why: a caller bounding its own wait with
 * `withTimeoutOrNull` (every current caller does — [com.calypsan.listenup.client.data.remote.RpcAuthRecoveryImpl],
 * [com.calypsan.listenup.client.playback.CachedAudioTokenProvider]'s forced and on-demand refreshes
 * — and any future one) must be able to give up without aborting a rotation another caller, or the
 * next call, is counting on. The invariant belongs here, at the single-flight itself, not
 * re-implemented per call site — every caller inherits cancellation-safety for free and needs only
 * its own budget.
 *
 * Every refresh reports [clientVersion], the app version this device runs now, so the server's
 * record of the session follows the device through app updates instead of freezing at sign-in.
 *
 * [serverHere] says whose server answers at this device's address. The refresh token is shown to none but the one that
 * issued it, and while nobody says, the refresh fails like any other without a connection.
 */
internal class AuthRepositoryImpl(
    private val authPublicChannel: RpcChannel<AuthServicePublic>,
    private val authedChannel: RpcChannel<AuthServiceAuthed>,
    private val authSession: ClientAuthSession,
    private val scope: CoroutineScope,
    private val clientVersion: String,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val onPasswordAccepted: (password: String) -> Unit = {},
    private val serverHere: suspend () -> ServerHere = { ServerHere.Own },
) : AuthRepository {
    override suspend fun login(request: LoginRequest): AppResult<AuthSession> =
        authPublicChannel.call { it.login(request) }.onSuccess { onPasswordAccepted(request.password) }

    override suspend fun register(request: RegisterRequest): AppResult<RegisterResult> =
        authPublicChannel.call { it.register(request) }.onSuccess { onPasswordAccepted(request.password) }

    override suspend fun setup(request: RegisterRequest): AppResult<AuthSession> =
        authPublicChannel.call { it.setupRoot(request) }

    override suspend fun logout(): AppResult<Unit> = authedChannel.call { it.logout() }

    private val refreshMutex = Mutex()
    private var inFlightRefresh: CompletableDeferred<AppResult<AuthSession>>? = null

    /**
     * The last successful refresh, reused by any refresh asked for within [RECENT_REFRESH_WINDOW] in
     * the same auth epoch. The single-flight merges CONCURRENT callers; this merges the sequential
     * ones — after a wake the audio-token refresh rotated the session and a reconnecting socket,
     * still holding the access token from before, asked again a second later. Two rotations in one
     * second buy nothing and each is another chance for a lost reply. Never across an epoch change
     * (a sign-out in between must not be bridged by a result from before it), and never once the
     * stored refresh token differs from the one that refresh returned.
     */
    private var recentRefresh: RecentRefresh? = null

    private data class RecentRefresh(
        val at: TimeMark,
        val epoch: Long,
        val result: AppResult.Success<AuthSession>,
    )

    /**
     * Single-flight token refresh. The refresh token rotates on every use, so two
     * concurrent refreshes (e.g. the bearer plugin's on-401 path racing the
     * playback token provider's play-start refresh) would each present the same token —
     * the server's replay detection reads the second as a stolen token and revokes
     * the whole session family, force-logging-out the user mid-listen. Coalescing
     * concurrent callers onto one in-flight refresh keeps exactly one rotation.
     *
     * The actual refresh runs on [scope] — see the class KDoc — via [performRefresh], launched
     * ONLY by the leader (the caller that wins [inFlightRefresh]). Every caller, leader included,
     * merely `.await()`s the shared [CompletableDeferred]; a [kotlinx.coroutines.Deferred] parented
     * to an unrelated scope is safe to abandon (e.g. a caller's own `withTimeoutOrNull` giving up)
     * without cancelling the underlying job. Before this, the leader's own work ran on WHICHEVER
     * coroutine happened to win leadership — so a caller bounding its own wait would cancel the
     * refresh itself, not merely stop waiting for it. On a network merely slower than that caller's
     * budget, EVERY refresh attempt would be cancelled before completing: a transient slowness became
     * a PERMANENT inability to refresh, strictly worse than an unbounded wait.
     *
     * The refresh RPC rides [authPublicChannel] (recovery = None): the refresh call is
     * itself what a 401 recovery invokes, so it must never be able to trigger one.
     *
     * Persistence (C1) is done inside [performRefresh], inside the single-flight and BEFORE
     * leadership is released, so no later caller can present a stale refresh token after rotation.
     * The auth epoch captured at the start guards it (C8): a logout that intervened makes the
     * persist a no-op via [AuthSession.saveAuthTokens].
     */
    override suspend fun refreshAccessToken(): AppResult<AuthSession> {
        val pending = CompletableDeferred<AppResult<AuthSession>>()
        val epoch = authSession.currentAuthEpoch()
        val deferred =
            refreshMutex.withLock {
                recentRefresh
                    ?.takeIf { it.epoch == epoch && it.at.elapsedNow() < RECENT_REFRESH_WINDOW }
                    // Only while the session held is still the one that refresh produced: a token
                    // stored since came from somewhere else, and only the server can answer for it.
                    ?.takeIf { storedRefreshTokenOrNull() == it.result.data.refreshToken }
                    ?.let { return it.result }
                inFlightRefresh ?: pending.also { inFlightRefresh = it }
            }
        if (deferred !== pending) return deferred.await()

        // We are the leader. Launch the refresh on `scope` — see the class KDoc for why this must
        // NOT run on the calling coroutine — then await it like any other caller would.
        scope.launch {
            try {
                val result = performRefresh()
                if (result is AppResult.Success) {
                    refreshMutex.withLock { recentRefresh = RecentRefresh(timeSource.markNow(), epoch, result) }
                }
                deferred.complete(result)
            } catch (e: CancellationException) {
                // `scope` itself was cancelled (app shutdown/logout sweep) mid-refresh. Re-thrown so
                // `scope`'s own job completes as cancelled, per kotlinx.coroutines convention; the
                // `finally` below completes the deferred with a plain VALUE, not exceptionally —
                // completing exceptionally would re-throw this CancellationException from every
                // waiter's own `.await()`, incorrectly cancelling their independent callers.
                throw e
            } catch (e: Throwable) {
                // The leader MUST complete its deferred on ANY throw (e.g. a getRefreshToken()
                // secure-storage read failure) — otherwise every waiter (this launch's own caller,
                // and anyone who coalesced onto it) awaits forever. NOT re-thrown, deliberately: this
                // runs on `scope`, independent of any caller, so re-throwing here would surface as an
                // uncaught failure of THAT scope rather than reach whoever is actually waiting — who
                // receives the typed Failure the `finally` below completes the deferred with. Logged
                // so the fault is still diagnosable.
                logger.warn(e) { "Token refresh failed" }
            } finally {
                // A no-op when the refresh completed the deferred itself; on a throw or a
                // cancellation it hands every waiter a typed Failure instead of an endless await.
                // Client-side: the refresh threw or was cancelled here (logged above), the server said nothing.
                deferred.complete(
                    AppResult.Failure(UnexpectedClientError(debugInfo = "token refresh did not complete")),
                )
                // NonCancellable: this cleanup usually runs BECAUSE `scope` was cancelled — a bare
                // `withLock` would then throw and leave `inFlightRefresh` wedged forever, permanently
                // stranding every future refresh behind a dead entry (mirrors SyncEngine's identical
                // guard on its own cancellation-path cleanup).
                withContext(NonCancellable) {
                    refreshMutex.withLock { if (inFlightRefresh === deferred) inFlightRefresh = null }
                }
            }
        }
        return deferred.await()
    }

    /**
     * Returns once no refresh is under way. Ending one half-way can lose the token the server has already swapped the
     * old one for, and presenting the old one after the grace window ends the session.
     */
    suspend fun awaitRefresh() {
        val _ = refreshMutex.withLock { inFlightRefresh }?.await()
    }

    /**
     * The actual refresh + persist work. Caller (the leader launch above) owns [deferred].
     *
     * A refresh whose reply never arrived ([TransportError.OutcomeUnknown] / [TransportError.Timeout])
     * is retried with the SAME token, on [LOST_REPLY_RETRY_DELAYS]. The server may already have
     * rotated it; if so, it honours the old token for a 30-minute grace window and re-issues on the
     * same session. Giving up instead meant the app kept the old token, and the next refresh — often
     * the next launch, an hour later — was read as a replay and the whole session was revoked (seen
     * twice on 2026-09-24/25). The schedule ends well inside the grace window. A rejected token is
     * final and never retried.
     */
    private suspend fun performRefresh(): AppResult<AuthSession> {
        val epoch = authSession.currentAuthEpoch()
        val token =
            try {
                authSession.getRefreshToken()?.takeUnless {
                    val here = serverHere()
                    if (here == ServerHere.Unknown) {
                        val reason = "Nobody says whose server this is"
                        return AppResult.Failure(TransportError.NetworkUnavailable(debugInfo = reason))
                    }
                    here is ServerHere.Another
                }
            } catch (e: SecureStorageUnavailableException) {
                // Stored but unreadable this instant. Not SessionExpired: that lapses the session, and
                // the token is still on disk for the next attempt to read.
                logger.warn(e) { "Refresh token unreadable right now; the session is kept" }
                return AppResult.Failure(AuthError.CredentialsUnavailable(debugInfo = e.message))
            }
        if (token == null) return AppResult.Failure(AuthError.SessionExpired())
        var result: AppResult<AuthSession> =
            authPublicChannel.call {
                it.refreshSession(RefreshRequest(token, clientVersion = clientVersion))
            }
        for (wait in LOST_REPLY_RETRY_DELAYS) {
            if (!result.isLostReply() || authSession.currentAuthEpoch() != epoch) break
            logger.info { "Token refresh reply was lost; retrying the same token in $wait (server grace covers it)" }
            delay(wait)
            result = authPublicChannel.call { it.refreshSession(RefreshRequest(token, clientVersion = clientVersion)) }
        }
        if (result.refusesToken() && storedRefreshTokenOrNull().let { it != null && it != token }) {
            // They signed in again while the old session was being refused, as after a password reset. The refusal is
            // about a session nobody holds any more, and must not end the new one.
            logger.info { "A refused refresh token has been replaced since; refreshing with the new one" }
            return performRefresh()
        }
        if (result is AppResult.Success) {
            val session = result.data
            try {
                authSession.saveAuthTokens(
                    access = session.accessToken,
                    refresh = session.refreshToken,
                    sessionId = session.sessionId.value,
                    userId = session.user.id.value,
                    ifEpoch = epoch,
                )
            } catch (e: SecureStorageUnavailableException) {
                // The new tokens are dropped unused. Using the access token would confirm the rotation, and the
                // refresh token still on disk would then be refused after a restart (the server's lost-reply rule).
                logger.warn(e) { "Refreshed tokens couldn't be stored; the session goes on with the old ones" }
                return AppResult.Failure(AuthError.CredentialsUnavailable(debugInfo = e.message))
            }
        }
        return result
    }

    /**
     * The stored refresh token for the recent-refresh comparison, or null when it can't be read right
     * now — which never matches, so the caller falls through to a real refresh that reports it typed.
     */
    private suspend fun storedRefreshTokenOrNull(): RefreshToken? =
        try {
            authSession.getRefreshToken()
        } catch (_: SecureStorageUnavailableException) {
            null
        }

    override suspend fun listSessions(): AppResult<List<SessionSummary>> =
        authedChannel.call(idempotent = true) {
            it.listSessions()
        }

    override suspend fun revokeSession(sessionId: SessionId): AppResult<Unit> =
        authedChannel.call { it.revokeSession(sessionId) }

    override suspend fun revokeOtherSessions(): AppResult<Unit> = authedChannel.call { it.revokeOtherSessions() }
}

/** How long a successful refresh answers further refresh requests — seconds, far inside the access token's life. */
internal val RECENT_REFRESH_WINDOW: Duration = 5.seconds

/**
 * Waits between retries of a refresh whose reply was lost: about 8 minutes in total, well inside the
 * server's 30-minute reuse grace (SessionService.DEFAULT_REUSE_GRACE), so every retry of the old token
 * is still honoured rather than read as theft.
 */
internal val LOST_REPLY_RETRY_DELAYS: List<Duration> =
    [2.seconds, 10.seconds, 30.seconds, 1.minutes, 2.minutes, 4.minutes]

/** The server knows the refresh token it was given, or the lack of one, and says no. */
private fun AppResult<*>.refusesToken(): Boolean =
    this is AppResult.Failure && (error is AuthError.SessionExpired || error is AuthError.InvalidRefreshToken)

/** The request may have reached the server and its answer never came back. */
private fun AppResult<*>.isLostReply(): Boolean =
    this is AppResult.Failure && (error is TransportError.OutcomeUnknown || error is TransportError.Timeout)
