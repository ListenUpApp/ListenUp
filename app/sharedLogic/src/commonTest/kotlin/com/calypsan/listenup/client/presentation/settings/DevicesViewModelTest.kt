package com.calypsan.listenup.client.presentation.settings

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.LoginRequest
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.dto.auth.RegisterResult
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.SessionSummary
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Tests for [DevicesViewModel].
 *
 * Covers:
 * - Each row is named by the one function that names devices, with a last resort when nothing is known
 * - Secondary descriptor join (platform/version + client/version), blank-safe
 * - listSessions success → [DevicesUiState.Ready] with resolved rows
 * - revokeDevice success → reload reflects the removed row
 * - signOutOtherDevices → every other row goes, this device stays signed in
 * - listSessions failure → [DevicesUiState.Error]
 *
 * Uses a fake [AuthRepository] (no Mokkery) for hermetic seam-level testing.
 */
class DevicesViewModelTest :
    FunSpec({
        // viewModelScope runs on Dispatchers.Main. On the Apple lane that is the real main queue, which
        // nothing drains while runTest holds the main thread, so any work the ViewModel dispatches
        // there (combine yields) would never run. A test dispatcher puts it on runTest's scheduler.
        val testDispatcher = StandardTestDispatcher()

        beforeTest { Dispatchers.setMain(testDispatcher) }
        afterTest { Dispatchers.resetMain() }

        // ========== Pure resolution helpers ==========

        test("a row is named from everything the session knows about its device") {
            runTest {
                val repo =
                    fakeRepo(
                        [
                            summary("named", label = "Kitchen", deviceName = "iPhone", deviceModel = "iPhone15,2"),
                            summary("model", deviceName = "iPhone", deviceModel = "iPhone15,2"),
                            summary("browser", userAgent = "Mozilla/5.0 (X11; Linux x86_64) Gecko/20100101 Firefox/145.0"),
                            summary("nothing"),
                        ],
                    )
                DevicesViewModel(repo, ErrorBus(), FakeFeatureAvailabilities()).uiState.test {
                    val ready = awaitUntil { it is DevicesUiState.Ready } as DevicesUiState.Ready
                    ready.devices.map { it.displayName } shouldBe
                        ["Kitchen", "iPhone 14 Pro", "Firefox on Linux", "Unknown device"]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("secondary descriptor joins platform/version + client/version, blank-safe") {
            DevicesViewModel.secondaryOf(
                DeviceInfo(
                    platform = "iOS",
                    platformVersion = "17.2",
                    clientName = "ListenUp",
                    clientVersion = "1.0.0",
                ),
            ) shouldBe "iOS 17.2 · ListenUp 1.0.0"
            DevicesViewModel.secondaryOf(DeviceInfo(platform = "Android")) shouldBe "Android"
            DevicesViewModel.secondaryOf(null) shouldBe ""
        }

        // ========== Load ==========

        test("loads sessions into Ready") {
            runTest {
                val repo =
                    fakeRepo(
                        sessions = [summary(id = "s1", deviceModel = "Pixel 10")],
                    )
                val vm = DevicesViewModel(repo, ErrorBus(), FakeFeatureAvailabilities())
                vm.uiState.test {
                    val ready = awaitUntil { it is DevicesUiState.Ready }.shouldBeInstanceOf<DevicesUiState.Ready>()
                    ready.devices.map { it.displayName } shouldContain "Pixel 10"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a device approved from here joins the list once it has collected its session") {
            runTest {
                val phone = summary(id = "s1", deviceModel = "Pixel 10")
                val lists = ArrayDeque([[phone], [phone], [phone, summary(id = "s2", deviceName = "Living Room TV")]])
                val repo =
                    object : FakeAuthRepository() {
                        override suspend fun listSessions(): AppResult<List<SessionSummary>> = AppResult.Success(lists.removeFirst())
                    }
                val vm = DevicesViewModel(repo, ErrorBus(), FakeFeatureAvailabilities())
                vm.uiState.test {
                    val _ = awaitUntil { it is DevicesUiState.Ready }

                    vm.deviceApproved()
                    val ready = awaitUntil { it is DevicesUiState.Ready && it.devices.size == 2 } as DevicesUiState.Ready
                    ready.devices.last().displayName shouldBe "Living Room TV"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        // ========== Revoke ==========

        test("revokeDevice removes the row on success") {
            runTest {
                // First listSessions returns two rows, the second returns one (after revoke).
                val responses =
                    ArrayDeque(
                        [
                            [summary(id = "s1", deviceModel = "Pixel 10"), summary(id = "s2", deviceModel = "iPad")],
                            [summary(id = "s1", deviceModel = "Pixel 10")],
                        ],
                    )
                val repo =
                    object : FakeAuthRepository() {
                        override suspend fun listSessions(): AppResult<List<SessionSummary>> = AppResult.Success(responses.removeFirst())

                        override suspend fun revokeSession(sessionId: SessionId): AppResult<Unit> = AppResult.Success(Unit)
                    }
                val vm = DevicesViewModel(repo, ErrorBus(), FakeFeatureAvailabilities())
                vm.uiState.test {
                    val initial = awaitUntil { it is DevicesUiState.Ready }.shouldBeInstanceOf<DevicesUiState.Ready>()
                    initial.devices.map { it.displayName } shouldContain "iPad"

                    vm.revokeDevice("s2")

                    val after =
                        awaitUntil { it is DevicesUiState.Ready && it.devices.size == 1 }
                            .shouldBeInstanceOf<DevicesUiState.Ready>()
                    after.devices.map { it.displayName } shouldNotContain "iPad"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        // ========== Sign out all other devices ==========

        test("signOutOtherDevices keeps this device signed in and drops every other row") {
            runTest {
                val repo =
                    SignedInEverywhere(
                        summary(id = "here", deviceModel = "iPhone 17", current = true),
                        summary(id = "s2", deviceModel = "Pixel 10"),
                        summary(id = "s3", deviceModel = "iPad"),
                    )
                val vm = DevicesViewModel(repo, ErrorBus(), FakeFeatureAvailabilities())
                vm.uiState.test {
                    awaitUntil { it is DevicesUiState.Ready && it.devices.size == 3 }

                    vm.signOutOtherDevices()

                    val after =
                        awaitUntil { it !is DevicesUiState.Ready || it.devices.size != 3 }
                            .shouldBeInstanceOf<DevicesUiState.Ready>()
                    after.devices.map { it.sessionId } shouldBe ["here"]
                    after.devices.single().isCurrent shouldBe true
                    repo.liveSessionIds shouldBe setOf("here")
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        // ========== Failures and in-flight markers ==========

        test("a revoke that fails is reported on the error bus") {
            runTest {
                val refused = AuthError.SessionExpired()
                val repo =
                    object : FakeAuthRepository() {
                        override suspend fun listSessions(): AppResult<List<SessionSummary>> =
                            AppResult.Success([summary(id = "s2", deviceModel = "iPad")])

                        override suspend fun revokeSession(sessionId: SessionId): AppResult<Unit> = AppResult.Failure(refused)
                    }
                val errorBus = ErrorBus()
                val vm = DevicesViewModel(repo, errorBus, FakeFeatureAvailabilities())
                errorBus.errors.test {
                    vm.revokeDevice("s2")
                    awaitItem() shouldBe refused
                }
            }
        }

        test("a device being signed out is marked on its row while the request runs") {
            runTest {
                val gate = CompletableDeferred<AppResult<Unit>>()
                val repo =
                    object : FakeAuthRepository() {
                        override suspend fun listSessions(): AppResult<List<SessionSummary>> =
                            AppResult.Success([summary(id = "s2", deviceModel = "iPad")])

                        override suspend fun revokeSession(sessionId: SessionId): AppResult<Unit> = gate.await()
                    }
                val vm = DevicesViewModel(repo, ErrorBus(), FakeFeatureAvailabilities())
                vm.uiState.test {
                    awaitUntil { it is DevicesUiState.Ready }

                    vm.revokeDevice("s2")

                    awaitUntil { it is DevicesUiState.Ready && "s2" in it.signingOut }
                    gate.complete(AppResult.Failure(AuthError.SessionExpired()))
                    awaitUntil { it is DevicesUiState.Ready && it.signingOut.isEmpty() }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("signing out every other device shows it is working and cannot be sent twice") {
            runTest {
                val gate = CompletableDeferred<AppResult<Unit>>()
                var calls = 0
                val repo =
                    object : FakeAuthRepository() {
                        override suspend fun listSessions(): AppResult<List<SessionSummary>> =
                            AppResult.Success([summary(id = "here", current = true), summary(id = "s2")])

                        override suspend fun revokeOtherSessions(): AppResult<Unit> {
                            calls++
                            return gate.await()
                        }
                    }
                val vm = DevicesViewModel(repo, ErrorBus(), FakeFeatureAvailabilities())
                vm.uiState.test {
                    awaitUntil { it is DevicesUiState.Ready }

                    vm.signOutOtherDevices()
                    awaitUntil { it is DevicesUiState.Ready && it.signingOutOthers }
                    vm.signOutOtherDevices()

                    gate.complete(AppResult.Success(Unit))
                    awaitUntil { it is DevicesUiState.Ready && !it.signingOutOthers }
                    calls shouldBe 1
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("signing out every other device that fails is reported on the error bus") {
            runTest {
                val refused = AuthError.SessionExpired()
                val repo =
                    object : FakeAuthRepository() {
                        override suspend fun revokeOtherSessions(): AppResult<Unit> = AppResult.Failure(refused)
                    }
                val errorBus = ErrorBus()
                val vm = DevicesViewModel(repo, errorBus, FakeFeatureAvailabilities())
                errorBus.errors.test {
                    vm.signOutOtherDevices()
                    awaitItem() shouldBe refused
                }
            }
        }

        // ========== Error ==========

        test("load failure → Error") {
            runTest {
                val repo =
                    object : FakeAuthRepository() {
                        override suspend fun listSessions(): AppResult<List<SessionSummary>> = AppResult.Failure(AuthError.SessionExpired())
                    }
                val vm = DevicesViewModel(repo, ErrorBus(), FakeFeatureAvailabilities())
                vm.uiState.test {
                    awaitUntil { it is DevicesUiState.Error }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    })

// ========== Helpers ==========

private fun summary(
    id: String,
    label: String? = null,
    deviceName: String? = null,
    deviceModel: String? = null,
    userAgent: String? = null,
    current: Boolean = false,
): SessionSummary =
    SessionSummary(
        id = SessionId(id),
        label = label,
        deviceInfo =
            if (deviceName == null && deviceModel == null) {
                null
            } else {
                DeviceInfo(deviceName = deviceName, deviceModel = deviceModel)
            },
        userAgent = userAgent,
        createdAt = 0L,
        lastUsedAt = 0L,
        current = current,
    )

private fun fakeRepo(sessions: List<SessionSummary>): AuthRepository =
    object : FakeAuthRepository() {
        override suspend fun listSessions(): AppResult<List<SessionSummary>> = AppResult.Success(sessions)
    }

/** A user signed in on several devices, the [SessionSummary.current] one being this device. */
private class SignedInEverywhere(
    vararg sessions: SessionSummary,
) : FakeAuthRepository() {
    private val sessions = sessions.toMutableList()
    private val callerId = sessions.single { it.current }.id.value

    val liveSessionIds: Set<String> get() = sessions.map { it.id.value }.toSet()

    override suspend fun listSessions(): AppResult<List<SessionSummary>> = AppResult.Success(sessions.toList())

    override suspend fun revokeOtherSessions(): AppResult<Unit> {
        sessions.removeAll { it.id.value != callerId }
        return AppResult.Success(Unit)
    }
}

/**
 * Open fake [AuthRepository] — every method fails by default so tests override
 * only the surface they exercise.
 */
private open class FakeAuthRepository : AuthRepository {
    override suspend fun login(request: LoginRequest): AppResult<AuthSession> = fail()

    override suspend fun register(request: RegisterRequest): AppResult<RegisterResult> = fail()

    override suspend fun setup(request: RegisterRequest): AppResult<AuthSession> = fail()

    override suspend fun logout(): AppResult<Unit> = fail()

    override suspend fun refreshAccessToken(): AppResult<AuthSession> = fail()

    override suspend fun listSessions(): AppResult<List<SessionSummary>> = fail()

    override suspend fun revokeSession(sessionId: SessionId): AppResult<Unit> = fail()

    override suspend fun revokeOtherSessions(): AppResult<Unit> = fail()

    private fun <T> fail(): AppResult<T> = AppResult.Failure(AuthError.SessionExpired())
}

private suspend fun <T> ReceiveTurbine<T>.awaitUntil(predicate: (T) -> Boolean): T {
    while (true) {
        val item = awaitItem()
        if (predicate(item)) return item
    }
}
