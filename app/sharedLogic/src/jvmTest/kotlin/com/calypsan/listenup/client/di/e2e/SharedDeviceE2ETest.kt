package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.profile.DeviceAnswer
import com.calypsan.listenup.client.data.profile.DeviceStage
import com.calypsan.listenup.client.data.profile.ProfileAccount
import com.calypsan.listenup.client.data.profile.ProfileEraser
import com.calypsan.listenup.client.data.profile.ProfileGraphs
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileRegistry
import com.calypsan.listenup.client.data.profile.ProfileUi
import com.calypsan.listenup.client.data.profile.SharedDevice
import com.calypsan.listenup.client.data.profile.profileFolder
import com.calypsan.listenup.client.di.KoinProfileAccount
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.usecase.auth.AdoptServerUseCase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import org.koin.core.KoinApplication

private const val PASSWORD = "correct-horse-battery"

/** Two people sharing one device, through the real client graphs, files and server. */
class SharedDeviceE2ETest :
    FunSpec({
        // One each: a PIN belongs to the account, so the tests would see each other's.
        lateinit var server: ProfileServer

        beforeTest {
            server = ProfileServer()
            ProfileDevice().use { device ->
                device.use(ProfileHome.Original, server.url) {
                    koin.get<AuthRepository>().setup(person("anna")).shouldBeInstanceOf<AppResult.Success<*>>()
                    koin.get<AuthRepository>().register(person("ben")).shouldBeInstanceOf<AppResult.Success<*>>()
                }
            }
        }
        afterTest { server.close() }

        test("a second person joins, both come and go by PIN, and a forgotten PIN takes the password") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                device.startAdding() shouldBe DeviceAnswer.PinNeeded(ProfileHome.Original)
                current.setPin("1111")

                device.startAdding() shouldBe DeviceAnswer.Done
                current.signIn("ben")
                device.finishSignIn().shouldBeInstanceOf<DeviceAnswer.PinNeeded>()
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                val ben = registry.last()
                current.makeShelf("Ben's")

                device.showList() shouldBe DeviceAnswer.Done
                registry.profiles().map { it.person?.email } shouldContainExactly ["anna@example.com", "ben@example.com"]
                device.open(ProfileHome.Original, "2222") shouldBe DeviceAnswer.WrongPin(triesLeft = 2)
                device.open(ProfileHome.Original, "1111") shouldBe DeviceAnswer.Done
                current.shelves() shouldNotContain "Ben's"

                device.showList()
                repeat(3) { device.open(ben, "0000") }
                device.open(ben, "2222") shouldBe DeviceAnswer.PasswordNeeded
                device
                    .openWithPassword(ben, "wrong-horse-battery")
                    .shouldBeInstanceOf<DeviceAnswer.Failed>()
                    .error
                    .shouldBeInstanceOf<AuthError.InvalidCredentials>()
                device.openWithPassword(ben, PASSWORD) shouldBe DeviceAnswer.Done
                device.choosePin("3333") shouldBe DeviceAnswer.Done
                current.shelves() shouldContain "Ben's"
            }
        }

        test("the new person starts on the first one's server, and so does whoever comes after the last one left") {
            onSharedDevice(url = null) {
                current.koin.get<AdoptServerUseCase>()(server.url, instanceId = null)
                current.signIn("anna")
                current.setPin("1111")

                device.startAdding() shouldBe DeviceAnswer.Done
                current.serverUrl() shouldBe server.url
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done

                device.signOut() shouldBe DeviceAnswer.Done
                device.remove(ProfileHome.Original) shouldBe DeviceAnswer.Done
                device.stage.value.shouldBeInstanceOf<DeviceStage.Library>()
                current.serverUrl() shouldBe server.url
            }
        }

        test("removing someone sends what they did offline first, and keeps them when it can't") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding()
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                val ben = registry.last()
                device.showList()

                url = UNREACHABLE
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
                current.changeTagline("Written on a train")
                device.showList()
                device.remove(ben) shouldBe DeviceAnswer.UnsentChanges
                registry.profiles().size shouldBe 2

                url = server.url
                device.remove(ben) shouldBe DeviceAnswer.Done
                registry.profiles().map { it.home } shouldContainExactly [ProfileHome.Original]
                SystemFileSystem.exists(profileFolder(folder, ben as ProfileHome.Own)) shouldBe false
                device.stage.value shouldBe DeviceStage.List
            }
            ProfileDevice().use { elsewhere ->
                elsewhere.use(ProfileHome.Original, server.url) {
                    signIn("ben")
                    awaitSyncedTagline("Written on a train")
                }
            }
        }

        test("the first person can leave, and nothing of theirs stays") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding()
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                device.showList()

                device.remove(ProfileHome.Original) shouldBe DeviceAnswer.Done

                registry
                    .profiles()
                    .single()
                    .person
                    ?.name shouldBe "ben"
                SystemFileSystem.exists(Path(folder, "listenup.db")) shouldBe false
                device.open(registry.last(), "2222") shouldBe DeviceAnswer.Done
                device.signOut() shouldBe DeviceAnswer.Done
                current.koin.get<AuthSession>().getRefreshToken() shouldBe null
            }
        }
    })

private suspend fun KoinApplication.serverUrl() = koin.get<ServerConfig>().getServerUrl()?.value

private suspend fun KoinApplication.setPin(pin: String) {
    koin.get<ProfilePinRepository>().setWithPassword(pin, PASSWORD) shouldBe AppResult.Success(Unit)
}

/** The app on one device, with no screens to put away. */
private class OneApp(
    private val hardware: ProfileDevice,
    var url: String?,
    scope: CoroutineScope,
) : ProfileGraphs {
    lateinit var current: KoinApplication
        private set
    val folder = Path(hardware.root.absolutePath)
    val registry = ProfileRegistry(folder)
    val device =
        SharedDevice(
            registry = registry,
            graphs = this,
            ui =
                object : ProfileUi {
                    override suspend fun leave() = Unit

                    override suspend fun enter(stage: DeviceStage) = Unit
                },
            storage = hardware.keychain,
            eraser = ProfileEraser(folder, hardware.keychain, Path(folder, "listenup.db")),
            scope = scope,
            openAtStart = ProfileHome.Original,
        )

    override suspend fun open(home: ProfileHome): ProfileAccount {
        current = hardware.open(home, url)
        current.koin.get<AuthSession>().initializeAuthState()
        return account()
    }

    override fun account() = KoinProfileAccount(current.koin)

    override suspend fun close() = hardware.close(current)
}

private suspend fun onSharedDevice(
    url: String?,
    block: suspend OneApp.() -> Unit,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    ProfileDevice().use { hardware ->
        val app = OneApp(hardware, url, scope)
        val _ = app.open(ProfileHome.Original)
        try {
            app.block()
        } finally {
            if (app.device.stage.value != DeviceStage.List) app.close()
            scope.cancel()
        }
    }
}
