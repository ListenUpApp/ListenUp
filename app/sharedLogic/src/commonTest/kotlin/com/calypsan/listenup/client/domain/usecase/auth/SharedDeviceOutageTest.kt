package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.AuthSession as ContractAuthSession
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.LoginRequest
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.User as ContractUser
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.auth.UserStatus
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.repository.AuthSessionStore
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.core.CachingSecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import dev.mokkery.answering.calls
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** Whose books the local database holds, and from which server. */
private data class Library(
    val owner: String,
    val server: String,
)

private const val SERVER_A = "http://a.local:8080"

/** Either platform's storage. Android needs no Keystore to say "absent", and folds an outage on a plain read. */
private class OutageStorage(
    private val disk: MutableMap<String, String>,
    private val android: Boolean,
    /** Which of this process's storage calls fail. */
    private val outage: IntRange,
) : SecureStorage {
    var calls = 0
        private set

    private fun reach(key: String) {
        if (calls++ in outage) throw SecureStorageUnavailableException(key)
    }

    override suspend fun save(
        key: String,
        value: String,
    ) {
        reach(key)
        disk[key] = value
    }

    override suspend fun readCredential(key: String): String? {
        if (android && key !in disk) return null
        reach(key)
        return disk[key]
    }

    override suspend fun read(key: String): String? =
        try {
            readCredential(key)
        } catch (e: SecureStorageUnavailableException) {
            if (android) null else throw e
        }

    override suspend fun delete(key: String) {
        disk.remove(key)
    }

    override suspend fun clear() = disk.clear()
}

/** What the listener does after an outage, before adopting a server again. */
private enum class Between { NOTHING, SIGN_IN, SIGN_IN_AND_CHANGE_SERVER }

/** One device. What is on disk outlives a [Process]; the process's caches don't. */
private class Device(
    private val android: Boolean,
) {
    val disk = mutableMapOf<String, String>()
    var library: Library? = null
    var userRow: String? = null

    /** Starts the app. Its storage calls numbered in [outage] fail, and it asks a server who it is with [askServer]. */
    fun launch(
        scope: CoroutineScope,
        outage: IntRange = IntRange.EMPTY,
        askServer: suspend () -> AppResult<ServerInfo> = { AppResult.Failure(TransportError.NetworkUnavailable()) },
    ) = Process(scope, outage, askServer)

    inner class Process(
        scope: CoroutineScope,
        outage: IntRange,
        askServer: suspend () -> AppResult<ServerInfo>,
    ) {
        val storage = OutageStorage(disk, android, outage)
        private val cached = CachingSecureStorage(storage)
        private val session: AuthSessionStore
        private val settings = SettingsRepositoryImpl(cached, lazy { session }, allowsFallback = { _, _ -> true })

        init {
            session =
                AuthSessionStore(
                    secureStorage = cached,
                    serverConfig = settings,
                    instanceRepository =
                        mock<InstanceRepository> {
                            everySuspend { getServerInfo(any()) } calls { askServer() }
                        },
                    policyStream =
                        lazyOf(
                            object : RegistrationPolicyStream {
                                override fun streamPolicy(): Flow<RegistrationPolicy> = emptyFlow()
                            },
                        ),
                    scope = scope,
                )
        }

        private val signOutLocally: suspend () -> Unit = {
            library = null
            session.clearAuthTokens()
            userRow = null
        }
        private val adoptServer = AdoptServerUseCase(settings, signOutLocally)
        private val login =
            LoginUseCase(
                authRepository =
                    mock<AuthRepository> {
                        everySuspend { login(any()) } calls { [request: LoginRequest] -> AppResult.Success(sessionFor(request.email)) }
                    },
                authSession = session,
                userRepository =
                    mock<UserRepository> {
                        everySuspend { saveUser(any()) } calls { [user: User] ->
                            userRow = user.idString
                        }
                    },
                deviceInfoProvider = { DeviceInfo() },
                beforeSignIn =
                    LibraryOwnerGuard(
                        secureStorage = cached,
                        persistedUserId = { session.getUserId() },
                        storedUserId = { userRow },
                        localSignOut = signOutLocally,
                        deleteDeviceFiles = {},
                        hasPin = { false },
                        dropConnections = {},
                    )::beforeSignIn,
            )

        /** Signs [person] in and lets the library sync, as it does with whatever the database already holds. */
        suspend fun signIn(person: String): AppResult<User> =
            login("$person@example.com", "password123").also { if (it is AppResult.Success) sync(person) }

        private fun sync(person: String) {
            val synced = Library(person, checkNotNull(disk["server_url"]) { "Signed in with no server" })
            withClue("what $person's books were synced on top of") { (library ?: synced) shouldBe synced }
            library = synced
        }

        /** False when the storage refused. Anything else it throws fails the test. */
        suspend fun adopt(server: String): Boolean =
            try {
                adoptServer(url = server, instanceId = idOf(server))
                true
            } catch (_: SecureStorageUnavailableException) {
                false
            }

        /** Change Server on the sign-in screen. False when the storage refused. */
        suspend fun disconnect(): Boolean =
            try {
                settings.disconnectFromServer()
                true
            } catch (_: SecureStorageUnavailableException) {
                false
            }

        suspend fun lapse() = session.clearSessionCredentials()
    }
}

/** An address beside another server's id would pass for a replaced server, which signs the listener out. */
private fun Device.shouldNotPairWithAnotherId(server: String) {
    if (disk["server_url"] != server) return
    withClue("the id stored beside $server") { (disk["connected_server_id"] ?: idOf(server)) shouldBe idOf(server) }
}

private fun idOf(server: String) = "id of $server"

/** With an address left, the next launch offers signing in to it. */
private suspend fun Device.use(
    between: Between,
    scope: CoroutineScope,
) {
    if (between == Between.NOTHING || "server_url" !in disk) return
    launch(scope).signIn("alice").shouldBeInstanceOf<AppResult.Success<User>>()
    if (between == Between.SIGN_IN_AND_CHANGE_SERVER) launch(scope).disconnect() shouldBe true
}

private fun sessionFor(email: String): ContractAuthSession {
    val person = email.substringBefore('@')
    return ContractAuthSession(
        accessToken = AccessToken("access of $person"),
        accessTokenExpiresAt = 0L,
        refreshToken = RefreshToken("refresh of $person"),
        refreshTokenExpiresAt = 0L,
        sessionId = SessionId("session of $person"),
        user =
            ContractUser(
                id = UserId(person),
                email = email,
                displayName = person,
                role = UserRole.MEMBER,
                status = UserStatus.ACTIVE,
                createdAt = 0L,
            ),
    )
}

/**
 * Nobody may get someone else's library, nor one server another's, wherever a secure-storage outage falls and
 * even when the app is killed during it. Every span of storage calls is tried as the outage.
 */
class SharedDeviceOutageTest :
    FunSpec({

        /** Alice's library, synced from server A, with her session lapsed. */
        suspend fun alicesDevice(
            android: Boolean,
            scope: CoroutineScope,
            unrecorded: String?,
            hasUserRow: Boolean = true,
        ): Device {
            val device = Device(android)
            val process = device.launch(scope)
            process.adopt(SERVER_A) shouldBe true
            process.signIn("alice").shouldBeInstanceOf<AppResult.Success<User>>()
            process.lapse()
            // An install from before this was recorded.
            unrecorded?.let { device.disk.remove(it) }
            if (!hasUserRow) device.userRow = null
            return device
        }

        suspend fun forEveryOutage(
            calls: Int,
            check: suspend (IntRange) -> Unit,
        ) {
            (calls > 0) shouldBe true
            for (first in 0..<calls) {
                for (last in first..<calls) {
                    withClue("storage out for calls $first..$last") { check(first..last) }
                }
            }
        }

        for (android in [true, false]) {
            val platform = if (android) "Android" else "iOS"

            // Without the user row, only what is in secure storage says whose library this is.
            for ([unrecorded, hasUserRow] in [null to true, null to false, "library_owner_user_id" to true]) {
                val installed =
                    when {
                        unrecorded != null -> "older install"
                        hasUserRow -> "current install"
                        else -> "no user row"
                    }
                test("$platform, $installed: Bob signs in during an outage, the app dies, and Alice never gets Bob's library") {
                    runTest {
                        val undisturbed = alicesDevice(android, backgroundScope, unrecorded, hasUserRow).launch(backgroundScope)
                        undisturbed.signIn("bob").shouldBeInstanceOf<AppResult.Success<User>>()

                        forEveryOutage(undisturbed.storage.calls) { outage ->
                            val device = alicesDevice(android, backgroundScope, unrecorded, hasUserRow)
                            val bob = device.launch(backgroundScope, outage).signIn("bob")
                            if (bob is AppResult.Failure) bob.error.shouldBeInstanceOf<AuthError.CredentialsUnavailable>()

                            device.launch(backgroundScope).signIn("alice").shouldBeInstanceOf<AppResult.Success<User>>()
                            device.library shouldBe Library("alice", SERVER_A)
                        }
                    }
                }
            }

            // Another host, and another server on the same one.
            for (serverB in ["http://b.local:8080", "http://a.local:9090"]) {
                for (unrecorded in [null, "library_server_id"]) {
                    val installed = if (unrecorded == null) "current install" else "older install"
                    test("$platform, $installed: an outage while moving to $serverB never mixes two servers' libraries") {
                        runTest {
                            val undisturbed = alicesDevice(android, backgroundScope, unrecorded).launch(backgroundScope)
                            undisturbed.adopt(serverB) shouldBe true

                            forEveryOutage(undisturbed.storage.calls) { outage ->
                                for (between in Between.entries) {
                                    for (next in [SERVER_A, serverB]) {
                                        val device = alicesDevice(android, backgroundScope, unrecorded)
                                        val _ = device.launch(backgroundScope, outage).adopt(serverB)
                                        device.shouldNotPairWithAnotherId(serverB)

                                        device.use(between, backgroundScope)
                                        val later = device.launch(backgroundScope)
                                        later.adopt(next) shouldBe true
                                        later.signIn("alice").shouldBeInstanceOf<AppResult.Success<User>>()
                                        device.library shouldBe Library("alice", next)
                                    }
                                }
                            }
                        }
                    }
                }

                for (unrecorded in [null, "library_server_id"]) {
                    val installed = if (unrecorded == null) "current install" else "older install"
                    test("$platform, $installed: backing out while $serverB is being checked leaves no other server's id beside it") {
                        runTest {
                            val device = alicesDevice(android, backgroundScope, unrecorded)
                            val asked = CompletableDeferred<Unit>()
                            val process =
                                device.launch(backgroundScope) {
                                    asked.complete(Unit)
                                    awaitCancellation()
                                }
                            val adoption = launch { process.adopt(serverB) }
                            asked.await()
                            adoption.cancelAndJoin()

                            device.disk["server_url"] shouldBe serverB
                            device.shouldNotPairWithAnotherId(serverB)
                        }
                    }
                }

                // Change Server forgets the connection, so the library's origin must be on record by then.
                for (unrecorded in [null, "library_server_id"]) {
                    val installed = if (unrecorded == null) "current install" else "older install"
                    test("$platform, $installed: an outage during Change Server never mixes A's library with $serverB's") {
                        runTest {
                            val undisturbed = alicesDevice(android, backgroundScope, unrecorded).launch(backgroundScope)
                            undisturbed.disconnect() shouldBe true

                            forEveryOutage(undisturbed.storage.calls) { outage ->
                                for (next in [SERVER_A, serverB]) {
                                    val device = alicesDevice(android, backgroundScope, unrecorded)
                                    val _ = device.launch(backgroundScope, outage).disconnect()

                                    val later = device.launch(backgroundScope)
                                    later.adopt(next) shouldBe true
                                    later.signIn("alice").shouldBeInstanceOf<AppResult.Success<User>>()
                                    device.library shouldBe Library("alice", next)
                                }
                            }
                        }
                    }
                }
            }
        }
    })
