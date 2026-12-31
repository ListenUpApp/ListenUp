package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.PendingRegistration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Minimal [AuthSession] test fake.
 *
 * Supports two independent control points so tests can simulate the startup race where
 * [authState] is still `Initializing` while [getUserId] already has the
 * persisted id from secure storage:
 *
 * - [authState]: the reactive state observable. Defaults to [AuthState.Authenticated] so
 *   existing tests that only read `authState` are unaffected.
 * - [getUserIdResult]: what [getUserId] returns (the persisted id, `null` when signed out).
 *   Defaults to the non-null [userId] string for backwards compatibility. Set it to sign somebody out or in.
 *
 * Use the named-parameter overload for the race scenario:
 * ```kotlin
 * FakeAuthSession(authState = AuthState.Initializing, userId = "user-123")
 * FakeAuthSession(authState = AuthState.Initializing, userId = null) // signed-out
 * ```
 */
class FakeAuthSession(
    userId: String? = "u1",
    authState: AuthState = AuthState.Authenticated(UserId(userId ?: "u1"), SessionId("session")),
    private val onClearAuthTokens: () -> Unit = {},
    private val onClearSessionCredentials: () -> Unit = {},
) : AuthSession {
    override val authState: MutableStateFlow<AuthState> = MutableStateFlow(authState)

    var getUserIdResult: String? = userId

    override suspend fun currentAuthEpoch(): Long = 0L

    override suspend fun saveAuthTokens(
        access: AccessToken,
        refresh: RefreshToken,
        sessionId: String,
        userId: String,
        ifEpoch: Long?,
    ) = Unit

    override suspend fun getAccessToken(): AccessToken? = null

    override suspend fun getRefreshToken(): RefreshToken? = null

    override suspend fun getSessionId(): String? = null

    /** How many times [getUserId] has been answered, for a test that has to act once somebody has asked. */
    val userIdReads = MutableStateFlow(0)

    override suspend fun getUserId(): String? = getUserIdResult.also { userIdReads.update { reads -> reads + 1 } }

    override suspend fun updateAccessToken(token: AccessToken) = Unit

    override suspend fun clearAuthTokens() {
        onClearAuthTokens()
    }

    override suspend fun clearSessionCredentials() {
        onClearSessionCredentials()
    }

    override suspend fun isAuthenticated(): Boolean = true

    /** How many times the auth state was asked to be decided. */
    var initializeCalls: Int = 0
        private set

    /** What deciding the auth state does; nothing by default, so the state stays as the test set it. */
    var onInitializeAuthState: suspend () -> Unit = {}

    override suspend fun initializeAuthState() {
        initializeCalls++
        onInitializeAuthState()
    }

    /** How many times a screen gave up on the stored sign-in. */
    var fallbacks: Int = 0
        private set

    /** What giving up does; nothing by default, so the state stays as the test set it. */
    var onFallBackToSignIn: suspend () -> Unit = {}

    override suspend fun fallBackToSignIn() {
        fallbacks++
        onFallBackToSignIn()
    }

    override suspend fun checkServerStatus(): AuthState = authState.value

    override suspend fun askAgainIfNotSetUp() = Unit

    override suspend fun refreshOpenRegistration() = Unit

    override suspend fun savePendingRegistration(
        userId: String,
        email: String,
    ) = Unit

    override suspend fun getPendingRegistration(): PendingRegistration? = null

    override suspend fun clearPendingRegistration() = Unit
}
