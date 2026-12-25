package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.uuid.Uuid

private const val PIN = "4071"
private const val PASSWORD = "correct-pass"
private val ben = ProfileHome.Own(ProfileId("ben"))
private val anna = ProfileHome.Original
private val annaHerself = ProfilePerson("u-anna", "Anna", "anna@example.com")
private val benHimself = ProfilePerson("u-ben", "Ben", "ben@example.com")
private val homeServer =
    KnownServer(url = "http://192.168.1.20:8080", remoteUrl = "https://books.example", instanceId = "i-1", takesNewAccounts = true)
private val cat = ProfilePerson("u-cat", "Cat", "cat@example.com")

class SharedDeviceTest :
    FunSpec({
        context("the profile list") {
            test("going to it closes the library, and a restart shows it again") {
                runTest {
                    val app = App(this).shared()

                    app.device.showList() shouldBe DeviceAnswer.Done

                    app.steps shouldContainExactly ["leave", "close anna", "enter List"]
                    app.device.stage.value shouldBe DeviceStage.List
                    app.registry.atStart() shouldBe null
                }
            }

            test("it knows who was just listening by name") {
                runTest {
                    val app = App(this)

                    app.device.showList()

                    app.registry
                        .profiles()
                        .single()
                        .person shouldBe annaHerself
                }
            }

            test("the right PIN opens a library, and only then") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.steps.clear()

                    app.device.open(ben, "1111") shouldBe DeviceAnswer.WrongPin(triesLeft = 2)
                    app.steps.shouldBeEmpty()

                    app.device.open(ben, PIN) shouldBe DeviceAnswer.Done
                    app.steps shouldContainExactly ["open ben", "enter Library"]
                    app.device.stage.value shouldBe DeviceStage.Library(ben)
                }
            }

            test("with no PIN on this device a profile asks for the password, and never just opens") {
                runTest {
                    val app = App(this).shared()
                    app.lock(ben).forget()
                    app.device.showList()

                    app.device.open(ben, PIN) shouldBe DeviceAnswer.PasswordNeeded
                    app.current shouldBe null
                }
            }

            test("while secure storage is away nothing opens") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.storage.isUnavailable = true

                    app.device.open(ben, PIN) shouldBe DeviceAnswer.CantTell
                    app.current shouldBe null
                }
            }

            test("nobody's profile opens while someone's library is on screen") {
                runTest {
                    val app = App(this).shared()

                    app.device.open(ben, PIN) shouldBe DeviceAnswer.NotNow
                    app.steps.shouldBeEmpty()
                }
            }

            test("two people tapping at once never have two libraries open") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()

                    [async { app.device.open(ben, PIN) }, async { app.device.open(anna, PIN) }].awaitAll() shouldBe
                        [DeviceAnswer.Done, DeviceAnswer.NotNow]
                }
            }
        }

        context("a profile that fails") {
            test("won't open: the list shows, the others work, and trying again may succeed") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.onOpen = { if (it == ben) error("its database is broken") }

                    app.device.open(ben, PIN) shouldBe DeviceAnswer.WontOpen
                    app.current shouldBe null
                    app.device.stage.value shouldBe DeviceStage.List
                    app.listed(ben).isBroken shouldBe false

                    app.device.open(ben, PIN) shouldBe DeviceAnswer.WontOpen
                    app.listed(ben).isBroken shouldBe true

                    app.device.open(anna, PIN) shouldBe DeviceAnswer.Done
                    app.device.showList()
                    app.onOpen = {}
                    app.device.open(ben, PIN) shouldBe DeviceAnswer.Done
                    app.listed(ben).isBroken shouldBe false
                }
            }

            test("a timeout while opening counts as not opening") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.onOpen = { withTimeout(10) { delay(1_000) } }

                    app.device.open(ben, PIN) shouldBe DeviceAnswer.WontOpen
                }
            }

            test("won't close: the app stops and nothing else opens") {
                runTest {
                    val app = App(this).shared()
                    app.onClose = { error("it would not close") }

                    val asked = launch { val _ = app.device.showList() }
                    advanceUntilIdle()

                    app.uncaught.single().message shouldBe "it would not close"
                    app.steps shouldContainExactly ["leave", "close anna"]
                    asked.cancel()
                }
            }

            test("its owner signing in again takes its place in the list, not a second one") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.onOpen = { if (it == ben) error("its database is broken") }
                    repeat(2) { app.device.open(ben, PIN) }

                    app.device.startAdding() shouldBe DeviceAnswer.Done
                    app.signsIn(benHimself, accountPin = PIN)
                    app.device.finishSignIn() shouldBe DeviceAnswer.Done

                    app.registry.profiles().map { it.person?.name } shouldContainExactly ["Anna", "Ben"]
                    app.registry.profiles().map { it.home } shouldNotContain ben
                }
            }
        }

        context("a forgotten PIN") {
            test("the account's password and a new PIN open the profile") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    repeat(3) { app.device.open(ben, "1111") }
                    app.device.open(ben, PIN) shouldBe DeviceAnswer.PasswordNeeded

                    app.device.openWithPassword(ben, PASSWORD) shouldBe DeviceAnswer.Done
                    app.device.stage.value shouldBe DeviceStage.SigningIn(ben)
                    app.registry.atStart() shouldBe null
                    app.device.choosePin("2222") shouldBe DeviceAnswer.Done

                    app.device.stage.value shouldBe DeviceStage.Library(ben)
                    app.device.showList()
                    app.device.open(ben, "2222") shouldBe DeviceAnswer.Done
                }
            }

            test("a wrong password opens nothing, and says why") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()

                    app.device
                        .openWithPassword(ben, "wrong-pass")
                        .shouldBeInstanceOf<DeviceAnswer.Failed>()
                        .error
                        .shouldBeInstanceOf<AuthError.InvalidCredentials>()
                    app.current shouldBe null
                    app.device.stage.value shouldBe DeviceStage.List
                }
            }

            test("a password from someone who gave up proves nothing for the next one") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.device.openWithPassword(ben, PASSWORD)
                    app.device.cancelSignIn()
                    app.device.startAdding()
                    app.signsIn(cat).typedPassword = null

                    app.device.choosePin("2222").shouldBeInstanceOf<DeviceAnswer.PasswordNeeded>()
                }
            }

            test("the password alone is not enough: going on without a new PIN is refused") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.device.openWithPassword(ben, PASSWORD)

                    app.device.finishSignIn() shouldBe DeviceAnswer.PinNeeded(ben)
                    app.device.cancelSignIn() shouldBe DeviceAnswer.Done

                    app.current shouldBe null
                    app.registry.profiles().size shouldBe 2
                    app.accounts.getValue("ben").signedOut shouldBe false
                }
            }
        }

        context("adding someone") {
            test("whoever is here needs a PIN first, and nothing closes until they have one") {
                runTest {
                    val app = App(this)

                    app.device.startAdding() shouldBe DeviceAnswer.PinNeeded(anna)
                    app.steps.shouldBeEmpty()
                }
            }

            test("a PIN made on another device counts") {
                runTest {
                    val app = App(this)
                    app.accounts.getValue("anna").accountPin = PIN

                    app.device.startAdding() shouldBe DeviceAnswer.Done
                }
            }

            test("the new person signs in, makes a PIN and lands in their own library") {
                runTest {
                    val app = App(this).shared()

                    app.device.startAdding() shouldBe DeviceAnswer.Done
                    app.device.stage.value
                        .shouldBeInstanceOf<DeviceStage.SigningIn>()
                    app.steps shouldNotContain "enter Library"
                    app.device.finishSignIn() shouldBe DeviceAnswer.NotNow

                    app.signsIn(cat)
                    app.device.finishSignIn().shouldBeInstanceOf<DeviceAnswer.PinNeeded>()
                    app.registry.profiles().size shouldBe 2
                    app.device.choosePin("2222") shouldBe DeviceAnswer.Done

                    app.registry.profiles().map { it.person?.name } shouldContainExactly ["Anna", "Ben", "Cat"]
                    app.device.stage.value shouldBe DeviceStage.Library(app.registry.last())
                    app.registry.atStart() shouldBe null
                }
            }

            test("the new person starts on the server the last library was on, even after a restart") {
                runTest {
                    val app = App(this).shared()
                    app.accounts.getValue("anna").onServer = homeServer
                    app.device.showList()

                    val restarted = app.restarted()
                    restarted.device.server() shouldBe homeServer
                    restarted.device.startAdding() shouldBe DeviceAnswer.Done

                    restarted.account().server() shouldBe homeServer
                }
            }

            test("the password they signed in with proves their new PIN, so nobody asks for it twice") {
                runTest {
                    val app = App(this).shared()
                    app.device.startAdding()
                    val account = app.signsIn(cat)
                    account.typedPassword = PASSWORD

                    app.device.choosePin("2222") shouldBe DeviceAnswer.Done

                    account.pinProvenBy shouldBe PASSWORD
                }
            }

            test("changing one's mind leaves nothing of the new person, and the first one behind their PIN") {
                runTest {
                    val app = App(this).shared()
                    app.device.startAdding()
                    val home = checkNotNull(app.registry.joining())
                    app.signsIn(cat)

                    app.device.cancelSignIn() shouldBe DeviceAnswer.Done

                    app.accounts.getValue(home.id.value).signedOut shouldBe true
                    SystemFileSystem.exists(profileFolder(app.folder, home)) shouldBe false
                    app.registry.joining() shouldBe null
                    app.registry.profiles().size shouldBe 2
                    app.device.stage.value shouldBe DeviceStage.List
                    app.device.open(anna, "1111") shouldBe DeviceAnswer.WrongPin(triesLeft = 2)
                }
            }

            test("someone already here is sent to their own profile, and the second sign-in ends") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.device.open(ben, PIN)
                    app.device.showList()
                    app.device.startAdding()
                    val home = checkNotNull(app.registry.joining())
                    app.signsIn(benHimself, accountPin = PIN)

                    app.device.finishSignIn() shouldBe DeviceAnswer.AlreadyHere(ben)

                    app.accounts.getValue(home.id.value).signedOut shouldBe true
                    app.registry.profiles().size shouldBe 2
                    app.device.stage.value shouldBe DeviceStage.List
                }
            }

            test("when the account can't be asked about its PIN, they wait where they are") {
                runTest {
                    val app = App(this).shared()
                    app.device.startAdding()
                    app.signsIn(cat).offline = true

                    app.device.finishSignIn().shouldBeInstanceOf<DeviceAnswer.Failed>()
                    app.device.stage.value
                        .shouldBeInstanceOf<DeviceStage.SigningIn>()
                }
            }

            test("an app stopped half way starts on the list, with the half-made profile gone") {
                runTest {
                    val app = App(this).shared()
                    app.device.startAdding()
                    val home = checkNotNull(app.registry.joining())

                    val restarted = app.restarted()
                    restarted.registry.atStart() shouldBe null
                    restarted.device.tidyUp()

                    SystemFileSystem.exists(profileFolder(app.folder, home)) shouldBe false
                    restarted.registry.joining() shouldBe null
                    restarted.registry.atStart() shouldBe null
                }
            }

            test("an app stopped just as they were let in keeps their profile") {
                runTest {
                    val app = App(this).shared()
                    app.device.startAdding()
                    val home = checkNotNull(app.registry.joining())
                    app.registry.add(home, cat)

                    val restarted = app.restarted()
                    restarted.device.tidyUp()

                    restarted.registry.profiles().map { it.home } shouldContainExactly [anna, ben, home]
                    SystemFileSystem.exists(profileFolder(app.folder, home)) shouldBe true
                }
            }
        }

        context("leaving") {
            test("signing out takes one person off the device and shows the list, even for one person left") {
                runTest {
                    val app = App(this).shared()

                    app.device.signOut() shouldBe DeviceAnswer.Done

                    app.accounts.getValue("anna").signedOut shouldBe true
                    app.registry.profiles().map { it.home } shouldContainExactly [ben]
                    app.device.stage.value shouldBe DeviceStage.List
                    app.registry.atStart() shouldBe null
                    app.lock(anna).isSet() shouldBe false
                    app.device.open(ben, PIN) shouldBe DeviceAnswer.Done
                    app.registry.atStart() shouldBe ben
                }
            }

            test("once the last person is gone the device starts afresh, with nobody signed in") {
                runTest {
                    val app = App(this).shared()
                    app.device.signOut()
                    app.device.open(ben, PIN)

                    app.device.signOut() shouldBe DeviceAnswer.Done

                    val fresh = app.registry.profiles().single()
                    fresh.person shouldBe null
                    fresh.home shouldNotBe ben
                    app.device.stage.value shouldBe DeviceStage.Library(fresh.home)
                    app.registry.atStart() shouldBe fresh.home
                }
            }

            test("anyone can remove someone from the list, with no PIN and no library shown") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.steps.clear()

                    app.device.remove(ben) shouldBe DeviceAnswer.Done

                    app.steps shouldNotContain "enter Library"
                    app.accounts.getValue("ben").signedOut shouldBe true
                    app.registry.profiles().map { it.home } shouldContainExactly [anna]
                    SystemFileSystem.exists(profileFolder(app.folder, ben)) shouldBe false
                    app.registry.atStart() shouldBe null
                }
            }

            test("listening that can't be sent stops a removal, unless it is confirmed") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.accounts.getValue("ben").unsent = true

                    app.device.remove(ben) shouldBe DeviceAnswer.UnsentChanges
                    app.registry.profiles().size shouldBe 2
                    app.current shouldBe null

                    app.device.remove(ben, evenIfUnsent = true) shouldBe DeviceAnswer.Done
                    app.registry.profiles().size shouldBe 1
                }
            }

            test("a profile that won't open can still be removed, once confirmed") {
                runTest {
                    val app = App(this).shared()
                    app.device.showList()
                    app.onOpen = { if (it == ben) error("its database is broken") }

                    app.device.remove(ben) shouldBe DeviceAnswer.UnsentChanges
                    app.device.remove(ben, evenIfUnsent = true) shouldBe DeviceAnswer.Done
                    app.registry.profiles().size shouldBe 1
                }
            }
        }

        test("the screen that asked can go away and the change still finishes") {
            runTest {
                val app = App(this).shared()
                val screen = launch { val _ = app.device.showList() }
                app.onLeave = { screen.cancel() }

                advanceUntilIdle()

                app.steps.last() shouldBe "enter List"
            }
        }
    })

private val ProfileHome.name get() = if (this is ProfileHome.Own) id.value else "anna"

/** A process, Anna's library open at first, recording what happens to it. */
private class App(
    private val test: TestScope,
    val folder: Path =
        Path(SystemTemporaryDirectory, "device-${Uuid.random()}").also { SystemFileSystem.createDirectories(it) },
    val storage: InMemorySecureStorage = InMemorySecureStorage(),
    private val opensAtStart: ProfileHome? = anna,
) : ProfileGraphs,
    ProfileUi {
    val steps = mutableListOf<String>()
    val uncaught = mutableListOf<Throwable>()
    var onOpen: suspend (ProfileHome) -> Unit = {}
    var onLeave: () -> Unit = {}
    var onClose: () -> Unit = {}
    var current: ProfileHome? = opensAtStart
        private set
    val accounts = mutableMapOf<String, FakeAccount>()
    val registry = ProfileRegistry(folder)
    val device =
        SharedDevice(
            registry = registry,
            graphs = this,
            ui = this,
            storage = storage,
            eraser = ProfileEraser(folder, storage, Path(folder, "listenup.db")),
            scope =
                CoroutineScope(
                    SupervisorJob() + StandardTestDispatcher(test.testScheduler) +
                        CoroutineExceptionHandler { _, e -> uncaught += e },
                ),
            openAtStart = opensAtStart,
        )

    init {
        accounts["anna"] = FakeAccount(lock(anna), annaHerself)
        accounts["ben"] = FakeAccount(lock(ben), benHimself)
    }

    /** Ben is here as well, and both have a PIN. */
    suspend fun shared() =
        apply {
            registry.add(ben, benHimself)
            SystemFileSystem.createDirectories(profileFolder(folder, ben))
            [anna, ben].forEach { lock(it).keep(newPinRecord(PIN)) }
        }

    fun restarted() = App(test, folder, storage, opensAtStart = registry.atStart())

    fun lock(home: ProfileHome) = ProfilePinLock(ProfileSecureStorage(storage, home))

    fun listed(home: ProfileHome) = registry.profiles().first { it.home == home }

    /** The sign-in screens sign [person] in to whatever is open. */
    fun signsIn(
        person: ProfilePerson,
        accountPin: String? = null,
    ) = accounts.getValue(checkNotNull(current).name).also { account ->
        account.signedIn = person
        account.accountPin = accountPin
    }

    override suspend fun open(home: ProfileHome): ProfileAccount {
        check(current == null) { "two profiles open at once" }
        current = home
        steps += "open ${home.name}"
        onOpen(home)
        if (home is ProfileHome.Own) SystemFileSystem.createDirectories(profileFolder(folder, home))
        return accounts.getOrPut(home.name) { FakeAccount(lock(home), null) }
    }

    override fun account() = accounts.getValue(checkNotNull(current).name)

    override suspend fun close() {
        steps += "close ${checkNotNull(current).name}"
        onClose()
        delay(5)
        current = null
    }

    override suspend fun leave() {
        steps += "leave"
        onLeave()
    }

    override suspend fun enter(stage: DeviceStage) {
        steps +=
            when (stage) {
                is DeviceStage.Library -> "enter Library"
                DeviceStage.List -> "enter List"
                is DeviceStage.SigningIn -> "enter SigningIn"
                DeviceStage.Moving -> "enter Moving"
            }
    }
}

private class FakeAccount(
    private val lock: ProfilePinLock,
    var signedIn: ProfilePerson?,
) : ProfileAccount {
    var accountPin: String? = null
    var unsent = false
    var offline = false
    var signedOut = false
    var onServer: KnownServer? = null
    var typedPassword: String? = PASSWORD
    var pinProvenBy: String? = null

    override suspend fun person() = signedIn

    override suspend fun server() = onServer

    override suspend fun startOn(server: KnownServer) {
        onServer = server
    }

    override fun holdTypedPassword() = Unit

    override fun typedPassword() = typedPassword

    override suspend fun signIn(
        email: String,
        password: String,
    ): AppResult<Unit> =
        if (email == signedIn?.email && password == PASSWORD) {
            AppResult.Success(Unit)
        } else {
            AppResult.Failure(AuthError.InvalidCredentials())
        }

    override suspend fun refreshPin(): AppResult<Unit> {
        if (offline) return AppResult.Failure(TransportError.NetworkUnavailable())
        accountPin?.let { lock.keep(newPinRecord(it)) }
        return AppResult.Success(Unit)
    }

    override suspend fun setPin(
        pin: String,
        password: String,
    ): AppResult<Unit> {
        accountPin = pin
        pinProvenBy = password
        lock.keep(newPinRecord(pin))
        return AppResult.Success(Unit)
    }

    override suspend fun sendUnsent() = !unsent

    override suspend fun signOut() {
        signedOut = true
    }
}
