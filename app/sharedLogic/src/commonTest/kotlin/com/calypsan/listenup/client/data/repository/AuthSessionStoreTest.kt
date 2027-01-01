package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.remote.RpcAuthRecoveryImpl
import com.calypsan.listenup.client.data.remote.AuthRecoveryOutcome
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.core.Failure
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.client.data.connection.ServerHere
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.awaitsStoredSignIn
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.repository.ServerConfig
import app.cash.turbine.test
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.answering.sequentiallyReturns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

private fun createTestServerInfo(
    setupRequired: Boolean,
    registrationPolicy: RegistrationPolicy = RegistrationPolicy.OPEN,
): ServerInfo =
    ServerInfo(
        name = "Test Instance",
        version = "1.0.0",
        apiVersion = "v1",
        setupRequired = setupRequired,
        registrationPolicy = registrationPolicy,
        instanceId = "test-instance",
    )

/** Reads a credential as it reads anything else, as the interface does by default: a mock ignores that default. */
private fun createMockStorage(): SecureStorage =
    mock<SecureStorage>().also { storage ->
        everySuspend { storage.readCredential(any()) } calls { [key: String] -> storage.read(key) }
    }

/** In-memory [SecureStorage] that records the order of writes — for the C8 epoch + C9 order tests. */
private class RecordingStorage : SecureStorage {
    val data = mutableMapOf<String, String>()
    val saveOrder = mutableListOf<String>()

    override suspend fun save(
        key: String,
        value: String,
    ) {
        saveOrder += key
        data[key] = value
    }

    override suspend fun read(key: String): String? = data[key]

    override suspend fun delete(key: String) {
        data.remove(key)
    }

    override suspend fun clear() {
        data.clear()
    }
}

/** An empty store that refuses every write, as on a full disk. */
private class RefusingStorage : SecureStorage by RecordingStorage() {
    override suspend fun save(
        key: String,
        value: String,
    ): Unit = throw SecureStorageUnavailableException(key)
}

/**
 * Storage holding a refresh token it cannot decrypt right now — the Android Keystore blip. Plain
 * [read] folds the fault into null, as the Android actual does; [readCredential] reports it.
 */
private class UnreadableRefreshTokenStorage : SecureStorage {
    override suspend fun save(
        key: String,
        value: String,
    ) = Unit

    override suspend fun read(key: String): String? = null

    override suspend fun readCredential(key: String): String? =
        if (key == "refresh_token") throw SecureStorageUnavailableException(key) else null

    override suspend fun delete(key: String) = Unit

    override suspend fun clear() = Unit
}

/**
 * A signed-in store whose Keystore can't decrypt some keys for their first few credential reads —
 * the cold-start blip. Plain [read] folds the fault into null, as the Android actual does.
 * [unreadableReads] maps a key to how many of its credential reads fail before one succeeds.
 */
private class BlippingStorage(
    private val unreadableReads: MutableMap<String, Int>,
    /** Android folds a fault into null on plain [read]; Apple's Keychain read throws instead. */
    private val readFolds: Boolean = true,
    /** False for a store that can't be written either: a Keystore whose key is broken for good. */
    private val saves: Boolean = true,
) : SecureStorage {
    val data =
        mutableMapOf(
            "access_token" to "access123",
            "refresh_token" to "refresh456",
            "user_id" to "user001",
            "session_id" to "session789",
        )
    val deleted = mutableListOf<String>()

    /** Runs once as the named key is read, with what it held before already on its way to the reader. */
    val onceRead = mutableMapOf<String, suspend () -> Unit>()

    override suspend fun save(
        key: String,
        value: String,
    ) {
        check(saves) { "The Keystore key is broken" }
        data[key] = value
    }

    override suspend fun read(key: String): String? =
        if (readFolds) {
            try {
                readCredential(key)
            } catch (_: SecureStorageUnavailableException) {
                null
            }
        } else {
            readCredential(key)
        }

    override suspend fun readCredential(key: String): String? {
        val remaining = unreadableReads[key] ?: 0
        if (remaining > 0) {
            unreadableReads[key] = remaining - 1
            throw SecureStorageUnavailableException(key)
        }
        val held = data[key]
        onceRead.remove(key)?.invoke()
        return held
    }

    override suspend fun delete(key: String) {
        deleted += key
        data.remove(key)
    }

    override suspend fun clear() = data.clear()
}

/** Every key the launch reads, unreadable however often it is tried. */
private fun everythingUnreadable(): MutableMap<String, Int> =
    [
        "server_url",
        "access_token",
        "refresh_token",
        "user_id",
        "session_id",
        "open_registration",
        "pending_user_id",
        "pending_email",
    ].associateWithTo(mutableMapOf()) { Int.MAX_VALUE }

private fun createMockServerConfig(): ServerConfig = mock<ServerConfig>()

private fun createMockInstanceRepository(): InstanceRepository = mock<InstanceRepository>()

/** A policy stream backed by a supplied flow; defaults to a silent stream (no live updates). */
private class FakePolicyStream(
    private val flow: Flow<RegistrationPolicy> = emptyFlow(),
) : RegistrationPolicyStream {
    override fun streamPolicy(): Flow<RegistrationPolicy> = flow
}

/** An [InstanceRepository] that answers the one question a signed-out boot asks it. */
private fun serverSaying(setupRequired: Boolean): InstanceRepository =
    createMockInstanceRepository().also { repository ->
        everySuspend { repository.getServerInfo(forceRefresh = true) } returns
            AppResult.Success(createTestServerInfo(setupRequired = setupRequired))
    }

/** An [InstanceRepository] that gives each ask in turn its own of [answers], when the test completes it. */
private fun serverAnswering(vararg answers: Deferred<AppResult<ServerInfo>>): InstanceRepository =
    createMockInstanceRepository().also { repository ->
        val waiting = answers.iterator()
        everySuspend { repository.getServerInfo(forceRefresh = true) } calls { waiting.next().await() }
    }

/** A [ServerConfig] that has a URL — i.e. past the `NeedsServerUrl` branch. */
private fun configuredServer(): ServerConfig =
    createMockServerConfig().also {
        everySuspend { it.getServerUrl() } returns ServerUrl("http://test:8088")
    }

/** A store whose launch couldn't read [storage] and fell back to the sign-in screen, on a server that takes sign-ups. */
private suspend fun fallenBack(
    storage: SecureStorage,
    policyStream: RegistrationPolicyStream = FakePolicyStream(),
): AuthSessionStore =
    createStore(
        storage = storage,
        serverConfig = configuredServer(),
        instanceRepository = serverSaying(setupRequired = false),
        policyStream = policyStream,
    ).also { store ->
        store.initializeAuthState()
        store.fallBackToSignIn()
    }

/** Storage holding no credentials at all: the cold-start-with-no-session shape. */
private fun signedOutStorage(): SecureStorage = RecordingStorage()

private fun createStore(
    storage: SecureStorage = createMockStorage(),
    serverConfig: ServerConfig = createMockServerConfig(),
    instanceRepository: InstanceRepository = createMockInstanceRepository(),
    policyStream: RegistrationPolicyStream = FakePolicyStream(),
    scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
): AuthSessionStore = AuthSessionStore(storage, serverConfig, instanceRepository, lazyOf(policyStream), scope)

private fun storeAt(
    storage: SecureStorage,
    serverHere: suspend () -> ServerHere,
    dropConnections: suspend () -> Unit = {},
    timeSource: TimeSource = TimeSource.Monotonic,
) = AuthSessionStore(
    secureStorage = storage,
    serverConfig = configuredServer(),
    instanceRepository = createMockInstanceRepository(),
    policyStream = lazyOf(FakePolicyStream()),
    scope = CoroutineScope(Dispatchers.Unconfined),
    serverHere = serverHere,
    dropConnections = dropConnections,
    timeSource = timeSource,
)

/**
 * Tests for [AuthSessionStore] — the auth slice extracted from
 * `SettingsRepositoryImpl`. Mocks `SecureStorage`, `ServerConfig`, and
 * `InstanceRepository`; everything auth-shaped is in scope here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthSessionStoreTest :
    FunSpec({

        test("refused by another server, a session is out of reach, and goes on once its own is back") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                var here: ServerHere = ServerHere.Another("server-b")
                var drops = 0
                val store = storeAt(storage, { here }, dropConnections = { drops++ })
                store.initializeAuthState()

                store.clearSessionCredentials()

                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user001"))
                store.getAccessToken() shouldBe null
                store.getRefreshToken() shouldBe null
                store.getSessionId() shouldBe null
                drops shouldBe 1

                // The app was closed meanwhile.
                here = ServerHere.Own
                val restarted = storeAt(storage, { here })
                restarted.initializeAuthState()
                restarted.authState.value shouldBe AuthState.SessionLapsed(UserId("user001"))

                restarted.unpark()

                restarted.authState.value shouldBe AuthState.Authenticated(UserId("user001"), SessionId("session789"))
                storage.data.filterKeys { it != "open_registration" } shouldBe
                    mapOf(
                        "access_token" to "access123",
                        "refresh_token" to "refresh456",
                        "user_id" to "user001",
                        "session_id" to "session789",
                    )
            }
        }

        test("refused by its own server, a session is over") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                val store = storeAt(storage, { ServerHere.Own })
                store.initializeAuthState()

                store.clearSessionCredentials()
                store.unpark()

                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user001"))
                storage.data.keys shouldBe setOf("user_id")
            }
        }

        test("while nobody says whose server refused it, a session stays as it is") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                val store = storeAt(storage, { ServerHere.Unknown })
                store.initializeAuthState()

                store.clearSessionCredentials()

                store.authState.value.shouldBeInstanceOf<AuthState.Authenticated>()
                store.getRefreshToken() shouldBe RefreshToken("refresh456")
            }
        }

        test("a session whose parking was cut short leaves no copy when its own server ends it") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                storage.data["parked_access_token"] = "access123"
                storage.data["parked_refresh_token"] = "refresh456"
                storage.data["parked_session_id"] = "session789"
                val store = storeAt(storage, { ServerHere.Own })
                store.initializeAuthState()

                store.clearSessionCredentials()

                storage.data.keys.none { it.startsWith("parked_") } shouldBe true
            }
        }

        test("a refusal that comes late leaves the parked session alone") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                val store = storeAt(storage, { ServerHere.Own })
                store.initializeAuthState()
                store.park()

                store.clearSessionCredentials()
                store.unpark()

                store.authState.value.shouldBeInstanceOf<AuthState.Authenticated>()
            }
        }

        test("a parked session goes on even if something was refused before it was read") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                val closed = storeAt(storage, { ServerHere.Another("server-b") })
                closed.initializeAuthState()
                closed.park()
                val store = storeAt(storage, { ServerHere.Own })

                store.clearSessionCredentials()
                store.unpark()

                store.authState.value shouldBe AuthState.Authenticated(UserId("user001"), SessionId("session789"))
            }
        }

        test("a refusal from before the session went on doesn't end it") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                var goOn: suspend () -> Unit = {}
                val store =
                    storeAt(
                        storage,
                        {
                            goOn()
                            ServerHere.Own
                        },
                    )
                store.initializeAuthState()
                store.park()
                goOn = { store.unpark() }

                store.clearSessionCredentials()

                store.authState.value.shouldBeInstanceOf<AuthState.Authenticated>()
                store.getRefreshToken() shouldBe RefreshToken("refresh456")
            }
        }

        test("a session that went on is over once its own server goes on refusing it") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                val time = TestTimeSource()
                val store = storeAt(storage, { ServerHere.Own }, timeSource = time)
                store.initializeAuthState()
                store.park()
                store.unpark()

                time += 1.minutes
                store.clearSessionCredentials()

                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user001"))
                storage.data.keys shouldBe setOf("user_id")
            }
        }

        test("a new sign-in ends a parked session, and so does signing out") {
            runTest {
                val signIn: suspend (AuthSessionStore) -> Unit = { store ->
                    store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")
                }
                val signOut: suspend (AuthSessionStore) -> Unit = { store -> store.clearAuthTokens() }
                for (end in [signIn, signOut]) {
                    val storage = BlippingStorage(mutableMapOf())
                    val store = storeAt(storage, { ServerHere.Another("server-b") })
                    store.initializeAuthState()
                    store.park()

                    end(store)

                    storage.data.keys.none { it.startsWith("parked_") } shouldBe true
                }
            }
        }

        test("initial auth state is Initializing") {
            runTest {
                val store = createStore()
                // Initializing prevents flash of wrong screen on app startup.
                store.authState.value.shouldBeInstanceOf<AuthState.Initializing>()
            }
        }

        test("saveAuthTokens stores all tokens and updates state to Authenticated") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.save(any(), any()) } returns Unit
                val store = createStore(storage = storage)

                store.saveAuthTokens(
                    AccessToken("access123"),
                    RefreshToken("refresh456"),
                    "session789",
                    "user001",
                )

                verifySuspend { storage.save("access_token", "access123") }
                verifySuspend { storage.save("refresh_token", "refresh456") }
                verifySuspend { storage.save("session_id", "session789") }
                verifySuspend { storage.save("user_id", "user001") }

                val state = store.authState.value.shouldBeInstanceOf<AuthState.Authenticated>()
                state.userId.value shouldBe "user001"
                state.sessionId.value shouldBe "session789"
            }
        }

        test("saveAuthTokens writes refresh/session/user BEFORE access so no reader pairs new access with stale refresh (C9)") {
            runTest {
                val storage = RecordingStorage()
                val store = createStore(storage = storage)

                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")

                val accessIdx = storage.saveOrder.indexOf("access_token")
                accessIdx shouldBe storage.saveOrder.size - 1 // access lands last
                (storage.saveOrder.indexOf("refresh_token") < accessIdx) shouldBe true
                (storage.saveOrder.indexOf("session_id") < accessIdx) shouldBe true
                (storage.saveOrder.indexOf("user_id") < accessIdx) shouldBe true
            }
        }

        test("a stale-epoch saveAuthTokens no-ops after a logout bumped the epoch — no resurrection (C8)") {
            runTest {
                val storage = RecordingStorage()
                val store = createStore(storage = storage)
                store.saveAuthTokens(AccessToken("a0"), RefreshToken("r0"), "s0", "u0")
                val epoch = store.currentAuthEpoch()

                // Logout wipes credentials and advances the epoch.
                store.clearAuthTokens()
                storage.data["access_token"] shouldBe null

                // A late refresh captured the OLD epoch and tries to persist — must be ignored.
                store.saveAuthTokens(AccessToken("a1"), RefreshToken("r1"), "s1", "u1", ifEpoch = epoch)

                storage.data["access_token"] shouldBe null
                storage.data["refresh_token"] shouldBe null
                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("a current-epoch saveAuthTokens applies (the normal single-flight refresh path, C1/C8)") {
            runTest {
                val storage = RecordingStorage()
                val store = createStore(storage = storage)
                store.saveAuthTokens(AccessToken("a0"), RefreshToken("r0"), "s0", "u0")
                val epoch = store.currentAuthEpoch()

                store.saveAuthTokens(AccessToken("a1"), RefreshToken("r1"), "s1", "u1", ifEpoch = epoch)

                storage.data["access_token"] shouldBe "a1"
                storage.data["refresh_token"] shouldBe "r1"
            }
        }

        test("a completed setup does not strand the next cold start on the setup form") {
            runTest {
                val storage = RecordingStorage()
                val store = createStore(storage = storage)

                // Completing setup funnels through saveAuthTokens exactly as login and register do.
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")

                // Sign out, then relaunch: a new store over the same storage IS a cold start.
                store.clearAuthTokens()
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("https://api.example.com")
                val relaunched =
                    createStore(
                        storage = storage,
                        serverConfig = serverConfig,
                        instanceRepository = serverSaying(setupRequired = false),
                    )
                relaunched.initializeAuthState()

                // The admin this setup created is exactly what the server now reports, so the
                // reader lands on sign-in. Nothing about that answer is remembered locally —
                // it is re-asked on every signed-out boot.
                relaunched.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
                storage.data.containsKey("setup_required") shouldBe false
            }
        }

        test("getAccessToken returns stored token") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("access_token") } returns "access123"
                val store = createStore(storage = storage)

                store.getAccessToken() shouldBe AccessToken("access123")
            }
        }

        test("getRefreshToken reports a token it cannot read right now as unavailable, never as absent") {
            runTest {
                val store = createStore(storage = UnreadableRefreshTokenStorage())

                shouldThrow<SecureStorageUnavailableException> { store.getRefreshToken() }
            }
        }

        test("getRefreshToken returns null when no refresh token is stored") {
            runTest {
                val store = createStore(storage = RecordingStorage())

                store.getRefreshToken() shouldBe null
            }
        }

        test("getRefreshToken returns stored token") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.readCredential("refresh_token") } returns "refresh456"
                val store = createStore(storage = storage)

                store.getRefreshToken() shouldBe RefreshToken("refresh456")
            }
        }

        test("getSessionId returns stored session ID") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("session_id") } returns "session789"
                val store = createStore(storage = storage)

                store.getSessionId() shouldBe "session789"
            }
        }

        test("getUserId returns stored user ID") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("user_id") } returns "user001"
                val store = createStore(storage = storage)

                store.getUserId() shouldBe "user001"
            }
        }

        test("updateAccessToken updates only access token") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.save("access_token", "newAccess") } returns Unit
                val store = createStore(storage = storage)

                store.updateAccessToken(AccessToken("newAccess"))

                verifySuspend { storage.save("access_token", "newAccess") }
            }
        }

        test("clearAuthTokens removes all auth data and updates state to NeedsLogin") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { storage.read("open_registration") } returns null
                val store = createStore(storage = storage)

                store.clearAuthTokens()

                verifySuspend { storage.delete("access_token") }
                verifySuspend { storage.delete("refresh_token") }
                verifySuspend { storage.delete("session_id") }
                verifySuspend { storage.delete("user_id") }

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("a delete that is refused keeps neither the other tokens nor the library open, and the sign-out reports it") {
            runTest {
                for (refused in ["access_token", "refresh_token", "session_id", "user_id"]) {
                    val disk = BlippingStorage(mutableMapOf())
                    val storage =
                        object : SecureStorage by disk {
                            override suspend fun delete(key: String) {
                                if (key == refused) throw SecureStorageUnavailableException(key)
                                disk.delete(key)
                            }
                        }
                    val store = createStore(storage = storage, serverConfig = configuredServer())
                    store.initializeAuthState()
                    store.authState.value.shouldBeInstanceOf<AuthState.Authenticated>()

                    shouldThrow<SecureStorageUnavailableException> { store.clearAuthTokens() }.key shouldBe refused

                    disk.data.keys shouldBe setOf(refused)
                    store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
                }
            }
        }

        test("of several refused deletes the first is reported") {
            runTest {
                val storage =
                    object : SecureStorage by BlippingStorage(mutableMapOf()) {
                        override suspend fun delete(key: String): Unit = throw SecureStorageUnavailableException(key)
                    }

                shouldThrow<SecureStorageUnavailableException> { createStore(storage = storage).clearAuthTokens() }
                    .key shouldBe "access_token"
            }
        }

        test("clearPendingRegistration removes pending data and returns state to NeedsLogin") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { storage.read("open_registration") } returns null
                everySuspend { storage.save(any(), any()) } returns Unit
                val store = createStore(storage = storage)
                // Put the store into PendingApproval first.
                store.savePendingRegistration(userId = "user-1", email = "reader@example.com")
                store.authState.value.shouldBeInstanceOf<AuthState.PendingApproval>()

                store.clearPendingRegistration()

                verifySuspend { storage.delete("pending_user_id") }
                verifySuspend { storage.delete("pending_email") }
                // Leaving the pending state must route the user somewhere — back to login — not
                // strand them on the pending screen (the Cancel-button bug).
                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("isAuthenticated returns true when access token exists") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("access_token") } returns "access123"
                val store = createStore(storage = storage)

                store.isAuthenticated() shouldBe true
            }
        }

        test("isAuthenticated returns false when access token missing") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("access_token") } returns null
                val store = createStore(storage = storage)

                store.isAuthenticated() shouldBe false
            }
        }

        test("looking for another server leads back to where it began, and only once") {
            runTest {
                val store = createStore(storage = signedOutStorage(), serverConfig = configuredServer())
                store.initializeAuthState()
                val before = store.authState.value

                store.begin()
                store.begin()
                store.authState.value shouldBe AuthState.NeedsServerUrl
                store.hasTurnedBack shouldBe false

                store.turnBack()
                store.authState.value shouldBe before
                store.canTurnBack shouldBe false
                store.hasTurnedBack shouldBe true
            }
        }

        test("turning back does nothing once another server has been chosen") {
            runTest {
                val store = createStore(storage = signedOutStorage(), serverConfig = configuredServer())
                store.initializeAuthState()
                store.begin()
                val _ = store.checkServerStatus()
                val chosen = store.authState.value

                store.turnBack()

                store.authState.value shouldBe chosen
                store.hasTurnedBack shouldBe false
            }
        }

        test("a device without a server has none to go back to") {
            runTest {
                val config = createMockServerConfig()
                everySuspend { config.getServerUrl() } returns null
                val store = createStore(storage = signedOutStorage(), serverConfig = config)
                store.initializeAuthState()
                store.begin()

                store.canTurnBack shouldBe false
            }
        }

        test("initializeAuthState sets NeedsServerUrl when no URL configured") {
            runTest {
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns null
                val store = createStore(storage = signedOutStorage(), serverConfig = serverConfig)

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsServerUrl>()
            }
        }

        test("initializeAuthState sets Authenticated when tokens and IDs present") {
            runTest {
                val storage = createMockStorage()
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("https://api.example.com")
                everySuspend { storage.readCredential("access_token") } returns "access123"
                everySuspend { storage.readCredential("user_id") } returns "user001"
                everySuspend { storage.readCredential("session_id") } returns "session789"
                val store = createStore(storage = storage, serverConfig = serverConfig)

                store.initializeAuthState()

                val state = store.authState.value.shouldBeInstanceOf<AuthState.Authenticated>()
                state.userId.value shouldBe "user001"
                state.sessionId.value shouldBe "session789"
            }
        }

        test("initializeAuthState lands on NeedsLogin when URL present but no tokens or pending") {
            runTest {
                val storage = createMockStorage()
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("https://api.example.com")
                everySuspend { storage.readCredential("access_token") } returns null
                everySuspend { storage.readCredential("user_id") } returns null
                everySuspend { storage.readCredential("session_id") } returns null
                everySuspend { storage.readCredential("pending_user_id") } returns null
                everySuspend { storage.read("open_registration") } returns null
                everySuspend { storage.save(any(), any()) } returns Unit
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = serverConfig,
                        instanceRepository = serverSaying(setupRequired = false),
                    )

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("checkServerStatus sets NeedsSetup when server requires setup") {
            runTest {
                val storage = createMockStorage()
                val instanceRepository = createMockInstanceRepository()
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { instanceRepository.getServerInfo(forceRefresh = true) } returns
                    AppResult.Success(createTestServerInfo(setupRequired = true))
                val store = createStore(storage = storage, instanceRepository = instanceRepository)

                store.checkServerStatus()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsSetup>()
            }
        }

        test("initializeAuthState routes a signed-out boot to setup when the server says it has no admin") {
            runTest {
                // A fresh server (no admin yet) must reach the setup screen, or its "Create Account"
                // leads only to the approval-gated request flow with nobody to approve it — a
                // fresh-server dead-end. The answer comes from the server on this very boot; there
                // is no cached flag to honour.
                val store =
                    createStore(
                        storage = signedOutStorage(),
                        serverConfig = configuredServer(),
                        instanceRepository = serverSaying(setupRequired = true),
                    )

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsSetup>()
            }
        }

        test("initializeAuthState routes to sign-in when the server has an admin, whatever a stale cache says") {
            runTest {
                // The reported bug. A first boot against an empty server used to persist
                // setupRequired=true; if the admin was then created anywhere else (another device,
                // a second browser, the CLI), every later boot re-read that flag and offered to
                // create an admin the server already had — discoverable only by filling in the
                // whole form and being told it was pointless.
                val storage = RecordingStorage()
                storage.data["setup_required"] = "true"
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = configuredServer(),
                        instanceRepository = serverSaying(setupRequired = false),
                    )

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("initializeAuthState routes to setup on a wiped server, even though the last boot cached otherwise") {
            runTest {
                // The mirror-image dead-end, and the reason the cache could not simply be corrected
                // rather than deleted: a server whose users were wiped needs setup again, and a
                // stale "false" would pin the reader to a sign-in screen no account can satisfy.
                val storage = RecordingStorage()
                storage.data["setup_required"] = "false"
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = configuredServer(),
                        instanceRepository = serverSaying(setupRequired = true),
                    )

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsSetup>()
            }
        }

        test("initializeAuthState falls back to sign-in when the server cannot be reached") {
            runTest {
                // Never Stranded, pointed the safe way: with no answer available, a sign-in screen
                // is merely useless where a setup form would be actively wrong. "Create account"
                // stays honest via the separately cached open-registration flag.
                val storage = RecordingStorage()
                storage.data["open_registration"] = "true"
                val instanceRepository = createMockInstanceRepository()
                everySuspend { instanceRepository.getServerInfo(forceRefresh = true) } returns
                    Failure(Exception("Network error"))
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = configuredServer(),
                        instanceRepository = instanceRepository,
                    )

                store.initializeAuthState()

                val state = store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
                state.openRegistration shouldBe true
            }
        }

        test("initializeAuthState reaches no server at all when a session is already held") {
            runTest {
                // The cost guard on asking the server every signed-out boot: the overwhelmingly
                // common boot is a signed-in one, and it must still resolve from storage alone.
                val storage = RecordingStorage()
                val store = createStore(storage = storage, serverConfig = configuredServer())
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")

                val instanceRepository = createMockInstanceRepository()
                val relaunched =
                    createStore(
                        storage = storage,
                        serverConfig = configuredServer(),
                        instanceRepository = instanceRepository,
                    )
                relaunched.initializeAuthState()

                relaunched.authState.value.shouldBeInstanceOf<AuthState.Authenticated>()
                verifySuspend(VerifyMode.exactly(0)) { instanceRepository.getServerInfo(any()) }
            }
        }

        test("checkServerStatus sets NeedsLogin on network failure without clearing URL") {
            runTest {
                val storage = createMockStorage()
                val instanceRepository = createMockInstanceRepository()
                everySuspend { storage.read("open_registration") } returns null
                everySuspend { instanceRepository.getServerInfo(forceRefresh = true) } returns
                    Failure(Exception("Network error"))
                val store = createStore(storage = storage, instanceRepository = instanceRepository)

                store.checkServerStatus()

                // Stays in NeedsLogin; URL is never cleared automatically — user can retry.
                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("live policy CLOSED flips openRegistration to false while on the login screen") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                // Cached open → clearAuthTokens lands on NeedsLogin(openRegistration = true).
                everySuspend { storage.read("open_registration") } returns "true"
                val policy = MutableStateFlow(RegistrationPolicy.OPEN)
                val store =
                    createStore(
                        storage = storage,
                        policyStream = FakePolicyStream(policy),
                        scope = backgroundScope,
                    )
                store.clearAuthTokens()

                store.authState.test {
                    // On the login screen with registration open.
                    awaitItem()
                        .shouldBeInstanceOf<AuthState.NeedsLogin>()
                        .openRegistration shouldBe true

                    // Admin closes registration → the stream pushes CLOSED → Sign Up flips off live.
                    policy.value = RegistrationPolicy.CLOSED

                    awaitItem()
                        .shouldBeInstanceOf<AuthState.NeedsLogin>()
                        .openRegistration shouldBe false

                    // The new value is cached for the offline-first fallback.
                    verifySuspend { storage.save("open_registration", "false") }
                }
            }
        }

        // ========== Regression tests ==========

        test("live policy changes keep arriving after storage refuses to keep one") {
            runTest {
                val policies = MutableSharedFlow<RegistrationPolicy>()
                val store =
                    createStore(
                        storage = RefusingStorage(),
                        instanceRepository = serverSaying(setupRequired = false),
                        policyStream = FakePolicyStream(policies),
                        scope = backgroundScope,
                    )
                store.checkServerStatus()
                runCurrent()

                for (policy in [RegistrationPolicy.CLOSED, RegistrationPolicy.OPEN]) {
                    policies.emit(policy)
                    runCurrent()
                    store.authState.value shouldBe
                        AuthState.NeedsLogin(openRegistration = policy == RegistrationPolicy.OPEN)
                }
            }
        }

        test("initializeAuthState requires login when token exists but userId missing") {
            runTest {
                // Token exists but userId is missing (inconsistent state — partial save or
                // storage corruption). Must require re-login rather than render placeholders.
                val storage = createMockStorage()
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("https://api.example.com")
                everySuspend { storage.readCredential("access_token") } returns "access123"
                everySuspend { storage.readCredential("user_id") } returns null
                everySuspend { storage.readCredential("session_id") } returns "session789"
                everySuspend { storage.readCredential("pending_user_id") } returns null
                everySuspend { storage.read("open_registration") } returns null
                everySuspend { storage.delete(any()) } returns Unit
                val store = createStore(storage = storage, serverConfig = serverConfig)

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("initializeAuthState requires login when token exists but sessionId missing") {
            runTest {
                val storage = createMockStorage()
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("https://api.example.com")
                everySuspend { storage.readCredential("access_token") } returns "access123"
                everySuspend { storage.readCredential("user_id") } returns "user001"
                everySuspend { storage.readCredential("session_id") } returns null
                everySuspend { storage.readCredential("pending_user_id") } returns null
                everySuspend { storage.read("open_registration") } returns null
                everySuspend { storage.delete(any()) } returns Unit
                val store = createStore(storage = storage, serverConfig = serverConfig)

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("initializeAuthState clears tokens when incomplete auth state detected") {
            runTest {
                val storage = createMockStorage()
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("https://api.example.com")
                everySuspend { storage.readCredential("access_token") } returns "access123"
                everySuspend { storage.readCredential("user_id") } returns null
                everySuspend { storage.readCredential("session_id") } returns null
                everySuspend { storage.readCredential("pending_user_id") } returns null
                everySuspend { storage.read("open_registration") } returns null
                everySuspend { storage.delete(any()) } returns Unit
                val store = createStore(storage = storage, serverConfig = serverConfig)

                store.initializeAuthState()

                verifySuspend { storage.delete("access_token") }
                verifySuspend { storage.delete("refresh_token") }
            }
        }

        // ── Session lapse (spec §6.2) ────────────────────────────────────────────────

        test("clearSessionCredentials drops tokens, KEEPS the user id, and lands in SessionLapsed") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { storage.read(any()) } returns null
                everySuspend { storage.readCredential(any()) } returns null
                everySuspend { storage.read("user_id") } returns "user-1"
                everySuspend { storage.readCredential("user_id") } returns "user-1"
                val store = createStore(storage = storage)
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s1", "user-1")

                store.clearSessionCredentials()

                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user-1"))
                verifySuspend { storage.delete("access_token") }
                verifySuspend { storage.delete("refresh_token") }
                verifySuspend { storage.delete("session_id") }
                verifySuspend(VerifyMode.exactly(0)) { storage.delete("user_id") }
            }
        }

        test("clearSessionCredentials with no persisted user id falls back to the full clear") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { storage.read(any()) } returns null
                everySuspend { storage.readCredential(any()) } returns null

                val store = createStore(storage = storage)
                store.clearSessionCredentials()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
                verifySuspend { storage.delete("user_id") }
            }
        }

        test("a session that ends while the user id can't be read lapses, and keeps that id") {
            runTest {
                val storage = BlippingStorage(mutableMapOf("user_id" to Int.MAX_VALUE))
                val store = createStore(storage = storage)
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s1", "user001")

                store.clearSessionCredentials()

                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user001"))
                storage.data shouldBe mapOf("user_id" to "user001")
            }
        }

        // How an expired call reaches it: the recovery must not take the unreadable id for a reason to try again.
        test("a dead session whose user id can't be read is over for the call that found it dead") {
            runTest {
                val store = createStore(storage = BlippingStorage(mutableMapOf("user_id" to Int.MAX_VALUE)))
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s1", "user001")
                val recovery =
                    RpcAuthRecoveryImpl(
                        authSession = store,
                        refreshAccessToken = { AppResult.Failure(AuthError.InvalidRefreshToken(familyRevoked = false)) },
                        apiClientFactory = mock(),
                    )

                recovery.refreshAndRebuild() shouldBe AuthRecoveryOutcome.SessionInvalid

                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user001"))
            }
        }

        test("a session that ends while nobody can say whose it was stays undecided, and is a lapsed one once read") {
            runTest {
                val unreadable = mutableMapOf("user_id" to Int.MAX_VALUE)
                val storage = BlippingStorage(unreadable)
                val store = fallenBack(storage)

                store.clearSessionCredentials()

                store.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true, storedSignInUnreadable = true)
                storage.data.keys shouldBe setOf("user_id", "open_registration")

                unreadable.clear()
                store.initializeAuthState()
                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user001"))
            }
        }

        test("a lapse whose first delete is refused still drops the other tokens, and reports it") {
            runTest {
                val disk = BlippingStorage(mutableMapOf())
                val storage =
                    object : SecureStorage by disk {
                        override suspend fun delete(key: String) {
                            if (key == "access_token") throw SecureStorageUnavailableException(key)
                            disk.delete(key)
                        }
                    }
                val store = createStore(storage = storage)

                shouldThrow<SecureStorageUnavailableException> { store.clearSessionCredentials() }

                disk.data.keys shouldBe setOf("access_token", "user_id")
                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user001"))
            }
        }

        // The registration flag is a hint for an offline launch; the server's own answer is what counts.
        for (setupRequired in [true, false]) {
            test("checkServerStatus, setupRequired=$setupRequired: storage that refuses the registration flag doesn't hold it up") {
                runTest {
                    val store =
                        createStore(
                            storage = RefusingStorage(),
                            instanceRepository = serverSaying(setupRequired),
                        )

                    val state = store.checkServerStatus()

                    state shouldBe if (setupRequired) AuthState.NeedsSetup else AuthState.NeedsLogin(openRegistration = true)
                    store.authState.value shouldBe state
                }
            }
        }

        test("refreshOpenRegistration shows the server's answer even when storage refuses to keep it") {
            runTest {
                val instanceRepository = createMockInstanceRepository()
                everySuspend { instanceRepository.getServerInfo(forceRefresh = true) } sequentiallyReturns
                    [
                        AppResult.Success(createTestServerInfo(setupRequired = false, registrationPolicy = RegistrationPolicy.CLOSED)),
                        AppResult.Success(createTestServerInfo(setupRequired = false, registrationPolicy = RegistrationPolicy.OPEN)),
                    ]
                val store = createStore(storage = RefusingStorage(), instanceRepository = instanceRepository)
                store.checkServerStatus() shouldBe AuthState.NeedsLogin(openRegistration = false)

                store.refreshOpenRegistration()

                store.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true)
            }
        }

        // ── Cold-start derivation matrix (spec T15) ──
        //
        // Offline for every branch a signed-in device can land in. The fresh-install row is the one
        // exception: with no session at all, "setup or sign-in?" is asked of the server.

        // 2026-09-30: cold start read credentials through the folding read(), so a Keystore blip on
        // user_id — with a readable access token — looked like "token without userId", the corruption
        // branch, and clearAuthTokens() wiped the whole session. A blip on the access token instead
        // looked like a lapsed session. An unreadable credential is not an absent one.
        test("a Keystore blip on user_id at cold start neither wipes nor lapses the session") {
            runTest {
                val storage = BlippingStorage(mutableMapOf("user_id" to 1))
                val store = createStore(storage = storage, serverConfig = configuredServer())

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Authenticated(UserId("user001"), SessionId("session789"))
                storage.deleted shouldBe []
            }
        }

        test("a Keystore blip on session_id at cold start neither wipes nor lapses the session") {
            runTest {
                val storage = BlippingStorage(mutableMapOf("session_id" to 2))
                val store = createStore(storage = storage, serverConfig = configuredServer())

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Authenticated(UserId("user001"), SessionId("session789"))
                storage.deleted shouldBe []
            }
        }

        test("an access token that stays unreadable at cold start is still a held session, not a lapsed one") {
            runTest {
                val storage = BlippingStorage(mutableMapOf("access_token" to Int.MAX_VALUE))
                val store = createStore(storage = storage, serverConfig = configuredServer())

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Authenticated(UserId("user001"), SessionId("session789"))
                storage.deleted shouldBe []
            }
        }

        // An unreadable sign-in is not a signed-out one. Deciding NeedsLogin here walled a signed-in listener out of
        // their own library, cancelled their background sync and cleared their shortcuts over a Keystore outage, or
        // a car plugged in before an iPhone's first unlock. It stays undecided, and the next ask reads it again.
        test("a user_id that stays unreadable past every retry leaves the sign-in undecided and deletes nothing") {
            runTest {
                val storage = BlippingStorage(mutableMapOf("user_id" to Int.MAX_VALUE))
                val store = createStore(storage = storage, serverConfig = configuredServer())

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Initializing
                storage.deleted shouldBe []
            }
        }

        test("a sign-in unreadable at launch is found intact once storage can be read again") {
            runTest {
                val unreadable = mutableMapOf("access_token" to Int.MAX_VALUE, "user_id" to Int.MAX_VALUE, "session_id" to Int.MAX_VALUE)
                val storage = BlippingStorage(unreadable)
                val store = createStore(storage = storage, serverConfig = configuredServer())

                store.initializeAuthState()
                store.authState.value shouldBe AuthState.Initializing
                unreadable.clear()
                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Authenticated(UserId("user001"), SessionId("session789"))
                storage.deleted shouldBe []
            }
        }

        test("a locked Keychain whose every read throws leaves the sign-in undecided and deletes nothing") {
            runTest {
                val storage = BlippingStorage(everythingUnreadable(), readFolds = false)
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } calls { storage.read("server_url")?.let(::ServerUrl) }
                val store = createStore(storage = storage, serverConfig = serverConfig)

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Initializing
                storage.deleted shouldBe []
            }
        }

        // Android's plain read folds an unreadable server address into "none", which sent a signed-in listener
        // to the connect-a-server screen.
        test("a server address that can't be read is not a device with no server") {
            runTest {
                val storage = BlippingStorage(mutableMapOf("server_url" to Int.MAX_VALUE))
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns null
                val store = createStore(storage = storage, serverConfig = serverConfig)

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Initializing
            }
        }

        test("a pending registration that can't be read is not a device nobody registered on") {
            runTest {
                val storage = BlippingStorage(mutableMapOf("pending_user_id" to Int.MAX_VALUE))
                storage.data.clear()
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = configuredServer(),
                        instanceRepository = serverSaying(setupRequired = false),
                    )

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Initializing
            }
        }

        // The way out for a store that will never be readable again (a Keystore key that stays broken): falling back
        // lands on sign-in even when storage can be neither read nor written, and remembers that nobody signed out.
        test("falling back reaches sign-in on a store that can be neither read nor written, and says why") {
            runTest {
                val storage = BlippingStorage(everythingUnreadable(), readFolds = false, saves = false)
                val instanceRepository = createMockInstanceRepository()
                everySuspend { instanceRepository.getServerInfo(forceRefresh = true) } calls {
                    throw SecureStorageUnavailableException("server_url")
                }
                val store = createStore(storage = storage, instanceRepository = instanceRepository)

                store.fallBackToSignIn()

                store.authState.value shouldBe AuthState.NeedsLogin(storedSignInUnreadable = true)
                storage.deleted shouldBe []
            }
        }

        // Setting a server up over a sign-in this device still holds would be a second admin for a listener who has one.
        test("the fallback is sign-in, and says why, even from a server that asks to be set up") {
            runTest {
                val unreadable = mutableMapOf("user_id" to Int.MAX_VALUE)
                val storage = BlippingStorage(unreadable)
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = configuredServer(),
                        instanceRepository = serverSaying(setupRequired = true),
                    )
                store.initializeAuthState()

                store.fallBackToSignIn()
                store.authState.value.awaitsStoredSignIn shouldBe true

                unreadable.clear()
                store.initializeAuthState()
                store.authState.value shouldBe AuthState.Authenticated(UserId("user001"), SessionId("session789"))
            }
        }

        test("a fallback over storage that held nothing after all reaches setup when the server asks for it") {
            runTest {
                val unreadable = mutableMapOf("user_id" to Int.MAX_VALUE)
                val storage = BlippingStorage(unreadable)
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = configuredServer(),
                        instanceRepository = serverSaying(setupRequired = true),
                    )
                store.initializeAuthState()
                store.fallBackToSignIn()
                unreadable.clear()
                storage.data.clear()

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.NeedsSetup
            }
        }

        test("asking the server what is needed never takes a signed-in listener's session off the screen") {
            runTest {
                val store = createStore(storage = signedOutStorage(), instanceRepository = serverSaying(setupRequired = false))
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")

                store.checkServerStatus() shouldBe AuthState.Authenticated(UserId("u"), SessionId("s"))
            }
        }

        test("only a launch still undecided falls back: a sign-in that has landed stays") {
            runTest {
                val store = createStore(storage = signedOutStorage(), instanceRepository = serverSaying(setupRequired = false))
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")

                store.fallBackToSignIn()

                store.authState.value shouldBe AuthState.Authenticated(UserId("u"), SessionId("s"))
            }
        }

        test("the fallback gives way to the stored sign-in once it can be read, without a glimpse of anything else") {
            runTest {
                val unreadable = mutableMapOf("user_id" to Int.MAX_VALUE)
                val storage = BlippingStorage(unreadable)
                val store = fallenBack(storage)
                unreadable.clear()

                store.authState.test {
                    awaitItem() shouldBe AuthState.NeedsLogin(openRegistration = true, storedSignInUnreadable = true)
                    store.initializeAuthState()
                    awaitItem() shouldBe AuthState.Authenticated(UserId("user001"), SessionId("session789"))
                }
                storage.deleted shouldBe []
            }
        }

        test("the fallback stays, still saying why, while storage still can't be read") {
            runTest {
                val store = fallenBack(BlippingStorage(mutableMapOf("user_id" to Int.MAX_VALUE)))

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true, storedSignInUnreadable = true)
            }
        }

        test("a fallback over storage that held no sign-in after all is an ordinary signed-out listener") {
            runTest {
                val unreadable = mutableMapOf("user_id" to Int.MAX_VALUE)
                val storage = BlippingStorage(unreadable)
                val store = fallenBack(storage)
                unreadable.clear()
                storage.data.clear()

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true)
            }
        }

        test("a sign-in by hand on the fallback is not overwritten by the stored one read at the same time") {
            runTest {
                val unreadable = mutableMapOf("user_id" to Int.MAX_VALUE)
                val storage = BlippingStorage(unreadable)
                val store = fallenBack(storage)
                unreadable.clear()
                storage.onceRead["session_id"] = {
                    store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "by-hand")
                }

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Authenticated(UserId("by-hand"), SessionId("s"))
            }
        }

        test("the server's registration policy changes the fallback's Sign Up link and not why it is showing") {
            runTest {
                val policy = MutableStateFlow(RegistrationPolicy.OPEN)
                val store =
                    fallenBack(
                        BlippingStorage(mutableMapOf("user_id" to Int.MAX_VALUE)),
                        policyStream = FakePolicyStream(policy),
                    )

                policy.value = RegistrationPolicy.CLOSED
                store.authState.value shouldBe AuthState.NeedsLogin(storedSignInUnreadable = true)

                store.refreshOpenRegistration()
                store.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true, storedSignInUnreadable = true)
            }
        }

        test("a server chosen from the fallback is the listener's own choice, so the fallback is over") {
            runTest {
                val store = fallenBack(BlippingStorage(mutableMapOf("user_id" to Int.MAX_VALUE)))

                store.checkServerStatus() shouldBe AuthState.NeedsLogin(openRegistration = true)
            }
        }

        test("a server's answer that can't be cached still counts") {
            runTest {
                val store =
                    createStore(
                        storage = BlippingStorage(mutableMapOf(), saves = false),
                        instanceRepository = serverSaying(setupRequired = true),
                    )

                store.checkServerStatus() shouldBe AuthState.NeedsSetup
                store.authState.value shouldBe AuthState.NeedsSetup
            }
        }

        // ── A sign-in that lands while the launch is still deciding ──

        test("a sign-in that lands while the server is being asked is not overwritten by its answer") {
            runTest {
                val answer = CompletableDeferred<AppResult<ServerInfo>>()
                val instanceRepository = createMockInstanceRepository()
                everySuspend { instanceRepository.getServerInfo(forceRefresh = true) } calls { answer.await() }
                val store =
                    createStore(
                        storage = signedOutStorage(),
                        serverConfig = configuredServer(),
                        instanceRepository = instanceRepository,
                    )

                val launch = launch { store.initializeAuthState() }
                runCurrent()
                store.authState.value shouldBe AuthState.CheckingServer
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")
                answer.complete(AppResult.Success(createTestServerInfo(setupRequired = false)))
                launch.join()

                store.authState.value shouldBe AuthState.Authenticated(UserId("u"), SessionId("s"))
            }
        }

        test("a sign-in that lands while storage is still being read is not overwritten by what was read") {
            runTest {
                val storage = BlippingStorage(mutableMapOf("pending_user_id" to 1))
                storage.data.clear()
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = configuredServer(),
                        instanceRepository = serverSaying(setupRequired = false),
                    )

                val launch = launch { store.initializeAuthState() }
                runCurrent()
                store.authState.value shouldBe AuthState.Initializing
                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")
                launch.join()

                store.authState.value shouldBe AuthState.Authenticated(UserId("u"), SessionId("s"))
            }
        }

        // Half a save left behind is cleared, but the sign-in that lands at that very moment is a whole one.
        test("a sign-in that lands as a corrupt session is found is not cleared with it") {
            runTest {
                val storage = BlippingStorage(mutableMapOf())
                storage.data.remove("session_id")
                val store = createStore(storage = storage, serverConfig = configuredServer())
                storage.onceRead["session_id"] = {
                    store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")
                }

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.Authenticated(UserId("u"), SessionId("s"))
                // A sign-in drops what was parked before it, and nothing else.
                storage.deleted.filterNot { it.startsWith("parked_") } shouldBe []
            }
        }

        // ── Asking the server: one check at a time counts, whoever asked for it ──

        // An invite dismissed while its server was still being asked took the check down with the sheet, and left the
        // app on "Checking server" for the life of the process.
        test("a check whose caller goes away still reaches its answer") {
            runTest {
                val answer = CompletableDeferred<AppResult<ServerInfo>>()
                val store = createStore(storage = signedOutStorage(), instanceRepository = serverAnswering(answer))

                val caller = launch { store.checkServerStatus() }
                runCurrent()
                store.authState.value shouldBe AuthState.CheckingServer
                caller.cancelAndJoin()
                answer.complete(AppResult.Success(createTestServerInfo(setupRequired = false)))
                runCurrent()

                store.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true)
            }
        }

        test("only the newest check's answer counts, however late the older one's comes") {
            runTest {
                val oldServer = CompletableDeferred<AppResult<ServerInfo>>()
                val newServer = CompletableDeferred<AppResult<ServerInfo>>()
                val store = createStore(storage = signedOutStorage(), instanceRepository = serverAnswering(oldServer, newServer))

                val older = launch { store.checkServerStatus() }
                runCurrent()
                val newer = launch { store.checkServerStatus() }
                runCurrent()
                oldServer.complete(AppResult.Success(createTestServerInfo(setupRequired = true)))
                runCurrent()
                store.authState.value shouldBe AuthState.CheckingServer

                newServer.complete(AppResult.Success(createTestServerInfo(setupRequired = false)))
                [older, newer].joinAll()

                store.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true)
            }
        }

        test("deriveAuthState: persisted userId WITHOUT an access token derives SessionLapsed") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read(any()) } returns null
                everySuspend { storage.readCredential(any()) } returns null
                everySuspend { storage.readCredential("user_id") } returns "user-1"
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("http://test:8080")
                val store = createStore(storage = storage, serverConfig = serverConfig)

                store.initializeAuthState()

                store.authState.value shouldBe AuthState.SessionLapsed(UserId("user-1"))
            }
        }

        test("deriveAuthState: fresh install (no userId, no tokens) still derives NeedsLogin — the locked cold-start exception") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read(any()) } returns null
                everySuspend { storage.readCredential(any()) } returns null
                everySuspend { storage.save(any(), any()) } returns Unit
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("http://test:8080")
                // A fresh install holds no session, so this row is the branch that asks the server.
                // An instance that already has an admin answers "sign in" — the locked expectation
                // below is unchanged, but it is now the server's answer rather than a cache's.
                val store =
                    createStore(
                        storage = storage,
                        serverConfig = serverConfig,
                        instanceRepository = serverSaying(setupRequired = false),
                    )

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
            }
        }

        test("deriveAuthState: token WITHOUT userId still triggers the corruption clear to NeedsLogin") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read(any()) } returns null
                everySuspend { storage.readCredential(any()) } returns null
                everySuspend { storage.readCredential("access_token") } returns "orphan-token"
                everySuspend { storage.delete(any()) } returns Unit
                val serverConfig = createMockServerConfig()
                everySuspend { serverConfig.getServerUrl() } returns ServerUrl("http://test:8080")
                val store = createStore(storage = storage, serverConfig = serverConfig)

                store.initializeAuthState()

                store.authState.value.shouldBeInstanceOf<AuthState.NeedsLogin>()
                verifySuspend { storage.delete("access_token") }
            }
        }
    })
