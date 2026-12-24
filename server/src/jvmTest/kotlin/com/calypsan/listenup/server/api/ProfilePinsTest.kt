package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.profile.PinProof
import com.calypsan.listenup.api.dto.profile.PinRecord
import com.calypsan.listenup.api.dto.profile.SetPinRequest
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.ProfileError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.SyncControl
import com.calypsan.listenup.server.auth.Argon2Limiter
import com.calypsan.listenup.server.auth.AuthRateBucket
import com.calypsan.listenup.server.auth.LoginRateLimiter
import com.calypsan.listenup.server.auth.PasswordHasher
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.RefreshTokenGenerator
import com.calypsan.listenup.server.auth.RefreshTokenHasher
import com.calypsan.listenup.server.auth.SessionService
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.io.hashBytesSha256
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.testing.FixedClock
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.noOpPublicProfileMaintainer
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.tempAvatarImageStore
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant

private const val PASSWORD = "correct-pass"
private val clock = FixedClock(Instant.fromEpochMilliseconds(1_700_000_000_000L))

/** A device's half: the key a PIN gave it, and the record it sends. */
private class DevicePin(
    digit: String,
) {
    val key = digit.repeat(PinRecord.KEY_BYTES * 2)
    val record = PinRecord(salt = "5a".repeat(PinRecord.SALT_BYTES), iterations = 50_000, verifier = hashBytesSha256(key.hexToByteArray()))
    val proof = PinProof.CurrentPin(key)
}

private val firstPin = DevicePin("1")
private val otherPin = DevicePin("2")
private val byPassword = PinProof.AccountPassword(PASSWORD)

class ProfilePinsTest :
    FunSpec({
        lateinit var passwordHash: String
        beforeSpec { passwordHash = PasswordHasher().hash(PASSWORD) }

        fun SqlTestDatabases.seed(userId: String) {
            sql.seedTestUser(userId)
            val _ = sql.usersQueries.updatePasswordHash(password_hash = passwordHash, id = userId)
        }

        fun SqlTestDatabases.service(
            userId: String?,
            bus: ChangeBus? = null,
        ): ProfileServiceImpl {
            val argon2 = Argon2Limiter(PasswordHasher())
            return ProfileServiceImpl(
                sql = sql,
                argon2Limiter = argon2,
                publicProfileMaintainer = sql.noOpPublicProfileMaintainer(),
                imageStore = tempAvatarImageStore(),
                sessions = SessionService(sql, RefreshTokenHasher("x".repeat(32).toByteArray()), RefreshTokenGenerator()),
                pins = ProfilePins(sql, argon2, clock, LoginRateLimiter(clock), bus),
            ).copyWith(
                PrincipalProvider {
                    userId?.let { UserPrincipal(UserId(it), SessionId("s-$it"), UserRole.MEMBER) }
                },
            )
        }

        test("an account starts without a PIN, and the password gives it one") {
            withSqlDatabase {
                seed("u1")
                runTest {
                    service("u1").getMyPin() shouldBe AppResult.Success(null)

                    service("u1").setMyPin(SetPinRequest(firstPin.record, byPassword)) shouldBe AppResult.Success(Unit)

                    service("u1").getMyPin() shouldBe AppResult.Success(firstPin.record)
                }
            }
        }

        test("the current PIN changes it, and stops working once it has") {
            withSqlDatabase {
                seed("u1")
                runTest {
                    service("u1").setMyPin(SetPinRequest(firstPin.record, byPassword))

                    service("u1").setMyPin(SetPinRequest(otherPin.record, firstPin.proof)) shouldBe AppResult.Success(Unit)

                    service("u1").getMyPin() shouldBe AppResult.Success(otherPin.record)
                    service("u1").setMyPin(SetPinRequest(firstPin.record, firstPin.proof)).refusal<ProfileError.WrongPin>()
                }
            }
        }

        test("a wrong password or a wrong PIN changes nothing") {
            withSqlDatabase {
                seed("u1")
                runTest {
                    service("u1").setMyPin(SetPinRequest(firstPin.record, byPassword))

                    service("u1")
                        .setMyPin(SetPinRequest(otherPin.record, PinProof.AccountPassword("wrong-pass")))
                        .refusal<ProfileError.WrongPassword>()
                    service("u1").setMyPin(SetPinRequest(otherPin.record, otherPin.proof)).refusal<ProfileError.WrongPin>()

                    service("u1").getMyPin() shouldBe AppResult.Success(firstPin.record)
                }
            }
        }

        test("what an open session can read back is not proof of the PIN") {
            withSqlDatabase {
                seed("u1")
                runTest {
                    service("u1").setMyPin(SetPinRequest(firstPin.record, byPassword))

                    val replayed = PinProof.CurrentPin(firstPin.record.verifier)

                    service("u1").setMyPin(SetPinRequest(otherPin.record, replayed)).refusal<ProfileError.WrongPin>()
                }
            }
        }

        test("a first PIN can't be set by claiming to know the current one") {
            withSqlDatabase {
                seed("u1")
                runTest {
                    service("u1").setMyPin(SetPinRequest(firstPin.record, firstPin.proof)).refusal<ProfileError.WrongPin>()

                    service("u1").getMyPin() shouldBe AppResult.Success(null)
                }
            }
        }

        test("each account has its own PIN, and nobody signed in has none") {
            withSqlDatabase {
                seed("u1")
                seed("u2")
                runTest {
                    service("u1").setMyPin(SetPinRequest(firstPin.record, byPassword))

                    service("u2").getMyPin() shouldBe AppResult.Success(null)
                    service("u2").setMyPin(SetPinRequest(otherPin.record, firstPin.proof)).refusal<ProfileError.WrongPin>()
                    service(null).getMyPin().refusal<AuthError.PermissionDenied>()
                    service(null).setMyPin(SetPinRequest(otherPin.record, byPassword)).refusal<AuthError.PermissionDenied>()
                }
            }
        }

        test("guessing is slowed down, whichever proof is guessed") {
            withSqlDatabase {
                seed("u1")
                runTest {
                    val service = service("u1")
                    repeat(AuthRateBucket.SET_PIN.perMinuteLimit) {
                        service.setMyPin(SetPinRequest(otherPin.record, otherPin.proof)).refusal<ProfileError.WrongPin>()
                    }

                    service.setMyPin(SetPinRequest(otherPin.record, otherPin.proof)).refusal<AuthError.RateLimited>()
                    service.setMyPin(SetPinRequest(otherPin.record, byPassword)).refusal<AuthError.RateLimited>()
                }
            }
        }

        test("a change tells that person's devices to look again") {
            withSqlDatabase {
                seed("u1")
                runTest {
                    val bus = ChangeBus()
                    val nudge = async { bus.subscribeControl().first() }
                    testScheduler.runCurrent()

                    service("u1", bus).setMyPin(SetPinRequest(firstPin.record, byPassword))

                    nudge.await().userId shouldBe "u1"
                    nudge.await().control shouldBe SyncControl.PreferencesChanged
                }
            }
        }
    })

private inline fun <reified E : Any> AppResult<*>.refusal() = shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<E>()
