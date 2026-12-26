package com.calypsan.listenup.server.auth

import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.DeviceSignInEvent
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.dto.auth.RegisterResult
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.server.settings.ServerSettingsRepository
import com.calypsan.listenup.server.testing.FixedClock
import com.calypsan.listenup.server.testing.migratedTestDatabase
import com.calypsan.listenup.server.testing.testPasswordResetService
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Signing a TV in from a phone, through the copies of the service that the two RPC mounts really use. */
class AuthServiceDeviceSignInTest :
    FunSpec({
        test("the device gets a session of whoever approved it, under its own name") {
            runTest {
                val server = Server()
                val phone = server.signUp()
                val ticket = server.tv.requestDeviceSignIn(TV, hasOthers = true).shouldSucceed()

                val seen = server.phoneOf(phone).findDeviceSignIn(ticket.userCode).shouldSucceed()
                seen.device shouldBe TV
                seen.hasOthers shouldBe true
                server.phoneOf(phone).decideDeviceSignIn(ticket.userCode, approve = true).shouldSucceed()

                val session = server.tv.collectDeviceSignIn(ticket.deviceSecret).shouldSucceed()
                session.user.id shouldBe phone.user.id
                (session.sessionId == phone.sessionId) shouldBe false
                val sessions = server.phoneOf(phone).listSessions().shouldSucceed()
                sessions shouldHaveSize 2
                sessions.single { it.id == session.sessionId }.deviceInfo shouldBe TV
            }
        }

        test("the waiting device hears that it was declined, and gets nothing") {
            runTest {
                val server = Server()
                val phone = server.signUp()
                val ticket = server.tv.requestDeviceSignIn(TV, hasOthers = false).shouldSucceed()

                server.phoneOf(phone).decideDeviceSignIn(ticket.userCode, approve = false).shouldSucceed()

                server.tv
                    .observeDeviceSignIn(ticket.deviceSecret)
                    .toList() shouldBe [RpcEvent.Data(DeviceSignInEvent(DeviceSignInStatus.DECLINED))]
                server.tv.collectDeviceSignIn(ticket.deviceSecret).shouldNotBeFound()
            }
        }

        test("an account that is closed between approving and collecting gets no session") {
            runTest {
                val server = Server()
                val phone = server.signUp()
                val ticket = server.tv.requestDeviceSignIn(TV, hasOthers = false).shouldSucceed()
                server.phoneOf(phone).decideDeviceSignIn(ticket.userCode, approve = true).shouldSucceed()

                server.closeAccount(phone)

                server.tv.collectDeviceSignIn(ticket.deviceSecret).shouldNotBeFound()
            }
        }

        test("a code nobody is showing is refused, for looking and for answering") {
            runTest {
                val server = Server()
                val phone = server.signUp()

                server.phoneOf(phone).findDeviceSignIn("ABCD-2345").shouldNotBeFound()
                server.phoneOf(phone).decideDeviceSignIn("ABCD-2345", approve = true).shouldNotBeFound()
            }
        }

        test("nobody answers for a device without being signed in") {
            runTest {
                val server = Server()
                val ticket = server.tv.requestDeviceSignIn(TV, hasOthers = false).shouldSucceed()

                for (answer in [
                    server.tv.findDeviceSignIn(ticket.userCode),
                    server.tv.decideDeviceSignIn(ticket.userCode, approve = true),
                ]) {
                    answer.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<AuthError.SessionExpired>()
                }
            }
        }

        test("guessing codes is cut off for the one who guesses, and for nobody else") {
            runTest {
                val server = Server()
                val guesser = server.signUp()
                val other = server.addMember()
                repeat(AuthRateBucket.ANSWER_DEVICE_SIGN_IN.perMinuteLimit) {
                    server.phoneOf(guesser).findDeviceSignIn("ABCD-2345").shouldNotBeFound()
                }

                server
                    .phoneOf(guesser)
                    .findDeviceSignIn("ABCD-2345")
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.RateLimited>()
                server.phoneOf(other).findDeviceSignIn("ABCD-2345").shouldNotBeFound()
            }
        }
    })

private val TV = DeviceInfo(deviceType = "tv", platform = "Android", deviceName = "Living Room TV")

private class Server {
    private val clock = FixedClock(Instant.parse("2026-12-25T12:00:00Z"))
    private val db = migratedTestDatabase().db
    private val sessions =
        SessionService(db, RefreshTokenHasher("x".repeat(32).toByteArray()), RefreshTokenGenerator(), clock = clock)
    private val jwt = JwtConfiguration("x".repeat(32), "listenup", "listenup-client", 15.minutes, clock)
    private val service =
        AuthServiceImpl(
            db = db,
            sessions = sessions,
            hasher = Argon2Limiter(PasswordHasher()),
            jwt = jwt,
            sessionIssuer = SessionIssuer(sessions, jwt, clock),
            clock = clock,
            settings = ServerSettingsRepository(db, default = RegistrationPolicy.OPEN),
            passwordResetService = testPasswordResetService(db, clock),
            loginRateLimiter = LoginRateLimiter(clock),
        )

    /** The public mount, as the TV reaches it. */
    val tv = service.withRemoteHost("192.168.1.20")

    fun phoneOf(session: AuthSession): AuthServiceImpl =
        service.copyWith(PrincipalProvider { UserPrincipal(session.user.id, session.sessionId, UserRole.MEMBER) })

    suspend fun signUp(): AuthSession = service.setupRoot(RegisterRequest("simon@example.com", "x".repeat(8), "Simon")).shouldSucceed()

    suspend fun addMember(): AuthSession =
        service
            .register(RegisterRequest("other@example.com", "x".repeat(8), "Other"))
            .shouldSucceed()
            .shouldBeInstanceOf<RegisterResult.Authenticated>()
            .session

    fun closeAccount(session: AuthSession) {
        val _ = db.usersQueries.markDeletedAt(deleted_at = clock.now().toEpochMilliseconds(), id = session.user.id.value)
    }
}

private fun <T> AppResult<T>.shouldSucceed(): T = shouldBeInstanceOf<AppResult.Success<T>>().data

private fun AppResult<*>.shouldNotBeFound() {
    shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<AuthError.DeviceSignInNotFound>()
}
