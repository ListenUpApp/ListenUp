package com.calypsan.listenup.client.presentation.startup

import com.calypsan.listenup.api.LibraryAdminService
import com.calypsan.listenup.api.dto.SetupStatus
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.test.fake.BusyDatabase
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Tests for AppStartupViewModel.
 *
 * Tests cover:
 * - Initial state and library setup check
 * - onAppBackgrounded() records timestamp
 * - onAppForegrounded() behavior for short vs long background periods
 * - Threshold constant value
 *
 * Uses Mokkery for mocking and follows Given-When-Then style.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppStartupViewModelTest :
    FunSpec({
        val testDispatcher = StandardTestDispatcher()

        beforeTest { Dispatchers.setMain(testDispatcher) }
        afterTest { Dispatchers.resetMain() }

        // ========== Test Data Factories ==========

        fun createMockUserRepository(): UserRepository = mock<UserRepository>()

        // readiness derives from the sync layer's scan signal; these tests don't drive a scan, so a
        // not-scanning stub is all the aggregator needs. hasLocalLibrary() defaults to false so that
        // existing failure tests still expect CheckFailed — only tests that explicitly opt in to
        // hasLocalLibrary() = true will observe the offline-fallback path.
        fun createMockSyncRepository(hasLocalLibrary: Boolean = false): SyncRepository {
            val sync = mock<SyncRepository>()
            every { sync.buildingInitialLibrary } returns MutableStateFlow(false)
            every { sync.scanProgress } returns MutableStateFlow(null)
            everySuspend { sync.hasLocalLibrary() } returns hasLocalLibrary
            return sync
        }

        fun libraryAdminChannel(service: LibraryAdminService = mock()): RpcChannel<LibraryAdminService> = RpcChannel.forTest(service)

        // The setup check now runs off authState transitions to Authenticated, so the VM needs an
        // AuthSession. Default to already-Authenticated so existing tests exercise the check as before.
        fun createMockAuthSession(
            authState: AuthState = AuthState.Authenticated(UserId("user-001"), SessionId("session-001")),
        ): AuthSession {
            val session = mock<AuthSession>()
            every { session.authState } returns MutableStateFlow(authState)
            return session
        }

        fun createTestUser(
            id: String = "user-001",
            isAdmin: Boolean = false,
        ): User =
            User(
                id =
                    UserId(id),
                email = "test@example.com",
                displayName = "Test User",
                firstName = null,
                lastName = null,
                isAdmin = isAdmin,
                tagline = null,
                createdAtMs = 1_704_067_200_000L,
                updatedAtMs = 1_704_153_600_000L,
            )

        // ========== Threshold Constant Tests ==========

        test("BACKGROUND_THRESHOLD_MS is 30 minutes") {
            // Given/When/Then
            val expectedMs = 30 * 60 * 1000L
            AppStartupViewModel.BACKGROUND_THRESHOLD_MS shouldBe expectedMs
        }

        // ========== Initial State Tests ==========

        test("initial state has isChecking true") {
            runTest {
                // Given
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } returns null
                everySuspend { userRepository.getCurrentUser() } returns null

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())

                // Then - initial state before coroutine completes
                viewModel.state.value.isChecking shouldBe true
            }
        }

        test("initial check completes and sets isChecking false for non-admin user") {
            runTest {
                // Given
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                val regularUser = createTestUser(isAdmin = false)
                everySuspend { userRepository.refreshCurrentUser() } returns regularUser
                everySuspend { userRepository.getCurrentUser() } returns regularUser

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Then
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe false
            }
        }

        test("initial check completes and sets needsLibrarySetup true for admin when library needs setup") {
            runTest {
                // Given
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Success(SetupStatus(needsSetup = true))

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Then
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe true
            }
        }

        // Regression: the VM is created eagerly at app launch (before login). The setup check
        // must NOT run at construction against a null/unauthenticated user — it must run when
        // authState becomes Authenticated, and re-run on that transition. Before the fix, the
        // init-time check resolved a null user, cached "no setup needed", and never re-ran after
        // the user registered, stranding the admin on the homepage instead of the wizard.
        test("setup check runs on transition to Authenticated, not at construction") {
            runTest {
                // Given - admin + a library that needs setup, but NOT yet authenticated
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Success(SetupStatus(needsSetup = true))
                val authState = MutableStateFlow<AuthState>(AuthState.NeedsLogin(openRegistration = false))
                val authSession = mock<AuthSession>()
                every { authSession.authState } returns authState

                // When - constructed before login (as MainActivity does at app launch)
                val viewModel = AppStartupViewModel(userRepository, channel, authSession, createMockSyncRepository())
                advanceUntilIdle()

                // Then - no premature check; not dropped into the wizard
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe false

                // When - the user authenticates (creates the account)
                authState.value = AuthState.Authenticated(UserId("user-001"), SessionId("session-001"))
                advanceUntilIdle()

                // Then - the check runs against the authenticated admin → routes to the wizard
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe true
            }
        }

        // ========== onAppBackgrounded Tests ==========

        test("onAppBackgrounded records timestamp") {
            runTest {
                // Given
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } returns null
                everySuspend { userRepository.getCurrentUser() } returns null
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // When
                viewModel.onAppBackgrounded()

                // Then
                viewModel.state.value.backgroundedAtMs
                    .shouldNotBeNull()
            }
        }

        // ========== onAppForegrounded Tests ==========

        test("onAppForegrounded does nothing when backgroundedAtMs is null") {
            runTest {
                // Given
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } returns null
                everySuspend { userRepository.getCurrentUser() } returns null
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Verify backgroundedAtMs is null before the call
                viewModel.state.value.backgroundedAtMs shouldBe null
                val isCheckingBefore = viewModel.state.value.isChecking

                // When
                viewModel.onAppForegrounded()
                advanceUntilIdle()

                // Then - state unchanged
                viewModel.state.value.isChecking shouldBe isCheckingBefore
            }
        }

        test("onAppForegrounded does NOT reset isChecking for short background period") {
            runTest {
                // Given
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } returns null
                everySuspend { userRepository.getCurrentUser() } returns null
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Initial check is complete, isChecking should be false
                viewModel.state.value.isChecking shouldBe false

                // Simulate backgrounding and immediate foregrounding (short period)
                viewModel.onAppBackgrounded()

                // When - foreground immediately (elapsed time ~0ms, well under 30 min threshold)
                viewModel.onAppForegrounded()
                advanceUntilIdle()

                // Then - isChecking should still be false (no re-check triggered)
                viewModel.state.value.isChecking shouldBe false
            }
        }

        // ========== Setup-status Failure Tests ==========

        test("admin getSetupStatus failure surfaces setupCheckFailed not silent Shell") {
            runTest {
                // Given - admin user, setup-status check fails (e.g. transient network error)
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Failure(TransportError.NetworkUnavailable())

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Then - check is settled, failure surfaced, NOT forced into the wizard
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.setupCheckFailed shouldBe true
                viewModel.state.value.needsLibrarySetup shouldBe false
            }
        }

        test("setup-check failure does NOT swallow CancellationException into setupCheckFailed") {
            runTest {
                // Given - admin user, no local library so the check flows to the server path; setup-status
                // fails, and resolveOfflineOrFail's local-library re-probe is cancelled mid-flight (the
                // coroutine scope is being torn down). The sequential stub makes the first probe (the
                // local-first top check) report "no library" and the second (inside resolveOfflineOrFail)
                // throw — so this exercises that resolveOfflineOrFail suspendRunCatching CE guard directly.
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Failure(TransportError.NetworkUnavailable())
                val sync = createMockSyncRepository()
                var probed = false
                everySuspend { sync.hasLocalLibrary() } calls {
                    if (!probed) {
                        probed = true
                        false
                    } else {
                        throw CancellationException("scope cancelled")
                    }
                }

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), sync)
                advanceUntilIdle()

                // Then - cancellation must propagate, not be mistaken for "no local library" and
                // surfaced as the retryable-error wall.
                viewModel.state.value.setupCheckFailed shouldBe false
            }
        }

        test("admin getSetupStatus success needsSetup true sets needsLibrarySetup not failed") {
            runTest {
                // Given
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Success(SetupStatus(needsSetup = true))

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Then
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe true
                viewModel.state.value.setupCheckFailed shouldBe false
            }
        }

        test("non-admin is never blocked or failed by setup-status") {
            runTest {
                // Given - non-admin user; getSetupStatus must never be consulted
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                val regularUser = createTestUser(isAdmin = false)
                everySuspend { userRepository.refreshCurrentUser() } returns regularUser
                everySuspend { userRepository.getCurrentUser() } returns regularUser

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Then
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe false
                viewModel.state.value.setupCheckFailed shouldBe false
            }
        }

        test("retryLibrarySetupCheck re-runs the check after a transient failure") {
            runTest {
                // Given - admin user; first check fails, then the next check succeeds
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Failure(TransportError.NetworkUnavailable())

                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()
                viewModel.state.value.setupCheckFailed shouldBe true

                // Flip the stub to success and retry
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Success(SetupStatus(needsSetup = false))

                // When
                viewModel.retryLibrarySetupCheck()
                advanceUntilIdle()

                // Then - failure cleared, check settled, no wizard
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.setupCheckFailed shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe false
            }
        }

        test("onAppForegrounded preserves needsLibrarySetup state for short background period") {
            runTest {
                // Given - admin user with library needing setup
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Success(SetupStatus(needsSetup = true))

                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Verify initial state
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe true

                // Simulate short background period
                viewModel.onAppBackgrounded()

                // When - foreground after short period
                viewModel.onAppForegrounded()
                advanceUntilIdle()

                // Then - state preserved, no re-check
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe true
            }
        }

        // ========== Offline-first Fallback Tests ==========

        // Regression: a returning admin with a cached local library must NOT be stranded on a
        // "Library Check Failed" wall when the server is unreachable at startup. The setup check
        // only matters for a FRESH admin (no library yet). When books exist locally, the VM must
        // resolve to Ready so the offline library is accessible.
        test("admin getSetupStatus failure resolves to Ready when a local library exists") {
            runTest {
                // Given - admin user, setup-status check fails (server unreachable offline)
                //         but a library is already cached in local Room
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Failure(TransportError.NetworkUnavailable())
                // hasLocalLibrary = true: returning user with a cached library
                val syncRepository = createMockSyncRepository(hasLocalLibrary = true)

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), syncRepository)
                advanceUntilIdle()

                // Then - opens offline, NOT stranded on the error wall
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.setupCheckFailed shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
            }
        }

        // Complement: when there is genuinely no local library (fresh admin, first startup offline),
        // the retryable error wall is the correct and honest response.
        test("admin getSetupStatus failure surfaces CheckFailed when no local library exists") {
            runTest {
                // Given - admin user, setup-status check fails and no local library
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns
                    AppResult.Failure(TransportError.NetworkUnavailable())
                // hasLocalLibrary = false: fresh admin, no cache yet
                val syncRepository = createMockSyncRepository(hasLocalLibrary = false)

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), syncRepository)
                advanceUntilIdle()

                // Then - retryable error surfaced (honest over silent for genuine no-library case)
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.setupCheckFailed shouldBe true
                viewModel.state.value.needsLibrarySetup shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.CheckFailed
            }
        }

        // Regression: when the server is unreachable at cold start, the setup check's RPC calls
        // (refreshCurrentUser / getSetupStatus over the /api/rpc/authed WebSocket) can hang forever —
        // Ktor's HttpTimeout does not bound a post-WebSocket-upgrade RPC stall on Darwin/URLSession.
        // Without an overall timeout the check never resolves, readiness stays Checking, and iOS shows
        // the splash screen indefinitely. The check must bound itself and fall through to the offline
        // resolution so the app is never stranded on the splash.
        test("setup check that hangs against an unreachable server times out and resolves, not an infinite splash") {
            runTest {
                // Given - the current-user RPC never returns (the unreachable-server stall)
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } calls { awaitCancellation() }
                everySuspend { userRepository.getCurrentUser() } returns null
                val syncRepository = createMockSyncRepository(hasLocalLibrary = false)

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), syncRepository)
                advanceUntilIdle()

                // Then - the check timed out and resolved offline instead of hanging on Checking. With
                // no local library the honest CheckFailed wall shows (→ MainTabView), dismissing splash.
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.checkResolved shouldBe true
                viewModel.readiness.value shouldBe LibraryReadiness.CheckFailed
            }
        }

        test("a database busy past the time limit doesn't leave the splash up either") {
            runTest {
                // Given - refreshing the user waits to write to a database another writer holds
                val database = BusyDatabase()
                val userRepository = createMockUserRepository()
                everySuspend { userRepository.refreshCurrentUser() } calls { database.read() }
                everySuspend { userRepository.getCurrentUser() } returns null

                // When
                val viewModel =
                    AppStartupViewModel(userRepository, libraryAdminChannel(), createMockAuthSession(), createMockSyncRepository())
                advanceUntilIdle()

                // Then - the check ended at its limit and the retry wall shows
                database.heardTimeout shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.CheckFailed
            }
        }

        test("a database that answers no read either leaves the retry screen, not the splash") {
            runTest {
                // Given - the write and, as with the browser's one connection, every read after it wait for another writer
                val database = BusyDatabase()
                val userRepository = createMockUserRepository()
                everySuspend { userRepository.refreshCurrentUser() } calls { database.read() }
                everySuspend { userRepository.getCurrentUser() } returns null
                val syncRepository = createMockSyncRepository()
                var reads = 0
                everySuspend { syncRepository.hasLocalLibrary() } calls { if (reads++ == 0) false else database.read() }
                val authSession = createMockAuthSession()

                // When
                val viewModel = AppStartupViewModel(userRepository, libraryAdminChannel(), authSession, syncRepository)
                advanceUntilIdle()

                // Then - whether there is a library isn't known, so trying again is offered
                reads shouldBe 2
                database.heardTimeout shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.CheckFailed
            }
        }

        test("a database that answers no read either mounts a lapsed session's shell, to be checked again once signed in") {
            runTest {
                // Given - the write and, as with the browser's one connection, every read after it wait for another writer
                val database = BusyDatabase()
                val userRepository = createMockUserRepository()
                everySuspend { userRepository.refreshCurrentUser() } calls { database.read() }
                everySuspend { userRepository.getCurrentUser() } returns null
                val syncRepository = createMockSyncRepository()
                var reads = 0
                everySuspend { syncRepository.hasLocalLibrary() } calls { if (reads++ == 0) false else database.read() }
                val authSession = createMockAuthSession(AuthState.SessionLapsed(UserId("user-001")))

                // When
                val viewModel = AppStartupViewModel(userRepository, libraryAdminChannel(), authSession, syncRepository)
                advanceUntilIdle()

                // Then - the shell with its sign-in banner, and only provisionally
                reads shouldBe 2
                database.heardTimeout shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
                viewModel.state.value.resolvedWithoutCredentials shouldBe true
            }
        }

        // ========== Lapsed-session Cold Start Tests ==========

        // Regression (2026-08-16 stranding): a COLD START into AuthState.SessionLapsed deadlocked on
        // an opaque loading screen. The nav layer routes SessionLapsed into the same authenticated
        // shell as Authenticated (by design — offline library + "Sign in to sync" affordance), and
        // that shell overlays FullScreenLoadingIndicator while readiness == Checking. But the VM only
        // ran the library-setup check for Authenticated, so under SessionLapsed checkResolved stayed
        // false and readiness reported Checking forever — the affordance underneath was unreachable.
        // The check must run for SessionLapsed too: it resolves from LOCAL data first, so a lapsed
        // cold start with local content is Ready instantly, no live credentials needed.
        test("cold start into a lapsed session with a local library resolves Ready") {
            runTest {
                // Given - session lapsed (refresh token dead), but the library is cached in Room.
                // refreshCurrentUser returns null, as it does when the RPC fails on dead credentials.
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } returns null
                val authSession = createMockAuthSession(AuthState.SessionLapsed(UserId("user-001")))
                val syncRepository = createMockSyncRepository(hasLocalLibrary = true)

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, authSession, syncRepository)
                advanceUntilIdle()

                // Then - the lapsed shell mounts on the offline library; no eternal Checking overlay
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.checkResolved shouldBe true
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
            }
        }

        // Regression (code review of the 2026-08-16 stranding fix): a lapsed cold start with NO
        // local content used to fall through to the CheckFailed wall — a fillMaxSize() opaque
        // surface whose only action is Retry, painted OVER the "Sign in to sync" banner. Retry
        // re-runs the same check against the same dead credentials and fails identically, so the
        // wall is the original stranding wearing a different screen. Under a lapsed session the
        // check must resolve Ready instead: an empty shell with a working sign-in affordance is
        // strictly more escapable. The non-lapsed sibling above keeps CheckFailed — there the
        // retry is genuinely useful because the credentials are live and only the server is not.
        test("lapsed cold start with no local library and an unreachable server resolves Ready, not the retry wall") {
            runTest {
                // Given - session lapsed, nothing cached locally, and the current-user RPC hangs
                // (unreachable server) so the check must time out and resolve offline.
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } calls { awaitCancellation() }
                everySuspend { userRepository.getCurrentUser() } returns null
                val authSession = createMockAuthSession(AuthState.SessionLapsed(UserId("user-001")))
                val syncRepository = createMockSyncRepository(hasLocalLibrary = false)

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, authSession, syncRepository)
                advanceUntilIdle()

                // Then - the empty shell mounts with its sign-in banner; no retry-only wall
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.checkResolved shouldBe true
                viewModel.state.value.setupCheckFailed shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
            }
        }

        // The incident's exact shape: a lapsed session, an admin user still cached in Room, and an
        // empty local library. The check reaches the admin branch, getSetupStatus fails with the
        // typed SessionExpired, and the old resolveOfflineOrFail saw hasLocal == false and raised
        // the retry-only wall. Dead credentials cannot be retried into life, so this must land on
        // the escapable empty shell instead.
        test("lapsed cold start with a cached admin and no local library resolves Ready") {
            runTest {
                // Given - lapsed session; refreshCurrentUser returns null on the dead session, so the
                // check falls back to the cached admin and asks the server, which rejects it.
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                everySuspend { userRepository.refreshCurrentUser() } returns null
                everySuspend { userRepository.getCurrentUser() } returns createTestUser(isAdmin = true)
                everySuspend { service.getSetupStatus() } returns AppResult.Failure(AuthError.SessionExpired())
                val authSession = createMockAuthSession(AuthState.SessionLapsed(UserId("user-001")))
                val syncRepository = createMockSyncRepository(hasLocalLibrary = false)

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, authSession, syncRepository)
                advanceUntilIdle()

                // Then - Ready, so the shell + "Sign in to sync" banner render and the user can escape
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.checkResolved shouldBe true
                viewModel.state.value.setupCheckFailed shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
            }
        }

        // The other half of the fix: a Ready resolved under a lapsed session is PROVISIONAL — it was
        // reached without credentials, so the "does this admin still need the library wizard?"
        // question was never actually answered. When the user signs in from the lapsed shell the
        // check must re-run, or an admin whose library was never set up sits in an empty shell with
        // no wizard forever (the CheckFailed wall's manual retry used to cover this case).
        test("signing in from a lapsed empty shell re-runs the check and routes the admin to the wizard") {
            runTest {
                // Given - lapsed cold start, cached admin, no local library: resolves provisionally Ready
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns null
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns AppResult.Failure(AuthError.SessionExpired())
                val authState = MutableStateFlow<AuthState>(AuthState.SessionLapsed(UserId("user-001")))
                val authSession = mock<AuthSession>()
                every { authSession.authState } returns authState

                val viewModel = AppStartupViewModel(userRepository, channel, authSession, createMockSyncRepository())
                advanceUntilIdle()
                viewModel.readiness.value shouldBe LibraryReadiness.Ready

                // When - the user signs in from the banner and the server can finally answer
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns AppResult.Success(SetupStatus(needsSetup = true))
                authState.value = AuthState.Authenticated(UserId("user-001"), SessionId("session-001"))
                advanceUntilIdle()

                // Then - the provisional answer is replaced by the real one
                viewModel.state.value.needsLibrarySetup shouldBe true
                viewModel.readiness.value shouldBe LibraryReadiness.NeedsSetup
            }
        }

        // The browser's shape of the same trap: on plain-http LAN the store is in memory, so a reload
        // into a lapsed session has NO cached user at all, and refreshing one fails on the dead
        // session. "No user" is not "a known non-admin" — the answer is provisional, and signing in
        // must re-run the check, or an admin with an unconfigured server never sees the wizard.
        test("a lapsed cold start with no cached user is provisional, so signing in re-runs the check") {
            runTest {
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                everySuspend { userRepository.refreshCurrentUser() } returns null
                everySuspend { userRepository.getCurrentUser() } returns null
                val authState = MutableStateFlow<AuthState>(AuthState.SessionLapsed(UserId("user-001")))
                val authSession = mock<AuthSession>()
                every { authSession.authState } returns authState

                val viewModel = AppStartupViewModel(userRepository, channel, authSession, createMockSyncRepository())
                advanceUntilIdle()
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
                viewModel.state.value.resolvedWithoutCredentials shouldBe true

                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } returns AppResult.Success(SetupStatus(needsSetup = true))
                authState.value = AuthState.Authenticated(UserId("user-001"), SessionId("session-001"))
                advanceUntilIdle()

                viewModel.readiness.value shouldBe LibraryReadiness.NeedsSetup
            }
        }

        // ...but only a PROVISIONAL answer is re-resolved. A mid-session lapse must not re-run the
        // check: the answer was already resolved with live credentials, and re-running would flash
        // the opaque readiness overlay over a perfectly good shell. This pins the deliberate
        // "Authenticated ↔ SessionLapsed does not re-check" design the fix has to preserve.
        test("a mid-session lapse does NOT re-run the library-setup check") {
            runTest {
                // Given - authenticated with a local library: resolves Ready from local state
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } returns createTestUser(isAdmin = false)
                val sync = createMockSyncRepository(hasLocalLibrary = true)
                var localLibraryProbes = 0
                everySuspend { sync.hasLocalLibrary() } calls {
                    localLibraryProbes++
                    true
                }
                val authState = MutableStateFlow<AuthState>(AuthState.Authenticated(UserId("user-001"), SessionId("session-001")))
                val authSession = mock<AuthSession>()
                every { authSession.authState } returns authState

                val viewModel = AppStartupViewModel(userRepository, channel, authSession, sync)
                advanceUntilIdle()
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
                val probesAfterFirstCheck = localLibraryProbes

                // When - the session lapses mid-use
                authState.value = AuthState.SessionLapsed(UserId("user-001"))
                advanceUntilIdle()

                // Then - no second check ran, and the shell stays mounted
                localLibraryProbes shouldBe probesAfterFirstCheck
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
            }
        }

        // The original guard's purpose still holds: a genuinely unauthenticated state must NOT run
        // the check — resolving setup state before login caches a null-user answer (see the
        // "runs on transition to Authenticated" regression above).
        test("NeedsLogin does not run the check and readiness stays Checking") {
            runTest {
                // Given - not logged in at all
                val userRepository = createMockUserRepository()
                val channel = libraryAdminChannel()
                everySuspend { userRepository.refreshCurrentUser() } returns null
                everySuspend { userRepository.getCurrentUser() } returns null
                val authSession = createMockAuthSession(AuthState.NeedsLogin(openRegistration = false))

                // When
                val viewModel = AppStartupViewModel(userRepository, channel, authSession, createMockSyncRepository())
                advanceUntilIdle()

                // Then - no check ran; the login flow (not the readiness gate) owns this state
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.checkResolved shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.Checking
            }
        }

        // Offline-first responsiveness: a returning user already has the library in Room, so the app
        // is Ready the instant we can read local state — the splash must NOT wait on any server
        // round-trip. Server work (user refresh, setup-status, delta sync) is background reconciliation
        // that can only ever upgrade the experience, never gate it.
        test("resolves Ready instantly from a local library without any server round-trip") {
            runTest {
                // Given - admin with a cached local library; the setup-status RPC would hang forever if
                // the local-first path ever consulted it.
                val userRepository = createMockUserRepository()
                val service = mock<LibraryAdminService>()
                val channel = libraryAdminChannel(service)
                val adminUser = createTestUser(isAdmin = true)
                everySuspend { userRepository.refreshCurrentUser() } returns adminUser
                everySuspend { userRepository.getCurrentUser() } returns adminUser
                everySuspend { service.getSetupStatus() } calls { awaitCancellation() }
                val syncRepository = createMockSyncRepository(hasLocalLibrary = true)

                // When - run only the work scheduled at the current instant; do NOT advance virtual time
                // past any timeout.
                val viewModel = AppStartupViewModel(userRepository, channel, createMockAuthSession(), syncRepository)
                runCurrent()

                // Then - Ready is resolved synchronously from local content, before (and without) the
                // hanging server call. Pre-change the check would call getSetupStatus, hang, and stay
                // Checking here — only reaching Ready after the full timeout.
                viewModel.state.value.checkResolved shouldBe true
                viewModel.state.value.isChecking shouldBe false
                viewModel.state.value.needsLibrarySetup shouldBe false
                viewModel.readiness.value shouldBe LibraryReadiness.Ready
            }
        }
    })
