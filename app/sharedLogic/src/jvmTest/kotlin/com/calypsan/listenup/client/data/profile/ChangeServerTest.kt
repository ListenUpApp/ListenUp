package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.repository.AuthSessionStore
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.InviteRepository
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.repository.VerifiedServer
import com.calypsan.listenup.client.domain.usecase.auth.AdoptServerUseCase
import com.calypsan.listenup.client.presentation.invite.ClaimInviteUiState
import com.calypsan.listenup.client.presentation.invite.ClaimInviteViewModel
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import com.calypsan.listenup.core.ServerUrl
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import kotlinx.io.files.Path

private const val NEW_ADDRESS = "http://192.168.1.77:8080"
private const val ANOTHER_ID = "i-2"
private val catsHome = ProfileHome.Own(ProfileId("cat"))

/** Storage that can't be read while [isOut], as after a restart before the first unlock. */
private class LockableStorage(
    private val disk: SecureStorage,
) : SecureStorage by disk {
    var isOut = false

    override suspend fun read(key: String): String? = readCredential(key)

    override suspend fun readCredential(key: String): String? {
        if (isOut) throw SecureStorageUnavailableException(key)
        return disk.readCredential(key)
    }
}

/** What outlives a process: the storage, and who is on the device. */
private class Shelf(
    folder: Path,
    val storage: SecureStorage = InMemorySecureStorage(),
) {
    val registry = ProfileRegistry(folder)

    /** Anna's device with everybody in [others], on [homeServer]. */
    suspend fun with(vararg others: ProfileHome.Own) =
        apply {
            for (other in others) registry.add(other, ProfilePerson("u-${other.id.value}", other.id.value, ""))
            registry.rememberServer(homeServer)
            storage.save("server_url", homeServer.url)
            storage.save("server_remote_url", checkNotNull(homeServer.remoteUrl))
            storage.save("connected_server_id", checkNotNull(homeServer.instanceId))
        }

    suspend fun everyonesServer() = [storage.read("server_url"), storage.read("connected_server_id")]
}

/** One launch of the app with the profile in [home] open, not signed in. */
private class Launch(
    private val shelf: Shelf,
    test: TestScope,
    home: ProfileHome,
) {
    private val own = ProfileSecureStorage(shelf.storage, home)
    val auth: AuthSessionStore
    val settings = SettingsRepositoryImpl(own, lazy { auth }, allowsFallback = { _, _ -> true })
    var signOuts = 0

    init {
        auth =
            AuthSessionStore(
                secureStorage = own,
                serverConfig = settings,
                instanceRepository =
                    mock<InstanceRepository> {
                        everySuspend { getServerInfo(any()) } returns AppResult.Failure(TransportError.NetworkUnavailable())
                    },
                policyStream =
                    lazyOf(
                        object : RegistrationPolicyStream {
                            override fun streamPolicy(): Flow<RegistrationPolicy> = emptyFlow()
                        },
                    ),
                scope = test.backgroundScope,
            )
    }

    private val everyone = ServerOfEveryone(shelf.registry, home, settings)
    val adoptServer = AdoptServerUseCase(settings, everyone::moveTo) { signOuts++ }

    suspend fun start() = apply { auth.initializeAuthState() }

    /** What the refusal says, or null when the server was taken. */
    suspend fun choose(
        url: String,
        instanceId: String?,
    ) = (adoptServer.choose(url, instanceId) as? AppResult.Failure)?.error
}

/** A device has one server for everybody on it, so whoever looks for another must not cost the others theirs. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChangeServerTest :
    FunSpec({
        fun shelf(storage: SecureStorage = InMemorySecureStorage()) = Shelf(Path(tempdir().absolutePath), storage)

        val homes = [homeServer.url, homeServer.instanceId]

        test("three people: whoever looks for another server and turns back finds everybody on the old one") {
            runTest {
                val shelf = shelf().with(bensHome, catsHome)
                val dana = Launch(shelf, this, ProfileHome.Own(ProfileId("dana"))).start()
                val before =
                    dana.auth.authState.value
                        .shouldBeInstanceOf<AuthState.NeedsLogin>()

                dana.auth.begin()
                dana.auth.authState.value shouldBe AuthState.NeedsServerUrl
                dana.auth.canTurnBack shouldBe true
                shelf.everyonesServer() shouldBe homes

                dana.auth.turnBack()
                dana.auth.authState.value shouldBe before
                shelf.everyonesServer() shouldBe homes
                shelf.storage.read("server_remote_url") shouldBe homeServer.remoteUrl
                for (home in [annasHome, bensHome, catsHome]) {
                    Launch(shelf, this, home)
                        .start()
                        .auth.authState.value
                        .shouldBeInstanceOf<AuthState.NeedsLogin>()
                }
            }
        }

        test("three people: another server is refused, and nobody has moved") {
            runTest {
                val shelf = shelf().with(bensHome, catsHome)
                val anna = Launch(shelf, this, annasHome).start()
                anna.auth.begin()

                anna.choose(NEW_ADDRESS, ANOTHER_ID).shouldBeInstanceOf<ServerConnectError.OthersUseAnotherServer>()

                shelf.everyonesServer() shouldBe homes
                shelf.registry.server() shouldBe homeServer
                anna.signOuts shouldBe 0
                anna.auth.turnBack()
                anna.auth.authState.value
                    .shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("three people: the same server at a new address moves them all, and whoever is added next") {
            runTest {
                val shelf = shelf().with(bensHome, catsHome)
                val anna = Launch(shelf, this, annasHome).start()
                anna.auth.begin()

                anna.choose(NEW_ADDRESS, homeServer.instanceId).shouldBeNull()

                shelf.everyonesServer() shouldBe [NEW_ADDRESS, homeServer.instanceId]
                Launch(shelf, this, bensHome).settings.getServerUrl() shouldBe ServerUrl(NEW_ADDRESS)
                shelf.registry.server() shouldBe homeServer.copy(url = NEW_ADDRESS)
                anna.signOuts shouldBe 0
            }
        }

        test("three people: a server that was installed again at their address is taken, by each of them") {
            runTest {
                val shelf = shelf().with(bensHome, catsHome)
                val old = checkNotNull(homeServer.instanceId)
                Launch(shelf, this, bensHome).settings.setLibraryServerId(old)
                val anna = Launch(shelf, this, annasHome).start()
                anna.settings.setLibraryServerId(old)
                anna.auth.begin()

                anna.choose(homeServer.url, ANOTHER_ID).shouldBeNull()

                shelf.everyonesServer() shouldBe [homeServer.url, ANOTHER_ID]
                shelf.registry.server() shouldBe KnownServer(homeServer.url, instanceId = ANOTHER_ID)
                anna.signOuts shouldBe 1

                val ben = Launch(shelf, this, bensHome)
                ben.adoptServer.catchUp()
                ben.signOuts shouldBe 1
                ben.settings.getLibraryServerId() shouldBe ANOTHER_ID
            }
        }

        test("one person takes another server, and leaves the old one only then") {
            runTest {
                val shelf = shelf().with()
                val anna = Launch(shelf, this, annasHome).start()
                anna.settings.setLibraryServerId(checkNotNull(homeServer.instanceId))
                anna.auth.begin()
                shelf.everyonesServer() shouldBe homes
                anna.signOuts shouldBe 0

                anna.choose(NEW_ADDRESS, ANOTHER_ID).shouldBeNull()

                shelf.everyonesServer() shouldBe [NEW_ADDRESS, ANOTHER_ID]
                shelf.storage.read("server_remote_url").shouldBeNull()
                anna.settings.getLibraryServerId() shouldBe ANOTHER_ID
                anna.signOuts shouldBe 1
                anna.auth.authState.value
                    .shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("an account asked for on the old server isn't waited for on another one") {
            runTest {
                val shelf = shelf().with()
                val anna = Launch(shelf, this, annasHome).start()
                anna.settings.setLibraryServerId(checkNotNull(homeServer.instanceId))
                anna.auth.savePendingRegistration("u-anna", "anna@example.com")
                anna.auth.begin()

                anna.choose(NEW_ADDRESS, ANOTHER_ID).shouldBeNull()

                Launch(shelf, this, annasHome)
                    .start()
                    .auth.authState.value
                    .shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("choosing the same server again leaves a lapsed session its library") {
            runTest {
                val shelf = shelf().with()
                shelf.storage.save("user_id", "u-anna")
                val anna = Launch(shelf, this, annasHome).start()
                val lapsed = AuthState.SessionLapsed(UserId("u-anna"))
                anna.auth.authState.value shouldBe lapsed
                anna.auth.begin()

                anna.choose(homeServer.url, homeServer.instanceId).shouldBeNull()

                anna.auth.authState.value shouldBe lapsed
            }
        }

        test("an app that is closed while somebody chooses starts on the old server") {
            runTest {
                val shelf = shelf().with(bensHome, catsHome)
                Launch(shelf, this, annasHome).start().auth.begin()

                val later = Launch(shelf, this, annasHome).start()

                later.auth.authState.value
                    .shouldBeInstanceOf<AuthState.NeedsLogin>()
                later.auth.canTurnBack shouldBe false
                shelf.everyonesServer() shouldBe homes
            }
        }

        test("a server whose id can't be told from the others' changes nothing") {
            runTest {
                val shelf = shelf().with(bensHome)
                val anna = Launch(shelf, this, annasHome).start()

                anna.choose(NEW_ADDRESS, null).shouldBeInstanceOf<ServerConnectError.VerificationFailed>()
                shelf.everyonesServer() shouldBe homes

                shelf.storage.delete("connected_server_id")
                shelf.registry.rememberServer(homeServer.copy(instanceId = null))
                anna.choose(NEW_ADDRESS, ANOTHER_ID).shouldBeInstanceOf<ServerConnectError.VerificationFailed>()

                shelf.storage.read("server_url") shouldBe homeServer.url
                anna.signOuts shouldBe 0
            }
        }

        test("the address everybody uses already is taken without an id") {
            runTest {
                val shelf = shelf().with(bensHome)

                Launch(shelf, this, annasHome).start().choose(homeServer.url, null).shouldBeNull()

                shelf.everyonesServer() shouldBe homes
                shelf.registry.server() shouldBe homeServer
            }
        }

        test("an id that storage can't read right now stops the move before anything is forgotten") {
            runTest {
                val storage = LockableStorage(InMemorySecureStorage())
                val shelf = shelf(storage).with(bensHome)
                val anna = Launch(shelf, this, annasHome).start()
                storage.isOut = true

                shouldThrow<SecureStorageUnavailableException> { anna.choose(NEW_ADDRESS, homeServer.instanceId) }

                storage.isOut = false
                shelf.everyonesServer() shouldBe homes
                shelf.registry.server() shouldBe homeServer
            }
        }

        test("a move finishes though the screen that asked for it goes as soon as the sign-in does") {
            runTest {
                val shelf = shelf().with()
                val anna = Launch(shelf, this, annasHome).start()
                anna.settings.setLibraryServerId(checkNotNull(homeServer.instanceId))
                lateinit var screen: Job
                val adoptServer =
                    AdoptServerUseCase(anna.settings) {
                        screen.cancel()
                        yield()
                    }

                screen = launch { val _ = adoptServer.choose(NEW_ADDRESS, ANOTHER_ID) }
                screen.join()

                shelf.everyonesServer() shouldBe [NEW_ADDRESS, ANOTHER_ID]
            }
        }

        test("an invite to another server is refused while others are on the device, before its code is looked up") {
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                runTest {
                    val shelf = shelf().with(bensHome, catsHome)
                    val anna = Launch(shelf, this, annasHome).start()
                    val invites = mock<InviteRepository>()
                    val instances =
                        mock<InstanceRepository> {
                            everySuspend { findReachableUrl(any()) } returns NEW_ADDRESS
                            everySuspend { verifyServer(any()) } returns
                                AppResult.Success(VerifiedServer(serverInfo(ANOTHER_ID), NEW_ADDRESS))
                        }
                    val invite = ClaimInviteViewModel(invites, anna.settings, instances, anna.auth, anna.adoptServer)

                    invite.start(serverUrl = NEW_ADDRESS, code = "ABC123")
                    invite.onConfirmServer()

                    invite.state.value shouldBe
                        ClaimInviteUiState.Error(ServerConnectError.OthersUseAnotherServer().message)
                    verifySuspend(VerifyMode.not) { invites.lookupInvite(any()) }
                    shelf.everyonesServer() shouldBe homes
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    })

private fun serverInfo(id: String) =
    ServerInfo(
        name = "Test",
        version = "1.0.0",
        apiVersion = "v1",
        setupRequired = false,
        registrationPolicy = RegistrationPolicy.CLOSED,
        instanceId = id,
    )
