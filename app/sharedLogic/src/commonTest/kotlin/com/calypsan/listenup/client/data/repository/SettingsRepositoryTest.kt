package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.domain.model.ThemeMode
import app.cash.turbine.test
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.api.dto.auth.UserId
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import com.calypsan.listenup.client.domain.model.AuthState as DomainAuthState

/**
 * Tests for the *non-auth* surface of [SettingsRepositoryImpl] — server URL
 * plumbing, library identity, library + playback preferences. The auth
 * slice has its own test in [AuthSessionStoreTest]; here we mock the
 * `AuthSession` collaborator at the seam.
 */
class SettingsRepositoryTest :
    FunSpec({
        // A mock ignores the interface's default, which reads a credential as it reads anything else.
        fun createMockStorage(): SecureStorage =
            mock<SecureStorage>().also { storage ->
                everySuspend { storage.readCredential(any()) } calls { [key: String] -> storage.read(key) }
            }

        fun createMockAuthSession(): AuthSession = mock<AuthSession>()

        fun createRepository(
            storage: SecureStorage = createMockStorage(),
            authSession: AuthSession = createMockAuthSession(),
        ): SettingsRepositoryImpl = SettingsRepositoryImpl(storage, lazyOf(authSession), allowsFallback = { _, _ -> true })

        test("setThemeMode both persists the choice and tells whoever is watching") {
            // The seam the theme switcher hangs off. Persisting without emitting would leave the
            // page light until a reload; emitting without persisting would lose the choice on one.
            // Both halves silently, and only the second is visible while you are testing by hand.
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.save(any(), any()) } returns Unit
                val repository = createRepository(storage = storage)

                repository.setThemeMode(ThemeMode.DARK)

                repository.themeMode.value shouldBe ThemeMode.DARK
                verifySuspend { storage.save("theme_mode", ThemeMode.DARK.toStorageString()) }
            }
        }

        test("a stored theme is read back on start, so a reload does not forget it") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read(any()) } returns null
                everySuspend { storage.read("theme_mode") } returns ThemeMode.DARK.toStorageString()
                val repository = createRepository(storage = storage)

                repository.initializeLocalPreferences()

                repository.themeMode.value shouldBe ThemeMode.DARK
            }
        }

        test("setServerUrl persists the URL and triggers offline derive when already authenticated") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                everySuspend { storage.save("server_url", "https://api.example.com") } returns Unit
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.read("server_url") } returns "https://api.example.com"
                everySuspend { storage.readCredential("server_url") } returns "https://api.example.com"
                everySuspend { authSession.isAuthenticated() } returns true
                everySuspend { authSession.initializeAuthState() } returns Unit
                val repository = createRepository(storage = storage, authSession = authSession)

                repository.setServerUrl(ServerUrl("https://api.example.com"))

                verifySuspend { storage.save("server_url", "https://api.example.com") }
                verifySuspend { authSession.initializeAuthState() }
            }
        }

        test("setServerUrl persists the URL and asks server status when not yet authenticated") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                val authStateFlow: StateFlow<DomainAuthState> = MutableStateFlow(DomainAuthState.Initializing)
                everySuspend { storage.save("server_url", "https://api.example.com") } returns Unit
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.read("server_url") } returns "https://api.example.com"
                everySuspend { storage.readCredential("server_url") } returns "https://api.example.com"
                everySuspend { authSession.isAuthenticated() } returns false
                everySuspend { authSession.checkServerStatus() } returns DomainAuthState.NeedsLogin()
                // checkServerStatus is suspend & returns AuthState; just stub it.
                val repository = createRepository(storage = storage, authSession = authSession)

                repository.setServerUrl(ServerUrl("https://api.example.com"))

                verifySuspend { storage.save("server_url", "https://api.example.com") }
                verifySuspend { authSession.checkServerStatus() }
                // authStateFlow is unused but kept to document the seam shape.
                authStateFlow.value as? DomainAuthState.NeedsLogin shouldBe null
            }
        }

        // An invite dismissed while its server was being asked: the address is saved, so anything still connected to the
        // old server must hear of the new one, or the sign-in that follows goes to the server just left.
        test("a new server is announced even when whoever chose it goes away mid-check") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.read("server_url") } returns "https://new.example.com"
                everySuspend { authSession.isAuthenticated() } returns false
                everySuspend { authSession.checkServerStatus() } calls { awaitCancellation() }
                val repository = createRepository(storage = storage, authSession = authSession)

                val caller = launch { repository.setServerUrl(ServerUrl("https://new.example.com")) }
                runCurrent()
                repository.activeUrl.value shouldBe null
                caller.cancelAndJoin()

                repository.activeUrl.value shouldBe ServerUrl("https://new.example.com")
            }
        }

        // ========== A malformed stored remote URL reads as none ==========

        test("getRemoteUrl reads a stored value that is not an http(s) URL as null instead of throwing") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("server_remote_url") } returns "example.com"
                val repository = createRepository(storage = storage)

                repository.getRemoteUrl() shouldBe null
            }
        }

        test("getActiveUrl with no active or local URL and a malformed stored remote URL returns null") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.read("server_url") } returns null
                everySuspend { storage.readCredential("server_url") } returns null
                everySuspend { storage.read("server_remote_url") } returns "example.com"
                val repository = createRepository(storage = storage)

                repository.getActiveUrl() shouldBe null
            }
        }

        // ========== Host change clears the session ==========
        //
        // The tokens on this device were issued by the old host and mean nothing to a new one, yet
        // the HTTP client attaches them to every request it rewrites onto the persisted URL. A change
        // of HOST therefore wipes them first — the same response ReconnectionSupervisor gives to a
        // changed instance id — and drops the connected-id / active / remote pairing that belonged
        // to the old host. Same-host writes (port, scheme) keep the session: offline-first as before.

        test("setServerUrl clears credentials and the stale URL pairing when the host changes while authenticated") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                everySuspend { storage.read("server_url") } returns "https://example.com"
                everySuspend { storage.readCredential("server_url") } returns "https://example.com"
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.read("server_remote_url") } returns null
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { authSession.isAuthenticated() } returns true
                everySuspend { authSession.clearAuthTokens() } returns Unit
                everySuspend { authSession.initializeAuthState() } returns Unit
                everySuspend { authSession.checkServerStatus() } returns DomainAuthState.NeedsLogin()
                val repository = createRepository(storage = storage, authSession = authSession)

                repository.setServerUrl(ServerUrl("https://other.example.com"))

                verifySuspend { authSession.clearAuthTokens() }
                verifySuspend { storage.delete("connected_server_id") }
                verifySuspend { storage.delete("active_url") }
                verifySuspend { storage.delete("server_remote_url") }
                verifySuspend { storage.save("server_url", "https://other.example.com") }
            }
        }

        test("a new server's address that can't be stored leaves none, rather than the old server's") {
            runTest {
                val disk = InMemorySecureStorage().apply { save("server_url", "https://old.example.com") }
                val storage =
                    object : SecureStorage by disk {
                        override suspend fun save(
                            key: String,
                            value: String,
                        ): Unit = throw SecureStorageUnavailableException(key)
                    }
                val authSession = createMockAuthSession()
                everySuspend { authSession.clearAuthTokens() } returns Unit
                val repository = createRepository(storage = storage, authSession = authSession)

                shouldThrow<SecureStorageUnavailableException> {
                    repository.setServerUrl(ServerUrl("https://new.example.com"))
                }

                disk.read("server_url") shouldBe null
            }
        }

        test("an old address that can't be read stops a change of server, so no token follows to the new one") {
            runTest {
                val disk = InMemorySecureStorage().apply { save("server_url", "https://old.example.com") }
                val repository = createRepository(storage = unreadable(disk))

                shouldThrow<SecureStorageUnavailableException> {
                    repository.setServerUrl(ServerUrl("https://new.example.com"))
                }

                disk.read("server_url") shouldBe "https://old.example.com"
            }
        }

        test("Change Server forgets nothing when it can't read where the library came from") {
            runTest {
                val disk =
                    InMemorySecureStorage().apply {
                        save("server_url", "https://old.example.com")
                        save("connected_server_id", "server-a")
                    }
                val authSession = mock<AuthSession>(MockMode.autoUnit)
                val repository = createRepository(storage = unreadable(disk), authSession = authSession)

                shouldThrow<SecureStorageUnavailableException> { repository.disconnectFromServer() }

                disk.read("server_url") shouldBe "https://old.example.com"
                disk.read("connected_server_id") shouldBe "server-a"
                verifySuspend(VerifyMode.not) { authSession.clearAuthTokens() }
            }
        }

        test("forgetting a server's address removes all three and publishes that there is none") {
            runTest {
                val disk = InMemorySecureStorage()
                val keys = ["server_url", "active_url", "server_remote_url"]
                for (key in keys) disk.save(key, "https://old.example.com")
                val repository = createRepository(storage = disk)
                repository.setActiveUrl(ServerUrl("https://old.example.com"))

                repository.forgetServerAddress()

                for (key in keys) disk.read(key) shouldBe null
                repository.activeUrl.value shouldBe null
            }
        }

        test("server ids that can't be read right now are never taken for none") {
            runTest {
                val storage =
                    object : SecureStorage by InMemorySecureStorage() {
                        override suspend fun readCredential(key: String): String? = throw SecureStorageUnavailableException(key)
                    }
                val repository = createRepository(storage = storage)

                shouldThrow<SecureStorageUnavailableException> { repository.getLibraryServerId() }
                shouldThrow<SecureStorageUnavailableException> { repository.getConnectedServerId() }
            }
        }

        test("setServerUrl keeps the session when only the port or scheme changes on the same host") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                everySuspend { storage.read("server_url") } returns "http://example.com:8080"
                everySuspend { storage.readCredential("server_url") } returns "http://example.com:8080"
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { authSession.isAuthenticated() } returns true
                everySuspend { authSession.clearAuthTokens() } returns Unit
                everySuspend { authSession.initializeAuthState() } returns Unit
                val repository = createRepository(storage = storage, authSession = authSession)

                repository.setServerUrl(ServerUrl("https://example.com"))

                verifySuspend(VerifyMode.not) { authSession.clearAuthTokens() }
                verifySuspend(VerifyMode.not) { storage.delete(any()) }
                verifySuspend { storage.save("server_url", "https://example.com") }
                verifySuspend { authSession.initializeAuthState() }
            }
        }

        test("setServerUrl on a fresh install with no stored URL clears nothing") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                everySuspend { storage.read("server_url") } returns null
                everySuspend { storage.readCredential("server_url") } returns null
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.read("server_remote_url") } returns null
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { authSession.isAuthenticated() } returns false
                everySuspend { authSession.clearAuthTokens() } returns Unit
                everySuspend { authSession.checkServerStatus() } returns DomainAuthState.NeedsLogin()
                val repository = createRepository(storage = storage, authSession = authSession)

                repository.setServerUrl(ServerUrl("https://example.com"))

                verifySuspend(VerifyMode.not) { authSession.clearAuthTokens() }
                verifySuspend(VerifyMode.not) { storage.delete(any()) }
                verifySuspend { storage.save("server_url", "https://example.com") }
                verifySuspend { authSession.checkServerStatus() }
            }
        }

        // Asked first whether anyone is signed in, a token that can't be read right now answers "no", and went on to
        // the new server with the first request after storage came back.
        test("setServerUrl on a host change clears the credentials even when none can be seen") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                everySuspend { storage.read("server_url") } returns "https://example.com"
                everySuspend { storage.readCredential("server_url") } returns "https://example.com"
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.read("server_remote_url") } returns null
                everySuspend { storage.save(any(), any()) } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { authSession.isAuthenticated() } returns false
                everySuspend { authSession.clearAuthTokens() } returns Unit
                everySuspend { authSession.checkServerStatus() } returns DomainAuthState.NeedsLogin()
                val repository = createRepository(storage = storage, authSession = authSession)

                repository.setServerUrl(ServerUrl("https://other.example.com"))

                verifySuspend { authSession.clearAuthTokens() }
                verifySuspend { storage.delete("connected_server_id") }
                verifySuspend { storage.delete("active_url") }
                verifySuspend { storage.delete("server_remote_url") }
                verifySuspend { authSession.checkServerStatus() }
            }
        }

        test("setServerUrl changes nothing while the address it replaces can't be read: it may be another server's") {
            runTest {
                val storage = OutOfReachStorage().apply { save("server_url", "https://old.example.com") }
                storage.isOut = true
                val repository = createRepository(storage = storage)

                shouldThrow<SecureStorageUnavailableException> {
                    repository.setServerUrl(ServerUrl("https://new.example.com"))
                }

                storage.isOut = false
                storage.read("server_url") shouldBe "https://old.example.com"
            }
        }

        test("Change Server forgets nothing while where the library came from can't be told") {
            runTest {
                val storage = OutOfReachStorage().apply { save("connected_server_id", "server-a") }
                storage.isOut = true
                val repository =
                    createRepository(storage = storage, authSession = mock<AuthSession>(MockMode.autoUnit))

                shouldThrow<SecureStorageUnavailableException> { repository.disconnectFromServer() }

                storage.isOut = false
                storage.read("connected_server_id") shouldBe "server-a"
            }
        }

        test("preferences that can't be read at launch are read once the stored sign-in can be") {
            runTest {
                val storage = OutOfReachStorage()
                storage.save("theme_mode", ThemeMode.DARK.toStorageString())
                storage.save("server_url", "https://api.example.com")
                storage.isOut = true
                val auth = FakeAuthSession(authState = DomainAuthState.NeedsLogin(storedSignInUnreadable = true))
                val repository = createRepository(storage = storage, authSession = auth)

                val reading = launch { repository.initializeLocalPreferences() }
                runCurrent()
                repository.themeMode.value shouldBe ThemeMode.SYSTEM

                storage.isOut = false
                auth.authState.value = DomainAuthState.SessionLapsed(UserId("u1"))
                runCurrent()

                repository.themeMode.value shouldBe ThemeMode.DARK
                repository.activeUrl.value shouldBe ServerUrl("https://api.example.com")
                reading.isCompleted shouldBe true
            }
        }

        fun disconnectRig(
            libraryServerId: String?,
            connectedServerId: String?,
        ): Pair<SecureStorage, SettingsRepositoryImpl> {
            val storage = createMockStorage()
            val authSession = mock<AuthSession>(MockMode.autoUnit)
            everySuspend { storage.read(any()) } returns null
            everySuspend { storage.readCredential("library_server_id") } returns libraryServerId
            everySuspend { storage.readCredential("connected_server_id") } returns connectedServerId
            everySuspend { storage.save(any(), any()) } returns Unit
            everySuspend { storage.delete(any()) } returns Unit
            everySuspend { authSession.initializeAuthState() } returns Unit
            return storage to createRepository(storage = storage, authSession = authSession)
        }

        // 2026-09-25: Change Server forgets the connection — so on an install from before the
        // library's origin was recorded, the only record of which server the local library came
        // from was deleted before a new server could be compared against it, and a different
        // server's data landed on top of the old library.
        test("Change Server records where the library came from before it forgets the connection") {
            runTest {
                val [storage, repository] = disconnectRig(libraryServerId = null, connectedServerId = "server-a")

                repository.disconnectFromServer()

                verifySuspend { storage.save("library_server_id", "server-a") }
                verifySuspend { storage.delete("connected_server_id") }
            }
        }

        test("Change Server leaves an already-recorded library origin alone") {
            runTest {
                val [storage, repository] = disconnectRig(libraryServerId = "server-a", connectedServerId = "server-x")

                repository.disconnectFromServer()

                verifySuspend(VerifyMode.not) { storage.save("library_server_id", any()) }
            }
        }

        test("getServerUrl returns stored URL") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("server_url") } returns "https://api.example.com"
                val repository = createRepository(storage = storage)

                repository.getServerUrl() shouldBe ServerUrl("https://api.example.com")
            }
        }

        test("initializeLocalPreferences seeds activeUrl from the authoritative store (SOT-1)") {
            runTest {
                // autofill so the many unrelated preference reads return null/defaults; only the
                // active URL matters here.
                val storage = mock<SecureStorage>(MockMode.autofill)
                everySuspend { storage.read("active_url") } returns "https://api.example.com"
                val repository = createRepository(storage = storage)

                // Before init, the reactive projection is the lossy `null` (SOT-1).
                repository.activeUrl.value shouldBe null

                repository.initializeLocalPreferences()

                // After init, it reflects the configured server rather than a misleading null.
                repository.activeUrl.value shouldBe ServerUrl("https://api.example.com")
            }
        }

        test("getServerUrl returns null when not configured") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("server_url") } returns null
                val repository = createRepository(storage = storage)

                repository.getServerUrl() shouldBe null
            }
        }

        test("disconnectFromServer drops auth and URL plumbing then re-derives state") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                everySuspend { authSession.clearAuthTokens() } returns Unit
                everySuspend { authSession.clearPendingRegistration() } returns Unit
                everySuspend { authSession.initializeAuthState() } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { storage.read(any()) } returns null
                everySuspend { storage.readCredential(any()) } returns null
                val repository = createRepository(storage = storage, authSession = authSession)

                repository.disconnectFromServer()

                verifySuspend { authSession.clearAuthTokens() }
                verifySuspend { authSession.clearPendingRegistration() }
                verifySuspend { storage.delete("server_url") }
                verifySuspend { storage.delete("server_remote_url") }
                verifySuspend { storage.delete("active_url") }
                verifySuspend { storage.delete("connected_library_id") }
                verifySuspend { authSession.initializeAuthState() }
            }
        }

        test("a disconnect finishes though the screen that asked for it goes as soon as the sign-in does") {
            runTest {
                val storage = createMockStorage()
                val authSession = createMockAuthSession()
                lateinit var screen: Job
                everySuspend { authSession.clearAuthTokens() } calls { screen.cancel() }
                everySuspend { authSession.clearPendingRegistration() } returns Unit
                everySuspend { authSession.initializeAuthState() } returns Unit
                everySuspend { storage.delete(any()) } calls { yield() }
                everySuspend { storage.read(any()) } returns null
                everySuspend { storage.readCredential(any()) } returns null
                val repository = createRepository(storage = storage, authSession = authSession)

                screen = launch { repository.disconnectFromServer() }
                screen.join()

                verifySuspend { storage.delete("server_url") }
                verifySuspend { authSession.initializeAuthState() }
            }
        }

        test("hasServerConfigured returns true when URL configured") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("server_url") } returns "https://api.example.com"
                val repository = createRepository(storage = storage)

                repository.hasServerConfigured() shouldBe true
            }
        }

        test("hasServerConfigured returns false when URL not configured") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.read("server_url") } returns null
                val repository = createRepository(storage = storage)

                repository.hasServerConfigured() shouldBe false
            }
        }

        // ========== Active URL change-signal ==========

        test("setActiveUrl persists the active URL and publishes it") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.save("active_url", "http://192.168.1.10:8080") } returns Unit
                everySuspend { storage.read("active_url") } returns "http://192.168.1.10:8080"
                val repository = createRepository(storage = storage)

                repository.activeUrl.test {
                    awaitItem() // current value (null initial)
                    repository.setActiveUrl(ServerUrl("http://192.168.1.10:8080"))
                    awaitItem()?.value shouldBe "http://192.168.1.10:8080"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        // ========== Connected mDNS server id + local URL follow ==========

        test("setConnectedServerId persists and getConnectedServerId reads it back") {
            runTest {
                val storage = createMockStorage()
                val repository = createRepository(storage = storage)
                everySuspend { storage.save("connected_server_id", "abc-123") } returns Unit
                everySuspend { storage.delete(any()) } returns Unit
                everySuspend { storage.readCredential("connected_server_id") } returns "abc-123"

                repository.setConnectedServerId("abc-123")

                repository.getConnectedServerId() shouldBe "abc-123"
            }
        }

        test("setConnectedServerId null clears it") {
            runTest {
                val storage = createMockStorage()
                val repository = createRepository(storage = storage)
                everySuspend { storage.delete(any()) } returns Unit

                repository.setConnectedServerId(null)

                verifySuspend { storage.delete("connected_server_id") }
            }
        }

        test("updateLocalUrl saves the local URL and publishes activeUrl") {
            runTest {
                val storage = createMockStorage()
                everySuspend { storage.save("server_url", "http://192.168.1.20:8080") } returns Unit
                everySuspend { storage.read("active_url") } returns null
                everySuspend { storage.read("server_url") } returns "http://192.168.1.20:8080"
                everySuspend { storage.read("server_remote_url") } returns null
                val repository = createRepository(storage = storage)

                repository.activeUrl.test {
                    awaitItem() // current value (null initial)
                    repository.updateLocalUrl(ServerUrl("http://192.168.1.20:8080"))
                    awaitItem()?.value shouldBe "http://192.168.1.20:8080"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        // ========== Connection-health persistence (peer version + outdated dismissal) ==========
        //
        // The join/split round-trip, the malformed-value guard, and the delete-on-null branch are
        // real persistence code that mocks can't exercise — these use a stateful in-memory
        // SecureStorage so a fresh instance genuinely re-hydrates what a prior one wrote.

        test("setPeerServerVersion round-trips through storage on re-hydrate") {
            runTest {
                val storage = InMemorySecureStorage()
                createRepository(storage = storage).setPeerServerVersion("0.7.0", "v1")

                val rehydrated = createRepository(storage = storage)
                rehydrated.initializeLocalPreferences()

                rehydrated.peerServerVersion.value shouldBe "0.7.0"
                rehydrated.peerServerApi.value shouldBe "v1"
            }
        }

        test("setOutdatedDismissedFor round-trips the pair through storage on re-hydrate") {
            runTest {
                val storage = InMemorySecureStorage()
                createRepository(storage = storage).setOutdatedDismissedFor("0.6.0" to "0.7.0")

                val rehydrated = createRepository(storage = storage)
                rehydrated.initializeLocalPreferences()

                rehydrated.outdatedDismissedFor.value shouldBe ("0.6.0" to "0.7.0")
            }
        }

        test("setOutdatedDismissedFor(null) clears the persisted pair (delete branch)") {
            runTest {
                val storage = InMemorySecureStorage()
                val repository = createRepository(storage = storage)
                repository.setOutdatedDismissedFor("0.6.0" to "0.7.0")
                repository.setOutdatedDismissedFor(null)

                val rehydrated = createRepository(storage = storage)
                rehydrated.initializeLocalPreferences()

                rehydrated.outdatedDismissedFor.value shouldBe null
            }
        }

        test("the loaded book id is device-local storage: saved, read back by a fresh repository, cleared by null") {
            runTest {
                val storage = InMemorySecureStorage()
                val repository = createRepository(storage = storage)
                repository.readLoadedBookId() shouldBe null
                repository.saveLoadedBookId("book-7")
                createRepository(storage = storage).readLoadedBookId() shouldBe "book-7"
                repository.saveLoadedBookId(null)
                createRepository(storage = storage).readLoadedBookId() shouldBe null
            }
        }

        test("the loaded-book seed flag is device-local storage: unset, then set for a fresh repository too") {
            runTest {
                val storage = InMemorySecureStorage()
                val repository = createRepository(storage = storage)
                repository.readLoadedBookMigrated() shouldBe false
                repository.saveLoadedBookMigrated()
                createRepository(storage = storage).readLoadedBookMigrated() shouldBe true
                repository.saveLoadedBookId(null)
                createRepository(storage = storage).readLoadedBookMigrated() shouldBe true
            }
        }

        test("a malformed persisted dismissal value hydrates to null (guard)") {
            runTest {
                val storage = InMemorySecureStorage()
                storage.save("outdated_dismissed", "garbage")

                val repository = createRepository(storage = storage)
                repository.initializeLocalPreferences()

                repository.outdatedDismissedFor.value shouldBe null
            }
        }
    })

/** Storage whose every stored value is out of reach while [isOut], which a plain read folds into null as Android's does. */
private class OutOfReachStorage(
    private val disk: InMemorySecureStorage = InMemorySecureStorage(),
) : SecureStorage by disk {
    var isOut = false

    override suspend fun read(key: String): String? = if (isOut) null else disk.read(key)

    override suspend fun readCredential(key: String): String? =
        disk.read(key)?.also { if (isOut) throw SecureStorageUnavailableException(key) }
}

/** [disk] during an outage on Android: a plain read folds it into "absent", a credential read reports it. */
private fun unreadable(disk: SecureStorage): SecureStorage =
    object : SecureStorage by disk {
        override suspend fun read(key: String): String? = null

        override suspend fun readCredential(key: String): String? = throw SecureStorageUnavailableException(key)
    }

/** Stateful in-memory [SecureStorage] so persistence round-trips are exercised, not mocked. */
private class InMemorySecureStorage : SecureStorage {
    private val store = mutableMapOf<String, String>()

    override suspend fun save(
        key: String,
        value: String,
    ) {
        store[key] = value
    }

    override suspend fun read(key: String): String? = store[key]

    override suspend fun delete(key: String) {
        store.remove(key)
    }

    override suspend fun clear() {
        store.clear()
    }
}
