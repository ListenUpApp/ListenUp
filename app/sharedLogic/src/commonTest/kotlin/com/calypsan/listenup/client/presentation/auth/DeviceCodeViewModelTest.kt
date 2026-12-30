package com.calypsan.listenup.client.presentation.auth

import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.AuthSession as Session
import com.calypsan.listenup.api.dto.auth.DeviceSignInDetails
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.User
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.auth.UserStatus
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.auth.CollectDeviceSignInUseCase
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.client.test.fake.FakeInstanceRepository
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The device that shows a code: what it says while it waits, and what it does by itself. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceCodeViewModelTest :
    FunSpec({
        val dispatcher = StandardTestDispatcher()
        beforeTest { Dispatchers.setMain(dispatcher) }
        afterTest { Dispatchers.resetMain() }

        fun showing(
            number: Int,
            isOffline: Boolean = false,
        ) = DeviceCodeUiState.Showing(
            code = "CODE-000$number",
            link = "https://link.listenup.audio/o?t=device&code=CODE000$number&i=test-instance&n=Home",
            isOffline = isOffline,
        )

        val tooOld = FeatureAvailability.NeedsNewerServer("0.9.0", "0.1.0", isAdmin = false)
        var watching: Job? = null

        fun TestScope.leaveFor(time: Duration) {
            watching?.cancel()
            advanceTimeBy(time)
        }

        fun TestScope.comeBack(viewModel: DeviceCodeViewModel) {
            watching = backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

        fun onDevice(
            availability: FeatureAvailability = FeatureAvailability.Available,
            availabilities: FakeFeatureAvailabilities = FakeFeatureAvailabilities(),
            body: suspend TestScope.(FakeDeviceSignIn, DeviceCodeViewModel) -> Unit,
        ) = runTest(dispatcher) {
            val server = FakeDeviceSignIn()
            availabilities[ServerFeature.DEVICE_SIGN_IN] = availability
            val viewModel =
                DeviceCodeViewModel(
                    deviceSignIn = server,
                    collect = collecting(server),
                    instance = FakeInstanceRepository(name = "Home"),
                    availabilities = availabilities,
                    hasOthers = { true },
                )
            viewModel.state.value shouldBe DeviceCodeUiState.GettingCode
            watching = backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            body(server, viewModel)
            viewModel.viewModelScope.cancel()
        }

        test("it shows a code, and signs in once somebody approves") {
            onDevice { server, viewModel ->
                viewModel.state.value shouldBe showing(1)
                server.saidOthers shouldBe true

                server.answer(DeviceSignInStatus.APPROVED)
                runCurrent()

                viewModel.state.value shouldBe DeviceCodeUiState.SignedIn("simon", "Simon")
                server.requests shouldBe 1
            }
        }

        test("a server that is too old is never asked for a code") {
            onDevice(tooOld) { server, viewModel ->
                viewModel.state.value shouldBe DeviceCodeUiState.NotSupported
                server.requests shouldBe 0
            }
        }

        test("a server found to be too old while a code is asked for is asked no more") {
            val availabilities = FakeFeatureAvailabilities()
            onDevice(FeatureAvailability.ServerUnknown, availabilities) { server, viewModel ->
                server.refusal = TransportError.ServerTooOld()
                server.answer(DeviceSignInStatus.EXPIRED)
                advanceTimeBy(60.seconds)
                availabilities[ServerFeature.DEVICE_SIGN_IN] = tooOld
                runCurrent()
                viewModel.state.value shouldBe DeviceCodeUiState.NotSupported

                server.refusal = null
                advanceTimeBy(600.seconds)
                server.requests shouldBe 1
                viewModel.state.value shouldBe DeviceCodeUiState.NotSupported
            }
        }

        test("a server found to be too old while its code is up, or collected, doesn't keep the screen waiting") {
            [DeviceSignInStatus.WAITING, DeviceSignInStatus.APPROVED].forEach { status ->
                val availabilities = FakeFeatureAvailabilities()
                onDevice(FeatureAvailability.ServerUnknown, availabilities) { server, viewModel ->
                    server.collected = AppResult.Failure(TransportError.ServerTooOld())
                    if (status == DeviceSignInStatus.APPROVED) server.answer(status)
                    advanceTimeBy(60.seconds)
                    availabilities[ServerFeature.DEVICE_SIGN_IN] = tooOld
                    runCurrent()
                    viewModel.state.value shouldBe DeviceCodeUiState.NotSupported
                }
            }
        }

        test("a server that was never reached is asked for a code, which finds out") {
            onDevice(FeatureAvailability.ServerUnknown) { _, viewModel ->
                viewModel.state.value shouldBe showing(1)
            }
        }

        test("a code that runs out is replaced with nobody touching anything") {
            onDevice { server, viewModel ->
                server.answer(DeviceSignInStatus.EXPIRED)
                runCurrent()

                viewModel.state.value shouldBe showing(2)
            }
        }

        test("a refusal stays until a new code is asked for") {
            onDevice { server, viewModel ->
                server.answer(DeviceSignInStatus.DECLINED)
                advanceTimeBy(600.seconds)
                viewModel.state.value shouldBe DeviceCodeUiState.Declined
                server.requests shouldBe 1

                viewModel.newCode()
                runCurrent()

                viewModel.state.value shouldBe showing(2)
            }
        }

        test("a lost connection keeps the code, says so, and picks up an answer given meanwhile") {
            onDevice { server, viewModel ->
                server.isReachable = false
                server.loseConnection()
                advanceTimeBy(6.seconds)
                viewModel.state.value shouldBe showing(1, isOffline = true)

                advanceTimeBy(120.seconds)
                server.isReachable = true
                // The longest it may take to try again, well inside the minute an approval is kept.
                advanceTimeBy(17.seconds)
                viewModel.state.value shouldBe showing(1)

                server.answer(DeviceSignInStatus.APPROVED)
                runCurrent()
                viewModel.state.value shouldBe DeviceCodeUiState.SignedIn("simon", "Simon")
            }
        }

        test("a connection lost for a moment isn't mentioned") {
            onDevice { server, viewModel ->
                server.isReachable = false
                server.loseConnection()
                advanceTimeBy(4.seconds)
                viewModel.state.value shouldBe showing(1)

                server.isReachable = true
                advanceTimeBy(60.seconds)
                viewModel.state.value shouldBe showing(1)
            }
        }

        test("an approval that can't be used any more leads to a new code") {
            onDevice { server, viewModel ->
                server.collected = AppResult.Failure(AuthError.DeviceSignInNotFound())
                server.answer(DeviceSignInStatus.APPROVED)
                runCurrent()

                viewModel.state.value shouldBe showing(2)
            }
        }

        test("with nobody watching it asks for nothing, and it goes on with the same code afterwards") {
            onDevice { server, viewModel ->
                leaveFor(60.seconds)
                server.answer(DeviceSignInStatus.APPROVED)
                runCurrent()
                server.collections shouldBe 0

                comeBack(viewModel)

                viewModel.state.value shouldBe DeviceCodeUiState.SignedIn("simon", "Simon")
                server.requests shouldBe 1
            }
        }

        test("leaving while the approval is collected doesn't lose the sign-in, and coming back doesn't ask again") {
            onDevice { server, viewModel ->
                server.collectingTakes = 20.seconds
                server.answer(DeviceSignInStatus.APPROVED)
                runCurrent()
                leaveFor(60.seconds)

                comeBack(viewModel)

                viewModel.state.value shouldBe DeviceCodeUiState.SignedIn("simon", "Simon")
                server.collections shouldBe 1
                server.requests shouldBe 1
            }
        }

        test("no connection for a code is only mentioned once it has lasted") {
            onDevice { server, viewModel ->
                server.refusal = TransportError.NetworkUnavailable()
                server.answer(DeviceSignInStatus.EXPIRED)
                advanceTimeBy(4.seconds)
                viewModel.state.value shouldBe DeviceCodeUiState.GettingCode

                advanceTimeBy(2.seconds)
                viewModel.state.value shouldBe DeviceCodeUiState.CantGetCode(TransportError.NetworkUnavailable())
            }
        }

        test("a server that doesn't answer at all is mentioned long before the request gives up") {
            onDevice { server, viewModel ->
                server.answeringTakes = 45.seconds
                server.answer(DeviceSignInStatus.EXPIRED)
                advanceTimeBy(9.seconds)
                viewModel.state.value shouldBe DeviceCodeUiState.GettingCode

                advanceTimeBy(2.seconds)
                viewModel.state.value.shouldBeInstanceOf<DeviceCodeUiState.CantGetCode>()

                advanceTimeBy(40.seconds)
                viewModel.state.value shouldBe showing(2)
            }
        }

        test("a server that says to slow down is asked again when it said, and no sooner") {
            onDevice { server, viewModel ->
                val slowDown = AuthError.RateLimited(retryAfterSeconds = 60)
                server.refusal = slowDown
                server.answer(DeviceSignInStatus.EXPIRED)
                runCurrent()
                viewModel.state.value shouldBe DeviceCodeUiState.CantGetCode(slowDown)
                server.refusal = null

                advanceTimeBy(59.seconds)
                viewModel.state.value shouldBe DeviceCodeUiState.CantGetCode(slowDown)
                advanceTimeBy(2.seconds)
                viewModel.state.value shouldBe showing(2)
            }
        }
    })

private class FakeDeviceSignIn : DeviceSignInRepository {
    var requests = 0
    var collections = 0
    var collectingTakes = Duration.ZERO
    var saidOthers: Boolean? = null
    var isReachable = true
    var answeringTakes = Duration.ZERO
    var refusal: AppError? = null
    var collected: AppResult<Session> = AppResult.Success(SIMONS)
    private var answer = CompletableDeferred<AppResult<DeviceSignInStatus>>()

    fun answer(status: DeviceSignInStatus) {
        answer.complete(AppResult.Success(status))
    }

    fun loseConnection() {
        answer.complete(OFFLINE)
        answer = CompletableDeferred()
    }

    override suspend fun request(hasOthers: Boolean): AppResult<DeviceSignInTicket> {
        delay(answeringTakes)
        refusal?.let { return AppResult.Failure(it) }
        saidOthers = hasOthers
        requests++
        answer = CompletableDeferred()
        return AppResult.Success(DeviceSignInTicket("CODE000$requests", "secret-$requests", expiresAt = 0L))
    }

    override suspend fun awaitAnswer(
        deviceSecret: String,
        onWaiting: suspend () -> Unit,
    ): AppResult<DeviceSignInStatus> {
        if (!isReachable) return OFFLINE
        onWaiting()
        return answer.await()
    }

    override suspend fun collect(deviceSecret: String): AppResult<Session> {
        collections++
        delay(collectingTakes)
        return collected
    }

    override suspend fun find(userCode: String): AppResult<DeviceSignInDetails> = error("this device only asks")

    override suspend fun decide(
        userCode: String,
        approve: Boolean,
    ): AppResult<Unit> = error("this device only asks")
}

private val OFFLINE = AppResult.Failure(TransportError.NetworkUnavailable())

private val SIMONS =
    Session(
        accessToken = AccessToken("access"),
        accessTokenExpiresAt = 1L,
        refreshToken = RefreshToken("refresh"),
        refreshTokenExpiresAt = 2L,
        sessionId = SessionId("session"),
        user =
            User(
                id = UserId("simon"),
                email = "simon@example.com",
                displayName = "Simon",
                role = UserRole.MEMBER,
                status = UserStatus.ACTIVE,
                createdAt = 0L,
            ),
    )

private fun collecting(server: DeviceSignInRepository): CollectDeviceSignInUseCase {
    val authSession = mock<AuthSession>()
    val users = mock<UserRepository>()
    everySuspend { authSession.saveAuthTokens(any(), any(), any(), any()) } returns Unit
    everySuspend { users.saveUser(any()) } returns Unit
    return CollectDeviceSignInUseCase(server, authSession, users, beforeSignIn = {})
}
