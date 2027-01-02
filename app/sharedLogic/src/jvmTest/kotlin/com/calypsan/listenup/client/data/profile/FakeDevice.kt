package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.dto.profile.PinRecord
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.uuid.Uuid

internal const val DEVICE_PIN = "4071"
internal const val DEVICE_PASSWORD = "correct-pass"
internal val bensHome = ProfileHome.Own(ProfileId("ben"))
internal val annasHome = ProfileHome.Original
internal val annaHerself = ProfilePerson("u-anna", "Anna", "anna@example.com")
internal val benHimself = ProfilePerson("u-ben", "Ben", "ben@example.com")
internal val homeServer =
    KnownServer(
        url = "http://192.168.1.20:8080",
        remoteUrl = "https://books.example",
        instanceId = "i-1",
        takesNewAccounts = true,
    )
internal val cat = ProfilePerson("u-cat", "Cat", "cat@example.com")

private val ProfileHome.name get() = if (this is ProfileHome.Own) id.value else "anna"

/** A process, Anna's library open at first, recording what happens to it. */
internal class FakeDevice(
    private val test: TestScope,
    val folder: Path =
        Path(SystemTemporaryDirectory, "device-${Uuid.random()}").also { SystemFileSystem.createDirectories(it) },
    val storage: InMemorySecureStorage = InMemorySecureStorage(),
    private val opensAtStart: ProfileHome? = annasHome,
    private val alwaysAsks: Boolean = false,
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

    /** The address in the device's storage, which every profile sees. */
    var deviceServer: KnownServer? = null
    val device =
        SharedDevice(
            registry = registry,
            graphs = this,
            ui = this,
            storage = storage,
            eraser = ProfileEraser(folder, storage, Path(folder, "listenup.db")),
            photos = ProfilePhotos(folder, registry),
            scope =
                CoroutineScope(
                    SupervisorJob() + StandardTestDispatcher(test.testScheduler) +
                        CoroutineExceptionHandler { _, e -> uncaught += e },
                ),
            openAtStart = opensAtStart,
            alwaysAsks = alwaysAsks,
        )

    init {
        accounts["anna"] = FakeAccount(lock(annasHome), annaHerself)
        accounts["ben"] = FakeAccount(lock(bensHome), benHimself)
    }

    /** Ben is here as well, and both have a DEVICE_PIN. */
    suspend fun shared() =
        apply {
            registry.add(bensHome, benHimself)
            SystemFileSystem.createDirectories(profileFolder(folder, bensHome))
            [annasHome, bensHome].forEach { lock(it).keep(newPinRecord(DEVICE_PIN)) }
        }

    fun restarted(alwaysAsks: Boolean = this.alwaysAsks) =
        FakeDevice(test, folder, storage, opensAtStart = registry.atStart(alwaysAsks), alwaysAsks = alwaysAsks)

    fun lock(home: ProfileHome) = ProfilePinLock(ProfileSecureStorage(storage, home))

    /** From now on the keystore won't delete the sign-in kept for [home]. */
    fun cantErase(home: ProfileHome.Own) {
        storage.undeletable = ["profile.${home.id.value}.${StoredKey.ACCESS_TOKEN.key}"]
    }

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
        return accounts.getOrPut(home.name) { FakeAccount(lock(home), null).also { it.onServer = deviceServer } }
    }

    override fun account() = accounts.getValue(checkNotNull(current).name)

    override suspend fun close() {
        val open = current ?: return
        steps += "close ${open.name}"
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

internal class FakeAccount(
    private val lock: ProfilePinLock,
    signedIn: ProfilePerson?,
) : ProfileAccount {
    private val whoever = MutableStateFlow(signedIn)
    var signedIn: ProfilePerson? by whoever::value

    /** Whose account this is, signed in or not. */
    private val owner = signedIn
    var accountPin: String? = null
    var unsent = false
    var offline = false
    var signedOut = false
    var onServer: KnownServer? = null
    var typedPassword: String? = DEVICE_PASSWORD
    var pinProvenBy: String? = null
    var password = DEVICE_PASSWORD
    var refreshes = 0

    /** Run first by [person] and [signOut], to hold them up or have them fail. */
    var onPerson: suspend () -> Unit = {}
    var onSignOut: suspend () -> Unit = {}

    override suspend fun person(): ProfilePerson? {
        onPerson()
        return signedIn
    }

    val photo = MutableStateFlow<LibraryPhoto>(LibraryPhoto.NotHere)

    override fun observePerson() = whoever

    override fun observePhoto() = photo

    override suspend fun server() = onServer

    override suspend fun startOn(server: KnownServer) {
        onServer = server
    }

    override suspend fun labelLibrary() = Unit

    override fun holdTypedPassword() = Unit

    override fun typedPassword() = typedPassword

    override suspend fun signIn(
        email: String,
        password: String,
    ): AppResult<Unit> =
        if (!offline && email == owner?.email && password == this.password) {
            signedIn = owner
            AppResult.Success(Unit)
        } else {
            AppResult.Failure(if (offline) TransportError.NetworkUnavailable() else AuthError.InvalidCredentials())
        }

    private var recordedPin: String? = null
    private var record: PinRecord? = null

    override suspend fun refreshPinBehindTheList() = refreshPin()

    override suspend fun refreshPin(): AppResult<Unit> {
        refreshes++
        if (offline) return AppResult.Failure(TransportError.NetworkUnavailable())
        // The account keeps one record, so a second look at the same PIN finds nothing new.
        val pin = accountPin
        if (pin != null && pin != recordedPin) {
            recordedPin = pin
            record = newPinRecord(pin)
        }
        record?.let { lock.keep(it) }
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
        onSignOut()
        signedOut = true
    }
}
