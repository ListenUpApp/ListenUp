package com.calypsan.listenup.server.e2e

import com.calypsan.listenup.api.dto.auth.LoginRequest
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.CachingSecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeEmpty
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * End-to-end auth tests — real `Application.module()` over CIO + real
 * `AuthRepository` over kotlinx.rpc + real Exposed/SQLite. The contract
 * boundary is exercised in full: any drift between client and server in
 * DTO shape, polymorphic discriminator, JWT claims, refresh-token rotation,
 * or `AppResult` wire format will surface here.
 *
 * The fixture spins up a fresh embedded server + tmp SQLite per test case
 * (via `autoClose`) so cases can run in any order without state contamination.
 *
 * Coverage matrix:
 *  - Setup happy path                        — root user creation + tokens
 *  - Setup-already-complete                  — typed error survives the wire
 *  - Login happy path
 *  - Login wrong password                    — InvalidCredentials
 *  - Login unknown email                     — InvalidCredentials (no info leak)
 *  - Refresh happy path                      — rotation produces fresh tokens
 *  - Refresh with revoked token (replay)     — InvalidRefreshToken family-revoke
 *  - Logout                                  — server-side session revoked
 *  - Authed call without token               — SessionNotFound when not logged in
 */
class AuthEndToEndTest :
    FunSpec({

        fun fixture(): AuthEndToEndFixture = AuthEndToEndFixture.start()

        val rootCredentials =
            RegisterRequest(
                email = "root@example.com",
                password = "rootpassword",
                displayName = "Root Admin",
            )

        // Setup + persist tokens to AuthSession. AuthRepository.setup itself doesn't
        // persist (that's SetupUseCase's job in production); this end-to-end fixture exercises
        // the repo directly, so this helper plays the use case's role.
        suspend fun bootstrap(fix: AuthEndToEndFixture): com.calypsan.listenup.api.dto.auth.AuthSession {
            val session =
                fix.authRepository
                    .setup(rootCredentials)
                    .shouldBeInstanceOf<AppResult.Success<*>>()
                    .data
                    .shouldBeInstanceOf<com.calypsan.listenup.api.dto.auth.AuthSession>()
            fix.authSession.saveAuthTokens(
                access = session.accessToken,
                refresh = session.refreshToken,
                sessionId = session.sessionId.value,
                userId = session.user.id.value,
            )
            return session
        }

        // ========== Setup ==========

        test("setup creates root user and returns a session with non-empty tokens") {
            runBlocking {
                val fix = autoClose(fixture())

                val result = fix.authRepository.setup(rootCredentials)

                val success = result.shouldBeInstanceOf<AppResult.Success<*>>()
                val session =
                    success.data
                        .shouldBeInstanceOf<com.calypsan.listenup.api.dto.auth.AuthSession>()
                session.accessToken.value.shouldNotBeEmpty()
                session.refreshToken.value.shouldNotBeEmpty()
                session.user.email shouldBe "root@example.com"
            }
        }

        test("second setup call returns SetupAlreadyComplete via the typed AppResult wire") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)

                val result = fix.authRepository.setup(rootCredentials)

                result
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.SetupAlreadyComplete>()
            }
        }

        // ========== Login ==========

        test("login with correct credentials returns a session") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)

                val result =
                    fix.authRepository.login(
                        LoginRequest(email = rootCredentials.email, password = rootCredentials.password),
                    )

                val session =
                    result
                        .shouldBeInstanceOf<AppResult.Success<*>>()
                        .data
                        .shouldBeInstanceOf<com.calypsan.listenup.api.dto.auth.AuthSession>()
                session.user.email shouldBe rootCredentials.email
            }
        }

        test("login with wrong password returns InvalidCredentials") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)

                val result =
                    fix.authRepository.login(
                        LoginRequest(email = rootCredentials.email, password = "wrongpassword"),
                    )

                result
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.InvalidCredentials>()
            }
        }

        test("login with unknown email returns InvalidCredentials (no info leak)") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)

                val result =
                    fix.authRepository.login(
                        LoginRequest(email = "ghost@example.com", password = "anypassword"),
                    )

                result
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.InvalidCredentials>()
            }
        }

        // ========== Refresh ==========

        test("refreshAccessToken produces a new access token and rotates the refresh token") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)
                val originalRefresh = fix.authSession.getRefreshToken()

                val result = fix.authRepository.refreshAccessToken()

                val session =
                    result
                        .shouldBeInstanceOf<AppResult.Success<*>>()
                        .data
                        .shouldBeInstanceOf<com.calypsan.listenup.api.dto.auth.AuthSession>()
                session.accessToken.value.shouldNotBeEmpty()
                session.refreshToken.value.shouldNotBeEmpty()
                // Rotation contract: refresh token is a fresh random opaque value, so
                // it must differ. Access token is a JWT keyed on `iat` (second-precision);
                // back-to-back rotations within the same second produce byte-identical
                // JWTs, so we don't assert inequality on it — refresh-family rotation
                // is the contract that matters, and the replay test below pins it.
                (session.refreshToken == originalRefresh) shouldBe false
            }
        }

        // The contract's optional RefreshRequest.clientVersion, across the real wire: the server's
        // session row must say which app version the device runs now, not the one it signed in with.
        test("a refresh records the client's app version on its session") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)

                fix.authRepository.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<*>>()

                val versions =
                    java.sql.DriverManager.getConnection("jdbc:sqlite:${fix.databasePath}").use { db ->
                        db.createStatement().use { query ->
                            query.executeQuery("SELECT client_version FROM sessions WHERE revoked_at IS NULL").use { rows ->
                                generateSequence { if (rows.next()) rows.getString(1) else null }.toList()
                            }
                        }
                    }
                versions shouldBe [AuthEndToEndFixture.E2E_CLIENT_VERSION]
            }
        }

        // The overnight sign-out: the server rotated, the reply never reached the app (killed or
        // frozen mid-refresh), and the app presented its old token on the next launch — past the
        // grace window (0 in this fixture). No access token from that rotation was ever used, so it
        // is a lost reply: the session survives and the app gets a working pair.
        test("a refresh whose reply was lost is recovered by the old token, even after the grace window") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)
                val heldToken = requireNotNull(fix.authSession.getRefreshToken())
                val heldAccess = requireNotNull(fix.authSession.getAccessToken())
                val sessionId = fix.authSession.getSessionId().orEmpty()
                val userId = fix.authSession.getUserId().orEmpty()

                fix.authRepository.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<*>>()
                // The reply is "lost": the app still holds what it had before the rotation.
                fix.authSession.saveAuthTokens(heldAccess, heldToken, sessionId, userId)

                fix.authRepository.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<*>>()
                fix.authRepository.listSessions().shouldBeInstanceOf<AppResult.Success<*>>()
            }
        }

        // The device's storage refused the rotated pair, so the app never uses it: the server sees a lost
        // reply and keeps accepting the token the device still holds, here too past the grace window (0).
        test("a refresh whose tokens couldn't be stored leaves the old token good, even after the grace window") {
            runBlocking {
                var out = false
                val disk = InMemorySecureStorage()
                val storage =
                    object : SecureStorage by disk {
                        override suspend fun save(
                            key: String,
                            value: String,
                        ) {
                            if (out) throw SecureStorageUnavailableException(key)
                            disk.save(key, value)
                        }
                    }
                val fix = autoClose(AuthEndToEndFixture.start(CachingSecureStorage(storage)))
                bootstrap(fix)
                val held = disk.read("refresh_token")
                // SessionService.isLive compares whole seconds, so a token minted in the rotation's own second
                // would pass for the new one. A device's token is older than that.
                val signedInAt = Instant.now().epochSecond
                while (Instant.now().epochSecond == signedInAt) delay(10.milliseconds)

                out = true
                repeat(2) {
                    fix.authRepository
                        .refreshAccessToken()
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
                    // The app goes on with what it has; that must not count as the new pair having arrived.
                    fix.authRepository.listSessions().shouldBeInstanceOf<AppResult.Success<*>>()
                }
                disk.read("refresh_token") shouldBe held
                fix.rotationConfirmedAt() shouldBe null

                out = false
                fix.authRepository.refreshAccessToken().shouldBeInstanceOf<AppResult.Success<*>>()
                fix.authRepository.listSessions().shouldBeInstanceOf<AppResult.Success<*>>()
            }
        }

        // I1: a playback-start rotation must reach the server promptly. The client's authed socket
        // was opened with the old token and would carry on with it; without an explicit present,
        // an Android Auto start followed by a process death left the rotation unconfirmed.
        test("a rotation made for playback is confirmed on the server without waiting for a reconnect") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)
                // Open the authed socket on the pre-rotation token.
                fix.authRepository.listSessions().shouldBeInstanceOf<AppResult.Success<*>>()

                fix.audioTokenProvider().refreshToken()

                eventually(10.seconds) { fix.rotationConfirmedAt().shouldNotBeNull() }
            }
        }

        test("replaying a revoked refresh token returns InvalidRefreshToken") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)
                // First refresh succeeds and rotates the family.
                val first = fix.authRepository.refreshAccessToken()
                first.shouldBeInstanceOf<AppResult.Success<*>>()

                // Replace the stored refresh token with the now-revoked original
                // by capturing it before the first refresh — but we already did
                // the refresh, so reach the family-revoke path differently:
                // a second refresh with the *new* token still works; to trigger
                // replay we need the prior token. Capture via a fresh session.
                val secondFix = autoClose(fixture())
                bootstrap(secondFix)
                val originalRefresh = secondFix.authSession.getRefreshToken()
                requireNotNull(originalRefresh)

                // Rotate once, and use the new access token — the reply demonstrably arrived, so the
                // old token surfacing again is reuse, not a lost reply (SessionService.rotate).
                secondFix.authRepository
                    .refreshAccessToken()
                    .shouldBeInstanceOf<AppResult.Success<*>>()
                secondFix.authRepository
                    .listSessions()
                    .shouldBeInstanceOf<AppResult.Success<*>>()

                // Now overwrite the stored refresh token with the original (replay).
                secondFix.authSession.saveAuthTokens(
                    access =
                        secondFix.authSession.getAccessToken()
                            ?: error("access token missing"),
                    refresh = originalRefresh,
                    sessionId = secondFix.authSession.getSessionId().orEmpty(),
                    userId = secondFix.authSession.getUserId().orEmpty(),
                )

                val replay = secondFix.authRepository.refreshAccessToken()

                replay
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.InvalidRefreshToken>()
            }
        }

        // ========== Logout ==========

        test("logout returns Success and prevents further refresh") {
            runBlocking {
                val fix = autoClose(fixture())
                bootstrap(fix)

                fix.authRepository.logout().shouldBeInstanceOf<AppResult.Success<*>>()

                // Server-side the session is revoked; refresh after logout fails.
                fix.authRepository
                    .refreshAccessToken()
                    .shouldBeInstanceOf<AppResult.Failure>()
            }
        }

        // ========== Authed surface without auth ==========

        test("logout without ever authenticating returns a typed failure") {
            runBlocking {
                val fix = autoClose(fixture())
                // Note: fixture doesn't bootstrap. authSession has no tokens.

                val result = fix.authRepository.logout()

                // The contract returns Failure (not throws); the specific variant
                // is SessionNotFound or SessionExpired depending on how the bearer
                // plugin handles a missing token. Assert *some* typed failure.
                result.shouldBeInstanceOf<AppResult.Failure>()
            }
        }
    })
