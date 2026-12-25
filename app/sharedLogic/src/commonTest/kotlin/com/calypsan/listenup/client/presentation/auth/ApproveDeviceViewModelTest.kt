package com.calypsan.listenup.client.presentation.auth

import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.DeviceSignInDetails
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.data.profile.newPinRecord
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.test.fake.FakeInstanceRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

private val TV = DeviceToApprove(name = "Living Room TV", platform = "Android TV", deviceType = "tv")
private val QUESTION = ApproveDeviceUiState.Asking(TV, personId = "simon", personName = "Simon", serverName = "Home", code = "K7QF-2M9X")

/** The device that answers: what it asks, and what it never does unasked. */
@OptIn(ExperimentalCoroutinesApi::class)
class ApproveDeviceViewModelTest :
    FunSpec({
        val dispatcher = StandardTestDispatcher()
        beforeTest { Dispatchers.setMain(dispatcher) }
        afterTest { Dispatchers.resetMain() }

        fun onPhone(block: suspend Phone.() -> Unit) = runTest(dispatcher) { Phone(this).block() }

        test("a scanned code only asks, and yes signs the device in") {
            onPhone {
                scan("K7QF2M9X")
                state shouldBe ApproveDeviceUiState.LookingUp()
                settle()
                state shouldBe QUESTION
                server.answers.shouldBeEmpty()

                viewModel.approve()
                state shouldBe QUESTION.copy(isAnswering = true)
                settle()
                state shouldBe ApproveDeviceUiState.Approved(TV)
                server.answers shouldContainExactly ["K7QF2M9X" to true]
            }
        }

        test("no turns the device away") {
            onPhone {
                ask()
                viewModel.decline()
                settle()

                state shouldBe ApproveDeviceUiState.Declined
                server.answers shouldContainExactly ["K7QF2M9X" to false]
            }
        }

        test("a second tap while the first is on its way changes nothing") {
            onPhone {
                ask()
                viewModel.approve()
                viewModel.decline()
                scan("AAAABBBB")
                viewModel.typeAnother()
                settle()

                state shouldBe ApproveDeviceUiState.Approved(TV)
                server.answers shouldContainExactly ["K7QF2M9X" to true]
            }
        }

        test("a typed code may have its dash, small letters and spaces, and waits until it is complete") {
            onPhone {
                viewModel.enterCode("k7qf-2m9")
                state shouldBe ApproveDeviceUiState.EnterCode()

                viewModel.enterCode(" k7qf-2m9x")
                state shouldBe ApproveDeviceUiState.EnterCode(isChecking = true)
                settle()
                state shouldBe QUESTION
            }
        }

        test("a wrong code is said where it is typed, and a scanned one that ran out leads there") {
            onPhone {
                server.refuses = AuthError.DeviceSignInNotFound()
                viewModel.enterCode("AAAABBBB")
                settle()
                state shouldBe ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.NOT_VALID)

                scan("K7QF2M9X")
                settle()
                state shouldBe ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.EXPIRED)
            }
        }

        test("without a connection a scanned code can be tried again") {
            onPhone {
                server.refuses = TransportError.NetworkUnavailable()
                ask()
                state shouldBe ApproveDeviceUiState.LookingUp(DeviceCodeProblem.NO_SERVER)

                server.refuses = null
                viewModel.retry()
                settle()
                state shouldBe QUESTION
            }
        }

        test("an answer that doesn't get through leaves the question open") {
            onPhone {
                ask()
                server.refuses = AuthError.RateLimited(retryAfterSeconds = 30)
                viewModel.approve()
                settle()
                state shouldBe QUESTION.copy(problem = DeviceCodeProblem.TOO_MANY_TRIES)

                server.refuses = null
                viewModel.approve()
                settle()
                state shouldBe ApproveDeviceUiState.Approved(TV)
            }
        }

        test("a code that runs out while they decide goes back to typing one") {
            onPhone {
                ask()
                server.refuses = AuthError.DeviceSignInNotFound()
                viewModel.approve()
                settle()

                state shouldBe ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.EXPIRED)
            }
        }

        test("alone on the device, nobody needs a PIN") {
            onPhone {
                ask()
                viewModel.approve()
                settle()

                state shouldBe ApproveDeviceUiState.Approved(TV)
                account.refreshes shouldBe 0
            }
        }

        test("joining others without a PIN takes one first, and making it approves nothing") {
            onPhone {
                server.hasOthers = true
                ask()
                viewModel.approve()
                settle()
                state shouldBe ApproveDeviceUiState.PinNeeded(TV, personId = QUESTION.personId, personName = "Simon")

                lock.keep(newPinRecord("2580"))
                settle()
                state shouldBe QUESTION
                server.answers.shouldBeEmpty()

                viewModel.approve()
                settle()
                state shouldBe ApproveDeviceUiState.Approved(TV)
            }
        }

        test("a PIN made on another device counts") {
            onPhone {
                server.hasOthers = true
                account.hasPin = true
                ask()
                viewModel.approve()
                settle()

                state shouldBe ApproveDeviceUiState.Approved(TV)
            }
        }

        test("when the account can't be asked about a PIN, nothing is approved") {
            onPhone {
                server.hasOthers = true
                account.refuses = TransportError.NetworkUnavailable()
                ask()
                viewModel.approve()
                settle()

                state shouldBe QUESTION.copy(problem = DeviceCodeProblem.NO_SERVER)
                server.answers.shouldBeEmpty()
            }
        }

        test("a code from another server is named and nothing is sent") {
            onPhone {
                viewModel.open("K7QF2M9X", serverId = "kit-id", serverName = "Kit")
                settle()

                state shouldBe ApproveDeviceUiState.OtherServer(theirs = "Kit", ours = "Home")
                server.lookedUp.shouldBeEmpty()
            }
        }

        test("letters a code never has are read as the digits they look like") {
            onPhone {
                viewModel.enterCode("oOiL-2M9X")
                settle()

                server.lookedUp shouldContainExactly ["00112M9X"]
            }
        }

        test("a device's name stays on one line and ends before it can pass for part of the question") {
            onPhone {
                server.deviceName = "Living\n\nRoom  " + "x".repeat(100)
                ask()

                val name = state.shouldBeInstanceOf<ApproveDeviceUiState.Asking>().device.name
                name shouldBe "Living Room " + "x".repeat(48) + "…"
            }
        }

        test("a device with no name of its own is known by its kind") {
            onPhone {
                server.deviceName = " "
                ask()

                val device = state.shouldBeInstanceOf<ApproveDeviceUiState.Asking>().device
                device.name shouldBe null
                device.kind shouldBe "Android TV"
            }
        }

        test("the newest code wins over one still being looked up") {
            onPhone {
                scan("AAAABBBB")
                scan("K7QF2M9X")
                settle()

                state.shouldBeInstanceOf<ApproveDeviceUiState.Asking>().code shouldBe "K7QF-2M9X"
            }
        }
    })

private class Phone(
    private val scope: TestScope,
) {
    val server = AnsweringServer()
    val lock = ProfilePinLock(InMemorySecureStorage())
    val account = PinAccount(lock)
    val viewModel =
        ApproveDeviceViewModel(
            deviceSignIn = server,
            pins = account,
            lock = lock,
            users = FakeUserRepository().apply { currentUser.value = SIMON },
            instance = FakeInstanceRepository(name = "Home"),
            connectedServerId = { "home-id" },
        )
    val state get() = viewModel.state.value

    fun scan(code: String) = viewModel.open(code, serverId = "home-id", serverName = "Home")

    fun settle() = scope.advanceUntilIdle()

    fun ask() {
        scan("K7QF2M9X")
        settle()
    }
}

private class AnsweringServer : DeviceSignInRepository {
    var hasOthers = false
    var refuses: AppError? = null
    var deviceName = "Living Room TV"
    val lookedUp = mutableListOf<String>()
    val answers = mutableListOf<Pair<String, Boolean>>()

    override suspend fun find(userCode: String): AppResult<DeviceSignInDetails> {
        lookedUp += userCode
        return refuses?.let { AppResult.Failure(it) }
            ?: AppResult.Success(
                DeviceSignInDetails(
                    device = DeviceInfo(deviceType = "tv", platform = "Android TV", deviceName = deviceName),
                    hasOthers = hasOthers,
                    expiresAt = 0L,
                ),
            )
    }

    override suspend fun decide(
        userCode: String,
        approve: Boolean,
    ): AppResult<Unit> {
        refuses?.let { return AppResult.Failure(it) }
        answers += userCode to approve
        return AppResult.Success(Unit)
    }

    override suspend fun request(hasOthers: Boolean): AppResult<DeviceSignInTicket> = error("shows no code")

    override suspend fun awaitAnswer(
        deviceSecret: String,
        onWaiting: suspend () -> Unit,
    ): AppResult<DeviceSignInStatus> = error("shows no code")

    override suspend fun collect(deviceSecret: String): AppResult<AuthSession> = error("shows no code")
}

/** The account's PIN, which [refresh] brings to this device. */
private class PinAccount(
    private val lock: ProfilePinLock,
) : ProfilePinRepository {
    var hasPin = false
    var refuses: AppError? = null
    var refreshes = 0

    override suspend fun refresh(): AppResult<Unit> {
        refreshes++
        refuses?.let { return AppResult.Failure(it) }
        if (hasPin) lock.keep(newPinRecord("2580"))
        return AppResult.Success(Unit)
    }

    override suspend fun setWithPassword(
        pin: String,
        password: String,
    ): AppResult<Unit> = error("PinSetupViewModel's")

    override suspend fun change(
        currentPin: String,
        newPin: String,
    ): AppResult<Unit> = error("PinSetupViewModel's")

    override suspend fun forgetOnThisDevice() = Unit
}

private val SIMON =
    User(
        id = UserId("simon"),
        email = "simon@example.com",
        displayName = "Simon",
        isAdmin = false,
        createdAtMs = 0L,
        updatedAtMs = 0L,
    )
