package com.calypsan.listenup.client.profile

import com.calypsan.listenup.api.ProfileService
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.ProfileError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.profile.PinAnswer
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.repository.ProfilePinRepositoryImpl
import com.calypsan.listenup.client.data.sync.testing.testAuth
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.server.api.createProfileService
import com.calypsan.listenup.server.api.profileServiceScopedTo
import com.calypsan.listenup.server.auth.Argon2Limiter
import com.calypsan.listenup.server.auth.PasswordHasher
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.RefreshTokenGenerator
import com.calypsan.listenup.server.auth.RefreshTokenHasher
import com.calypsan.listenup.server.auth.SessionService
import com.calypsan.listenup.server.db.DatabaseConfig
import com.calypsan.listenup.server.db.DatabaseFactory
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase as ServerSqlDatabase
import com.calypsan.listenup.server.media.ImageStore
import com.calypsan.listenup.server.plugins.JWT_PROVIDER
import com.calypsan.listenup.server.plugins.userPrincipalOrNull
import com.calypsan.listenup.server.routes.AVATAR_MAX_BYTES
import com.calypsan.listenup.server.rpcguard.guard
import com.calypsan.listenup.server.services.PublicProfileMaintainer
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.PublicProfileRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.io.files.Path as IoPath
import kotlinx.rpc.krpc.ktor.client.installKrpc
import kotlinx.rpc.krpc.ktor.client.rpc
import kotlinx.rpc.krpc.ktor.client.rpcConfig
import kotlinx.rpc.krpc.ktor.server.Krpc as ServerKrpc
import kotlinx.rpc.krpc.ktor.server.rpc as serverRpc
import kotlinx.rpc.krpc.serialization.json.json as krpcJson
import kotlinx.rpc.withService

private const val PASSWORD = "correct-pass"

/** One person's PIN on two of their devices, against the real server over the real transport. */
class ProfilePinE2ETest :
    FunSpec({
        test("a PIN set on one device opens the profile on the other, and changing it there retires the old one") {
            withPinServer { connect ->
                val phone = Device(connect())
                val tablet = Device(connect())

                phone.pins.setWithPassword("4071", PASSWORD) shouldBe AppResult.Success(Unit)
                phone.lock.tryPin("4071") shouldBe PinAnswer.Right
                tablet.lock.tryPin("4071") shouldBe PinAnswer.NoPin

                tablet.pins.refresh() shouldBe AppResult.Success(Unit)
                tablet.lock.tryPin("4071") shouldBe PinAnswer.Right

                tablet.pins.change(currentPin = "4071", newPin = "2222") shouldBe AppResult.Success(Unit)
                // Not told yet, so the old one still works there: a device checks offline.
                phone.lock.tryPin("4071") shouldBe PinAnswer.Right

                phone.pins.refresh() shouldBe AppResult.Success(Unit)
                phone.lock.tryPin("4071") shouldBe PinAnswer.Wrong(triesLeft = 2)
                phone.lock.tryPin("2222") shouldBe PinAnswer.Right
            }
        }

        test("a wrong current PIN or password changes neither the account nor the device") {
            withPinServer { connect ->
                val phone = Device(connect())
                phone.pins.setWithPassword("4071", PASSWORD) shouldBe AppResult.Success(Unit)

                phone.pins
                    .change(currentPin = "1111", newPin = "2222")
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<ProfileError.WrongPin>()
                phone.pins
                    .setWithPassword("2222", "wrong-pass")
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<ProfileError.WrongPassword>()

                phone.lock.tryPin("4071") shouldBe PinAnswer.Right
                phone.pins.refresh() shouldBe AppResult.Success(Unit)
                phone.lock.tryPin("4071") shouldBe PinAnswer.Right
            }
        }

        test("someone locked out gets back in with their password and a new PIN") {
            withPinServer { connect ->
                val phone = Device(connect())
                phone.pins.setWithPassword("4071", PASSWORD) shouldBe AppResult.Success(Unit)
                repeat(3) { val _ = phone.lock.tryPin("1111") }
                phone.lock.tryPin("4071") shouldBe PinAnswer.PasswordNeeded

                phone.pins.setWithPassword("2222", PASSWORD) shouldBe AppResult.Success(Unit)

                phone.lock.tryPin("2222") shouldBe PinAnswer.Right
            }
        }

        test("a server without PINs is never asked for one") {
            withPinServer { connect ->
                val phone = Device(connect())
                phone.pins.setWithPassword("4071", PASSWORD) shouldBe AppResult.Success(Unit)
                val onOldServer = Device(connect(), supportsPins = false)

                onOldServer.pins.refresh() shouldBe AppResult.Success(Unit)

                onOldServer.lock.tryPin("4071") shouldBe PinAnswer.NoPin
            }
        }
    })

private class Device(
    service: ProfileService,
    supportsPins: Boolean = true,
) {
    val lock = ProfilePinLock(InMemorySecureStorage())
    val pins =
        ProfilePinRepositoryImpl(
            channel = RpcChannel.forTest(service),
            lock = lock,
            serverSupport =
                object : ServerSupport {
                    override val isKnown = true

                    override fun supports(feature: ServerFeature) = supportsPins

                    override fun observe(feature: ServerFeature): Flow<Boolean> = flowOf(supportsPins)
                },
        )
}

/** Runs [block] against a server with one account, whose password is [PASSWORD]. Each `connect()` is another device. */
private suspend fun withPinServer(block: suspend (connect: () -> ProfileService) -> Unit) {
    val file = Files.createTempFile("listenup-pin-e2e-", ".db").toFile().apply { deleteOnExit() }
    val driver = DatabaseFactory.init(DatabaseConfig(jdbcUrl = "jdbc:sqlite:${file.absolutePath}")).sqlDriver
    val hasher = PasswordHasher()
    driver.execute(
        null,
        "INSERT INTO users(id, email, email_normalized, password_hash, role, display_name, status, created_at, updated_at) " +
            "VALUES ('u1', 'u1@example.com', 'u1@example.com', '${hasher.hash(PASSWORD)}', 'MEMBER', 'u1', 'ACTIVE', 1, 1)",
        0,
    )
    val sql = ServerSqlDatabase(driver)
    val service =
        createProfileService(
            sql = sql,
            argon2Limiter = Argon2Limiter(hasher),
            publicProfileMaintainer = PublicProfileMaintainer(sql, PublicProfileRepository(sql, ChangeBus(), SyncRegistry())),
            imageStore = ImageStore(IoPath(Files.createTempDirectory("pin-e2e-avatars").toString()), AVATAR_MAX_BYTES),
            sessions = SessionService(sql, RefreshTokenHasher("x".repeat(32).toByteArray()), RefreshTokenGenerator()),
        )
    testApplication {
        application {
            install(Authentication) { testAuth(defaultUserId = "u1") }
            install(ServerKrpc)
            routing {
                authenticate(JWT_PROVIDER) {
                    serverRpc("/api/rpc/authed") {
                        rpcConfig { serialization { krpcJson(contractJson) } }
                        registerService<ProfileService> {
                            val caller = call.userPrincipalOrNull() ?: error("auth wall regression")
                            guard(profileServiceScopedTo(service, PrincipalProvider { caller }))
                        }
                    }
                }
            }
        }
        val client = createClient { installKrpc() }
        block {
            client
                .rpc("ws://localhost/api/rpc/authed") {
                    rpcConfig { serialization { krpcJson(contractJson) } }
                }.withService<ProfileService>()
        }
    }
}
