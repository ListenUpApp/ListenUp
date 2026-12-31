package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.AuthServiceAuthed
import com.calypsan.listenup.api.AuthServicePublic
import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.AuthSession as ContractAuthSession
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.SessionSummary
import com.calypsan.listenup.api.dto.auth.User
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.auth.UserStatus
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.connection.ServerHere
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.RpcPolicy
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession as ClientAuthSession
import com.calypsan.listenup.client.test.SimulatedFailure
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.core.CachingSecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.plugins.websocket.WebSocketException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Drives [AuthRepositoryImpl]'s session-management methods through an authed [RpcChannel] wrapping a
 * mocked [AuthServiceAuthed] — no network. Pins the thin delegation: each repo method forwards to its
 * authed-channel counterpart and returns its result verbatim. Handshake/session calls that don't
 * touch the public channel get an unused Public channel over a bare mock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthRepositoryImplTest :
    FunSpec({

        fun TestScope.repository(authed: AuthServiceAuthed): AuthRepositoryImpl =
            AuthRepositoryImpl(
                authPublicChannel = RpcChannel.forTest(mock<AuthServicePublic>(), RpcPolicy.Public),
                authedChannel = RpcChannel.forTest(authed),
                authSession = mock(),
                scope = backgroundScope,
                clientVersion = "test",
            )

        test("listSessions delegates to the authed service") {
            runTest {
                val authed = mock<AuthServiceAuthed>()
                val summary1 =
                    SessionSummary(
                        id = SessionId("s1"),
                        label = null,
                        createdAt = 0,
                        lastUsedAt = 0,
                        current = true,
                    )
                val summary2 =
                    SessionSummary(
                        id = SessionId("s2"),
                        label = null,
                        createdAt = 0,
                        lastUsedAt = 0,
                        current = false,
                    )
                everySuspend { authed.listSessions() } returns
                    AppResult.Success([summary1, summary2])

                val result = repository(authed).listSessions()

                result.shouldBeInstanceOf<AppResult.Success<List<SessionSummary>>>()
                result.data shouldBe [summary1, summary2]
                verifySuspend { authed.listSessions() }
            }
        }

        test("revokeSession delegates to the authed service") {
            runTest {
                val authed = mock<AuthServiceAuthed>()
                everySuspend { authed.revokeSession(any()) } returns AppResult.Success(Unit)

                val result = repository(authed).revokeSession(SessionId("s1"))

                result.shouldBeInstanceOf<AppResult.Success<Unit>>()
                verifySuspend { authed.revokeSession(SessionId("s1")) }
            }
        }

        test("revokeOtherSessions delegates to the authed service") {
            runTest {
                val authed = mock<AuthServiceAuthed>()
                everySuspend { authed.revokeOtherSessions() } returns AppResult.Success(Unit)

                val result = repository(authed).revokeOtherSessions()

                result.shouldBeInstanceOf<AppResult.Success<Unit>>()
                verifySuspend { authed.revokeOtherSessions() }
            }
        }

        test("concurrent refreshes coalesce into a single refreshSession (no replay revoke)") {
            runTest {
                // Gate the leader's refresh in-flight so the second caller must arrive
                // while the first is still running — the exact race that double-rotates
                // the refresh token in production.
                val gate = CompletableDeferred<Unit>()
                var refreshCalls = 0
                val public = mock<AuthServicePublic>()
                everySuspend { public.refreshSession(any()) } calls {
                    refreshCalls++
                    gate.await()
                    AppResult.Failure(AuthError.SessionExpired())
                }
                val authSession = mock<ClientAuthSession>()
                everySuspend { authSession.currentAuthEpoch() } returns 0L
                everySuspend { authSession.getRefreshToken() } returns RefreshToken("rt-0")

                val repo =
                    AuthRepositoryImpl(
                        authPublicChannel = RpcChannel.forTest(public, RpcPolicy.Public),
                        authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                        authSession = authSession,
                        scope = backgroundScope,
                        clientVersion = "test",
                    )

                val first = async { repo.refreshAccessToken() }
                val second = async { repo.refreshAccessToken() }
                runCurrent() // leader enters refreshSession (suspends on gate); follower coalesces
                gate.complete(Unit)

                first.await()
                second.await()

                // Exactly one rotation, even though two callers asked concurrently.
                refreshCalls shouldBe 1
            }
        }

        fun rotated(refresh: String): ContractAuthSession =
            ContractAuthSession(
                accessToken = AccessToken("access-for-$refresh"),
                accessTokenExpiresAt = 0L,
                refreshToken = RefreshToken(refresh),
                refreshTokenExpiresAt = 0L,
                sessionId = SessionId("session-1"),
                user =
                    User(
                        id = UserId("user-1"),
                        email = "alice@example.com",
                        displayName = "Alice",
                        role = UserRole.MEMBER,
                        status = UserStatus.ACTIVE,
                        createdAt = 0L,
                    ),
            )

        fun refreshRig(
            scope: kotlinx.coroutines.CoroutineScope,
            answers: List<AppResult<ContractAuthSession>>,
            timeSource: kotlin.time.TimeSource = kotlin.time.TestTimeSource(),
            epoch: () -> Long = { 7L },
            storedToken: () -> RefreshToken? = { null },
            beforeAnswer: suspend () -> Unit = {},
            serverHere: suspend () -> ServerHere = { ServerHere.Own },
        ): Triple<AuthRepositoryImpl, ClientAuthSession, MutableList<RefreshToken>> {
            val presented = mutableListOf<RefreshToken>()
            // The session store as the app has it: it hands back whatever refresh token was saved
            // last, unless the test overrides what is stored.
            var saved = RefreshToken("rt-0")
            val public = mock<AuthServicePublic>()
            everySuspend { public.refreshSession(any()) } calls { [request: com.calypsan.listenup.api.dto.auth.RefreshRequest] ->
                presented += request.refreshToken
                beforeAnswer()
                answers[(presented.size - 1).coerceAtMost(answers.lastIndex)]
            }
            val authSession = mock<ClientAuthSession>()
            everySuspend { authSession.currentAuthEpoch() } calls { epoch() }
            everySuspend { authSession.getRefreshToken() } calls { storedToken() ?: saved }
            everySuspend { authSession.saveAuthTokens(any(), any(), any(), any(), any()) } calls {
                saved = it.arg(1)
            }
            val repo =
                AuthRepositoryImpl(
                    authPublicChannel = RpcChannel.forTest(public, RpcPolicy.Public),
                    authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                    authSession = authSession,
                    scope = scope,
                    clientVersion = "test",
                    timeSource = timeSource,
                    serverHere = serverHere,
                )
            return Triple(repo, authSession, presented)
        }

        test("another server never sees the refresh token") {
            runTest {
                val [repo, _, presented] =
                    refreshRig(
                        backgroundScope,
                        [AppResult.Success(rotated("rt-1"))],
                        serverHere = { ServerHere.Another("server-b") },
                    )

                repo
                    .refreshAccessToken()
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.SessionExpired>()

                presented shouldBe []
            }
        }

        test("while nobody says whose server it is, the refresh token waits and the session stands") {
            runTest {
                var here: ServerHere = ServerHere.Unknown
                val [repo, _, presented] =
                    refreshRig(backgroundScope, [AppResult.Success(rotated("rt-1"))], serverHere = { here })

                repo
                    .refreshAccessToken()
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<TransportError.NetworkUnavailable>()
                presented shouldBe []

                here = ServerHere.Own
                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<ContractAuthSession>>()
            }
        }

        // 2026-09-25: after a wake, the audio-token refresh rotated the session and then the reconnecting
        // socket — still carrying the access token it had before — hit a 401 and asked for another.
        // The two calls were sequential, so the single-flight never merged them: two rotations in one
        // second, each a fresh chance for a lost reply. A refresh that just completed answers them all.
        test("a refresh moments after a successful one reuses it instead of rotating again") {
            runTest {
                val clock = kotlin.time.TestTimeSource()
                val [repo, _, presented] =
                    refreshRig(backgroundScope, [AppResult.Success(rotated("rt-1"))], timeSource = clock)

                val first = repo.refreshAccessToken()
                clock += kotlin.time.Duration.parse("1s")
                val second = repo.refreshAccessToken()

                presented.size shouldBe 1
                second shouldBe first
            }
        }

        test("once the moment has passed, a refresh rotates again") {
            runTest {
                val clock = kotlin.time.TestTimeSource()
                val [repo, _, presented] =
                    refreshRig(backgroundScope, [AppResult.Success(rotated("rt-1"))], timeSource = clock)

                repo.refreshAccessToken()
                clock += kotlin.time.Duration.parse("30s")
                repo.refreshAccessToken()

                presented.size shouldBe 2
            }
        }

        test("a sign-out in between is never bridged by a reused refresh") {
            runTest {
                var epoch = 7L
                val [repo, _, presented] =
                    refreshRig(backgroundScope, [AppResult.Success(rotated("rt-1"))], epoch = { epoch })

                repo.refreshAccessToken()
                epoch = 8L
                repo.refreshAccessToken()

                presented.size shouldBe 2
            }
        }

        // The server goes on accepting a refresh token while nothing it issued since has been used. So tokens
        // that couldn't be stored must not be used either, whichever of the four writes was the one refused.
        test("a refresh the storage refuses to save is a storage failure, and the stored token is presented next") {
            for ([refusedKey, presentedNext] in ["refresh_token" to "rt-0", "session_id" to "rt-1", "access_token" to "rt-1"]) {
                runTest {
                    var refusedKeyNow: String? = null
                    val disk = InMemorySecureStorage()
                    val delegate =
                        object : SecureStorage by disk {
                            override suspend fun save(
                                key: String,
                                value: String,
                            ) {
                                if (key == refusedKeyNow) throw SecureStorageUnavailableException(key)
                                disk.save(key, value)
                            }
                        }
                    val store =
                        AuthSessionStore(
                            secureStorage = CachingSecureStorage(delegate),
                            serverConfig = mock(),
                            instanceRepository = mock(),
                            policyStream = lazy { mock() },
                            scope = backgroundScope,
                        )
                    store.saveAuthTokens(AccessToken("at-0"), RefreshToken("rt-0"), "session-1", "user-1")
                    val presented = mutableListOf<RefreshToken>()
                    val public = mock<AuthServicePublic>()
                    everySuspend { public.refreshSession(any()) } calls { [request: com.calypsan.listenup.api.dto.auth.RefreshRequest] ->
                        presented += request.refreshToken
                        AppResult.Success(rotated("rt-${presented.size}"))
                    }
                    val repo =
                        AuthRepositoryImpl(
                            authPublicChannel = RpcChannel.forTest(public, RpcPolicy.Public),
                            authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                            authSession = store,
                            scope = backgroundScope,
                            clientVersion = "test",
                        )

                    refusedKeyNow = refusedKey
                    repo
                        .refreshAccessToken()
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
                    store.getAccessToken() shouldBe AccessToken("at-0")
                    store.authState.value.shouldBeInstanceOf<AuthState.Authenticated>()

                    refusedKeyNow = null
                    repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<ContractAuthSession>>()
                    presented shouldBe [RefreshToken("rt-0"), RefreshToken(presentedNext)]
                    disk.read("refresh_token") shouldBe "rt-2"
                    disk.read("access_token") shouldBe "access-for-rt-2"
                }
            }
        }

        // The reuse answers "is the session I hold the one that refresh just produced?". If the stored
        // token has changed since (the replay end-to-end spec swaps in an old one), the stored
        // session is not that one, and the server has to be asked.
        test("a refresh token replaced since the last refresh is never answered by that refresh") {
            runTest {
                var stored: RefreshToken? = null
                val [repo, _, presented] =
                    refreshRig(
                        backgroundScope,
                        [AppResult.Success(rotated("rt-1"))],
                        storedToken = { stored },
                    )

                repo.refreshAccessToken()
                stored = RefreshToken("rt-from-somewhere-else")
                repo.refreshAccessToken()

                presented shouldBe [RefreshToken("rt-0"), RefreshToken("rt-from-somewhere-else")]
            }
        }

        // Closing a profile ends its jobs. Ending a refresh the server has already answered would lose the new token.
        test("whoever closes the session's things can wait for a refresh under way, and has nothing to wait for without one") {
            runTest {
                val answered = CompletableDeferred<Unit>()
                val [repo, authSession, _] =
                    refreshRig(
                        backgroundScope,
                        [AppResult.Success(rotated("rt-1"))],
                        beforeAnswer = { answered.await() },
                    )
                repo.awaitRefresh()

                val _ = backgroundScope.launch { val _ = repo.refreshAccessToken() }
                testScheduler.runCurrent()
                val waiting = launch { repo.awaitRefresh() }
                testScheduler.runCurrent()
                waiting.isActive shouldBe true

                answered.complete(Unit)
                waiting.join()
                authSession.getRefreshToken() shouldBe RefreshToken("rt-1")
            }
        }

        // A password reset ends every session, and the app signs in again at once: the old session's refusal lands late.
        test("a refusal of the old session never ends one signed in to meanwhile") {
            runTest {
                val tokens = ArrayDeque([RefreshToken("rt-old")])
                val [repo, _, presented] =
                    refreshRig(
                        backgroundScope,
                        [AppResult.Failure(AuthError.InvalidRefreshToken(familyRevoked = false)), AppResult.Success(rotated("rt-2"))],
                        storedToken = { if (tokens.isEmpty()) RefreshToken("rt-new") else tokens.removeFirst() },
                    )

                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<*>>()

                presented shouldBe [RefreshToken("rt-old"), RefreshToken("rt-new")]
            }
        }

        // The server's session list shows the app version a device signed in with; without this it
        // stays frozen at sign-in forever, so an updated phone keeps reporting the old version.
        test("a refresh tells the server which app version this device runs now") {
            runTest {
                val reported = mutableListOf<String?>()
                val public = mock<AuthServicePublic>()
                everySuspend { public.refreshSession(any()) } calls { [request: com.calypsan.listenup.api.dto.auth.RefreshRequest] ->
                    reported += request.clientVersion
                    AppResult.Failure(AuthError.SessionExpired())
                }
                val authSession = mock<ClientAuthSession>()
                everySuspend { authSession.currentAuthEpoch() } returns 7L
                everySuspend { authSession.getRefreshToken() } returns RefreshToken("rt-0")
                val repo =
                    AuthRepositoryImpl(
                        authPublicChannel = RpcChannel.forTest(public, RpcPolicy.Public),
                        authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                        authSession = authSession,
                        scope = backgroundScope,
                        clientVersion = "0.9.5",
                    )

                repo.refreshAccessToken()

                reported shouldBe ["0.9.5"]
            }
        }

        // 2026-09-25: the server rotated a refresh token and the app died before saving the new one
        // (twice, a background crash within a second of the rotation). Reopened more than 30 min
        // later, it presented the old token, and the server revoked the session as a replay. While
        // the app is alive, a reply that never arrived must be retried with the SAME token inside
        // the server's 30-minute grace window: a rotation that never happened rotates normally, one
        // that did is re-issued on the same session.
        test("a refresh whose reply was lost is retried with the same token until it lands") {
            runTest {
                val [repo, authSession, presented] =
                    refreshRig(
                        backgroundScope,
                        [
                            AppResult.Failure(TransportError.OutcomeUnknown()),
                            AppResult.Failure(TransportError.Timeout()),
                            AppResult.Success(rotated("rt-1")),
                        ],
                    )

                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<*>>()

                presented shouldBe [RefreshToken("rt-0"), RefreshToken("rt-0"), RefreshToken("rt-0")]
                verifySuspend {
                    authSession.saveAuthTokens(
                        access = AccessToken("access-for-rt-1"),
                        refresh = RefreshToken("rt-1"),
                        sessionId = "session-1",
                        userId = "user-1",
                        ifEpoch = 7L,
                    )
                }
            }
        }

        test("the lost-reply retries stop well inside the server's 30-minute grace window") {
            runTest {
                val [repo, _, presented] =
                    refreshRig(backgroundScope, [AppResult.Failure(TransportError.OutcomeUnknown())])
                val started = testScheduler.currentTime

                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Failure>()

                (presented.size > 1) shouldBe true
                (testScheduler.currentTime - started < 20 * 60 * 1_000L) shouldBe true
            }
        }

        test("a rejected refresh token is not retried: the server's answer is final") {
            runTest {
                val [repo, _, presented] =
                    refreshRig(backgroundScope, [AppResult.Failure(AuthError.InvalidRefreshToken(familyRevoked = true))])

                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Failure>()

                presented.size shouldBe 1
            }
        }

        test("a successful refresh persists the rotated tokens inside the single-flight, epoch-guarded (C1/C8)") {
            runTest {
                val session =
                    ContractAuthSession(
                        accessToken = AccessToken("fresh-access"),
                        accessTokenExpiresAt = 0L,
                        refreshToken = RefreshToken("fresh-refresh"),
                        refreshTokenExpiresAt = 0L,
                        sessionId = SessionId("session-1"),
                        user =
                            User(
                                id = UserId("user-1"),
                                email = "alice@example.com",
                                displayName = "Alice",
                                role = UserRole.MEMBER,
                                status = UserStatus.ACTIVE,
                                createdAt = 0L,
                            ),
                    )
                val public = mock<AuthServicePublic>()
                everySuspend { public.refreshSession(any()) } returns AppResult.Success(session)
                val authSession = mock<ClientAuthSession>()
                everySuspend { authSession.currentAuthEpoch() } returns 7L
                everySuspend { authSession.getRefreshToken() } returns RefreshToken("rt-0")
                everySuspend { authSession.saveAuthTokens(any(), any(), any(), any(), any()) } returns Unit
                val repo =
                    AuthRepositoryImpl(
                        authPublicChannel = RpcChannel.forTest(public, RpcPolicy.Public),
                        authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                        authSession = authSession,
                        scope = backgroundScope,
                        clientVersion = "test",
                    )

                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<*>>()

                // Persisted inside refreshAccessToken with the epoch captured at its start (C1/C8).
                verifySuspend {
                    authSession.saveAuthTokens(
                        access = AccessToken("fresh-access"),
                        refresh = RefreshToken("fresh-refresh"),
                        sessionId = "session-1",
                        userId = "user-1",
                        ifEpoch = 7L,
                    )
                }
            }
        }

        // Regression for the CachedAudioTokenProvider playback-start-budget fix (2026-08-13): that
        // fix wraps prepareForPlayback's wait (mutex queue + its own refresh) in withTimeoutOrNull,
        // which can now cancel THIS call while it holds AuthRepositoryImpl's single-flight
        // leadership — previously near-unreachable at the 15s RPC bound, routine at an 800ms one.
        // The leader's finally clause clears inFlightRefresh via a SUSPEND call
        // (refreshMutex.withLock) inside an already-cancelled coroutine; if that clear ever failed
        // to run, every later refresh would coalesce onto the cancelled leader's stale Failure
        // forever — token refresh permanently dead until process restart.
        test("a caller cancelled mid-refresh does not kill the rotation — a later caller coalesces onto it") {
            runTest {
                var refreshCalls = 0
                val gate = CompletableDeferred<Unit>()
                val freshSession =
                    ContractAuthSession(
                        accessToken = AccessToken("fresh-access"),
                        accessTokenExpiresAt = 0L,
                        refreshToken = RefreshToken("fresh-refresh"),
                        refreshTokenExpiresAt = 0L,
                        sessionId = SessionId("session-1"),
                        user =
                            User(
                                id = UserId("user-1"),
                                email = "alice@example.com",
                                displayName = "Alice",
                                role = UserRole.MEMBER,
                                status = UserStatus.ACTIVE,
                                createdAt = 0L,
                            ),
                    )
                val public = mock<AuthServicePublic>()
                everySuspend { public.refreshSession(any()) } calls {
                    refreshCalls++
                    // Only the first (leader) call parks — it's the one we cancel mid-flight.
                    if (refreshCalls == 1) gate.await()
                    AppResult.Success(freshSession)
                }
                val authSession = mock<ClientAuthSession>()
                everySuspend { authSession.currentAuthEpoch() } returns 0L
                everySuspend { authSession.getRefreshToken() } returns RefreshToken("rt-0")
                everySuspend { authSession.saveAuthTokens(any(), any(), any(), any(), any()) } returns Unit

                val clock = kotlin.time.TestTimeSource()
                val repo =
                    AuthRepositoryImpl(
                        authPublicChannel = RpcChannel.forTest(public, RpcPolicy.Public),
                        authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                        authSession = authSession,
                        scope = backgroundScope,
                        clientVersion = "test",
                        timeSource = clock,
                    )

                val leaderJob = launch { val _ = repo.refreshAccessToken() }
                runCurrent() // the rotation is launched on `scope`; this caller awaits it
                refreshCalls shouldBe 1

                // Simulate CachedAudioTokenProvider's withTimeoutOrNull giving up on this call.
                leaderJob.cancel()
                leaderJob.join()

                // The rotation runs on `scope`, NOT on whichever coroutine happened to trigger it, so
                // abandoning this wait must not abandon the refresh — it is still parked on `gate`.
                // A caller arriving now therefore COALESCES onto it rather than starting a second
                // rotation. That matters beyond latency: the refresh token rotates on every use, so
                // two concurrent physical rotations would each present the same pre-rotation token
                // and the server's replay detection would read the second as theft, revoking the
                // whole session family.
                val second = async { repo.refreshAccessToken() }
                runCurrent()
                refreshCalls shouldBe 1

                gate.complete(Unit)
                runCurrent()
                second.await().shouldBeInstanceOf<AppResult.Success<*>>()

                // ...and once that rotation has finished, the slot is released, so a LATER call does
                // perform a genuinely new refresh rather than replaying the finished one forever.
                // (This is what the pre-#1286 version of this test was really protecting: an
                // inFlightRefresh that never clears wedges every future refresh behind a dead entry.)
                // Past the recent-refresh window first: within it the finished result is reused by
                // design, which would pass here without proving the slot was ever released.
                clock += RECENT_REFRESH_WINDOW + kotlin.time.Duration.parse("1s")
                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<*>>()
                refreshCalls shouldBe 2
            }
        }

        // 2026-09-30: a Keystore blip on the refresh-token read used to come back as "no token", which
        // performRefresh reported as SessionExpired — and that lapsed the session for good, because
        // nothing re-reads a credential after clearSessionCredentials has deleted it. An unreadable
        // token is not a missing one: it is a retryable failure that never reaches the server.
        test("a refresh token that can't be read right now fails as retryable CredentialsUnavailable, not SessionExpired") {
            runTest {
                var unreadable = true
                val [repo, _, presented] =
                    refreshRig(backgroundScope, [AppResult.Success(rotated("rt-1"))])
                        .also { [_, session, _] ->
                            everySuspend { session.getRefreshToken() } calls {
                                if (unreadable) throw SecureStorageUnavailableException("refresh_token")
                                RefreshToken("rt-0")
                            }
                        }

                val failed = repo.refreshAccessToken()

                val error = failed.shouldBeInstanceOf<AppResult.Failure>().error
                error.shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
                error.isRetryable shouldBe true
                presented shouldBe []

                // The blip passes; the very next refresh reads the token and rotates normally.
                unreadable = false
                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<ContractAuthSession>>()
                presented shouldBe [RefreshToken("rt-0")]
            }
        }

        test("a refresh token that is genuinely absent still fails as SessionExpired") {
            runTest {
                val authSession = mock<ClientAuthSession>()
                everySuspend { authSession.currentAuthEpoch() } returns 0L
                everySuspend { authSession.getRefreshToken() } returns null
                val repo =
                    AuthRepositoryImpl(
                        authPublicChannel = RpcChannel.forTest(mock<AuthServicePublic>(), RpcPolicy.Public),
                        authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                        authSession = authSession,
                        scope = backgroundScope,
                        clientVersion = "test",
                    )

                repo
                    .refreshAccessToken()
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.SessionExpired>()
            }
        }

        // The reuse check re-reads the stored token on the CALLER's coroutine, outside the leader's
        // catch. An unreadable token there must not escape refreshAccessToken as a raw throw.
        test("an unreadable refresh token during the recent-refresh check is a typed failure, not a throw") {
            runTest {
                val clock = kotlin.time.TestTimeSource()
                var unreadable = false
                val [repo, _, _] =
                    refreshRig(backgroundScope, [AppResult.Success(rotated("rt-1"))], timeSource = clock)
                        .also { [_, session, _] ->
                            var saved = RefreshToken("rt-0")
                            everySuspend { session.getRefreshToken() } calls {
                                if (unreadable) throw SecureStorageUnavailableException("refresh_token")
                                saved
                            }
                            everySuspend { session.saveAuthTokens(any(), any(), any(), any(), any()) } calls {
                                saved = it.arg(1)
                            }
                        }

                repo.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<ContractAuthSession>>()
                unreadable = true

                repo
                    .refreshAccessToken()
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
            }
        }

        test("a leader whose token read throws wakes coalesced followers with a Failure (never hangs)") {
            runTest {
                // The leader's getRefreshToken() throws a non-cancellation fault AFTER a follower has
                // coalesced onto its in-flight deferred. Before the fix the leader never completed the
                // deferred, so the follower awaited it forever (runTest would time out). The leader
                // must ALWAYS complete its deferred.
                //
                // The actual refresh runs on `scope` (see refreshAccessToken's KDoc), independent of
                // whichever caller won leadership — so the throw happens on THAT worker, not on the
                // leader's own calling coroutine. Every caller, leader included, merely awaits the
                // shared deferred and sees a normal Failure VALUE, never the raw exception — a leader
                // that "just happened" to win the race is no longer distinguishable from a follower.
                val readGate = CompletableDeferred<Unit>()
                val authSession = mock<ClientAuthSession>()
                everySuspend { authSession.currentAuthEpoch() } returns 0L
                everySuspend { authSession.getRefreshToken() } calls {
                    readGate.await()
                    throw SimulatedFailure("secure storage read failed")
                }
                val repo =
                    AuthRepositoryImpl(
                        authPublicChannel = RpcChannel.forTest(mock<AuthServicePublic>(), RpcPolicy.Public),
                        authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                        authSession = authSession,
                        scope = backgroundScope,
                        clientVersion = "test",
                    )

                val leader = async { repo.refreshAccessToken() }
                val follower = async { repo.refreshAccessToken() }
                runCurrent() // leader registers + suspends on the token read; follower coalesces + awaits it
                readGate.complete(Unit) // the leader's underlying worker read now throws

                // BOTH wake with a Failure instead of hanging on a never-completed deferred.
                follower.await().shouldBeInstanceOf<AppResult.Failure>()
                leader.await().shouldBeInstanceOf<AppResult.Failure>()
            }
        }

        // Regression for the trigger bug (spec §6.1): a refresh failure that surfaces as a THROW
        // must become a typed AuthError via ErrorMapper — not collapse to InternalError, which
        // defeats refreshAuthTokens' clear-on-typed-auth-error branch and loops forever.
        test("a thrown WS-handshake-401 during refresh maps to AuthError.SessionExpired") {
            runTest {
                val public = mock<AuthServicePublic>()
                everySuspend { public.refreshSession(any()) } throws
                    WebSocketException("Handshake exception, expected status code 101 but was 401")
                val authSession = mock<ClientAuthSession>()
                everySuspend { authSession.currentAuthEpoch() } returns 0L
                everySuspend { authSession.getRefreshToken() } returns RefreshToken("rt-0")
                val repo =
                    AuthRepositoryImpl(
                        authPublicChannel = RpcChannel.forTest(public, RpcPolicy.Public),
                        authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                        authSession = authSession,
                        scope = backgroundScope,
                        clientVersion = "test",
                    )

                val result = repo.refreshAccessToken()

                result.shouldBeInstanceOf<AppResult.Failure>()
                result.error.shouldBeInstanceOf<AuthError.SessionExpired>()
            }
        }

        test("a thrown IO failure during refresh maps to NetworkUnavailable (auth state preservable)") {
            runTest {
                val public = mock<AuthServicePublic>()
                everySuspend { public.refreshSession(any()) } throws
                    kotlinx.io.IOException("connection refused")
                val authSession = mock<ClientAuthSession>()
                everySuspend { authSession.currentAuthEpoch() } returns 0L
                everySuspend { authSession.getRefreshToken() } returns RefreshToken("rt-0")
                val repo =
                    AuthRepositoryImpl(
                        authPublicChannel = RpcChannel.forTest(public, RpcPolicy.Public),
                        authedChannel = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                        authSession = authSession,
                        scope = backgroundScope,
                        clientVersion = "test",
                    )

                val result = repo.refreshAccessToken()

                result.shouldBeInstanceOf<AppResult.Failure>()
                result.error.shouldBeInstanceOf<TransportError.NetworkUnavailable>()
            }
        }
    })
