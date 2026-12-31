package com.calypsan.listenup.client.presentation.profiles

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.ProfileError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.data.profile.TypedPassword
import com.calypsan.listenup.client.data.profile.newPinRecord
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.test.fake.FakeNetworkMonitor
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.fake.serverRunning
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

private const val OLD_PIN = "4071"
private const val NEW_PIN = "2580"
private const val OTHER_PIN = "1111"
private const val PASSWORD = "correct horse"
private val ada =
    User(
        id = UserId("u-ada"),
        email = "ada@example.com",
        displayName = "Ada Lane",
        isAdmin = false,
        createdAtMs = 0,
        updatedAtMs = 0,
    )

@OptIn(ExperimentalCoroutinesApi::class)
class PinSetupViewModelTest :
    FunSpec({
        val dispatcher = StandardTestDispatcher()
        beforeTest { Dispatchers.setMain(dispatcher) }
        afterTest { Dispatchers.resetMain() }

        fun setup(
            hasPin: Boolean,
            block: suspend Setup.() -> Unit,
        ) = runTest(dispatcher) {
            val setup = Setup(this, dispatcher)
            if (hasPin) setup.lock.keep(newPinRecord(OLD_PIN))
            setup.viewModel
            setup.settle()
            setup.block()
        }

        test("a first PIN takes the password, then the PIN twice") {
            setup(hasPin = false) {
                start(PinGoal.OWN_PIN)
                password().reason shouldBe PasswordReason.NO_PIN_YET

                viewModel.enterPassword(PASSWORD)
                viewModel.choosePin(NEW_PIN)
                chooser().isSecondTime shouldBe true
                viewModel.choosePin(NEW_PIN)
                settle()

                state shouldBe PinSetupUiState.Saved(isNew = true)
                account.asked shouldContainExactly ["password $PASSWORD"]
            }
        }

        test("two PINs that differ start over, and nothing is saved") {
            setup(hasPin = false) {
                start(PinGoal.OWN_PIN)
                viewModel.enterPassword(PASSWORD)
                viewModel.choosePin(NEW_PIN)
                viewModel.choosePin(OTHER_PIN)
                settle()

                state shouldBe PinSetupUiState.ChoosePin(PinGoal.OWN_PIN, problem = NewPinProblem.DIFFERENT)
                account.asked shouldBe emptyList()
            }
        }

        test("after a wrong password only the password is typed again, not the PIN") {
            setup(hasPin = false) {
                start(PinGoal.OWN_PIN)
                account.refuses = ProfileError.WrongPassword()
                viewModel.enterPassword("a slip")
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()
                password().problem shouldBe PasswordProblem.WRONG

                account.refuses = null
                viewModel.enterPassword(PASSWORD)
                password().isSaving shouldBe true
                settle()

                state shouldBe PinSetupUiState.Saved(isNew = true)
                account.pin shouldBe NEW_PIN
            }
        }

        test("changing a PIN takes the one they have") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                viewModel.enterCurrentPin(OTHER_PIN)
                settle()
                currentPin().problem shouldBe PinProblem.Wrong(triesLeft = 2, isOffline = false)

                viewModel.enterCurrentPin(OLD_PIN)
                settle()
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()

                state shouldBe PinSetupUiState.Saved(isNew = false)
                account.asked shouldContainExactly ["current $OLD_PIN"]
            }
        }

        test("a forgotten PIN takes the password instead, and Back returns to the keypad") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                viewModel.forgotPin()
                password().reason shouldBe PasswordReason.FORGOT_PIN
                viewModel.back()
                currentPin()

                viewModel.forgotPin()
                viewModel.enterPassword(PASSWORD)
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()

                state shouldBe PinSetupUiState.Saved(isNew = false)
                account.asked shouldContainExactly ["password $PASSWORD"]
            }
        }

        test("after too many tries Back from the new PIN and the password leaves, and never shows the keypad") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                repeat(3) {
                    viewModel.enterCurrentPin(OTHER_PIN)
                    settle()
                }
                viewModel.enterPassword(PASSWORD)

                viewModel.back()
                password().reason shouldBe PasswordReason.TOO_MANY_TRIES
                viewModel.back()

                state shouldBe PinSetupUiState.Closed
            }
        }

        test("three wrong tries leave only the password") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                repeat(3) {
                    viewModel.enterCurrentPin(OTHER_PIN)
                    settle()
                }

                password().reason shouldBe PasswordReason.TOO_MANY_TRIES

                viewModel.back()
                start(PinGoal.OWN_PIN)
                password().reason shouldBe PasswordReason.TOO_MANY_TRIES
            }
        }

        test("a PIN changed on another device meanwhile is asked for again") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                viewModel.enterCurrentPin(OLD_PIN)
                settle()
                account.refuses = ProfileError.WrongPin()
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()

                currentPin()
            }
        }

        test("a server that can't be reached leaves the current PIN proven") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                viewModel.enterCurrentPin(OLD_PIN)
                settle()
                account.refuses = TransportError.NetworkUnavailable()
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()
                chooser().problem shouldBe NewPinProblem.NO_SERVER

                account.refuses = null
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()
                state shouldBe PinSetupUiState.Saved(isNew = false)
            }
        }

        test("one form saves a first PIN, and after a wrong password the PIN it then holds") {
            setup(hasPin = false) {
                start(PinGoal.OWN_PIN)
                account.refuses = ProfileError.WrongPassword()
                viewModel.submit("a slip", OTHER_PIN)
                password().isSaving shouldBe true
                settle()
                password().problem shouldBe PasswordProblem.WRONG

                account.refuses = null
                viewModel.submit(PASSWORD, NEW_PIN)
                settle()

                state shouldBe PinSetupUiState.Saved(isNew = true)
                account.pin shouldBe NEW_PIN
            }
        }

        test("one form changes a PIN, and asks nothing of the server while the current one is wrong") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                viewModel.submit(OTHER_PIN, NEW_PIN)
                settle()
                currentPin().problem shouldBe PinProblem.Wrong(triesLeft = 2, isOffline = false)
                account.asked shouldBe emptyList()

                viewModel.submit(OLD_PIN, NEW_PIN)
                currentPin().isChecking shouldBe true
                settle()

                state shouldBe PinSetupUiState.Saved(isNew = false)
                account.asked shouldContainExactly ["current $OLD_PIN"]
            }
        }

        test("one form keeps the current PIN proven when the server can't be reached") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                account.refuses = TransportError.NetworkUnavailable()
                viewModel.submit(OLD_PIN, NEW_PIN)
                settle()
                chooser().problem shouldBe NewPinProblem.NO_SERVER

                account.refuses = null
                viewModel.submit("", NEW_PIN)
                settle()
                state shouldBe PinSetupUiState.Saved(isNew = false)
            }
        }

        test("letting someone else join hands over once there is a PIN") {
            setup(hasPin = false) {
                start(PinGoal.ADD_SOMEONE)
                viewModel.enterPassword(PASSWORD)
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()
                state shouldBe PinSetupUiState.HandOver

                viewModel.handOver()
                state shouldBe PinSetupUiState.ReadyToAdd
            }
        }

        test("a PIN made on another device is found before asking for one") {
            setup(hasPin = false) {
                account.pin = OLD_PIN
                start(PinGoal.ADD_SOMEONE)

                state shouldBe PinSetupUiState.ReadyToAdd
            }
        }

        test("what is offered follows the server and the PIN") {
            setup(hasPin = false) {
                scope.backgroundScope.launch { viewModel.offer.collect {} }
                settle()
                viewModel.offer.value shouldBe PinOffer.Add

                start(PinGoal.OWN_PIN)
                viewModel.enterPassword(PASSWORD)
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()
                viewModel.offer.value shouldBe PinOffer.Change

                server.serverAbilities.value = serverRunning("0.1.0")
                settle()
                viewModel.offer.value shouldBe PinOffer.None
            }
        }

        test("a forgotten password is reset on the way, and proves the new PIN without being typed again") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                viewModel.forgotPin()
                viewModel.forgotPassword()
                settle()
                state shouldBe
                    PinSetupUiState.ResetPassword(email = "ada@example.com", reason = PasswordReason.FORGOT_PIN)

                typed.accepted("a new password")
                viewModel.passwordReset()
                settle()
                signIns shouldContainExactly ["ada@example.com a new password"]
                typed.value shouldBe null
                repeat(2) { viewModel.choosePin(NEW_PIN) }
                settle()

                state shouldBe PinSetupUiState.Saved(isNew = false)
                account.asked shouldContainExactly ["password a new password"]
            }
        }

        test("leaving the reset goes back to the password, and forgets what was typed") {
            setup(hasPin = true) {
                start(PinGoal.OWN_PIN)
                viewModel.forgotPin()
                viewModel.forgotPassword()
                settle()
                typed.accepted("a new password")
                viewModel.back()

                password().reason shouldBe PasswordReason.FORGOT_PIN
                typed.value shouldBe null
                typed.isWanted shouldBe false
            }
        }

        test("when signing in fails after the reset, the password is asked for, with why") {
            setup(hasPin = false) {
                start(PinGoal.OWN_PIN)
                viewModel.forgotPassword()
                settle()
                typed.accepted("a new password")
                signInFails = TransportError.NetworkUnavailable()
                viewModel.passwordReset()
                settle()

                password().reason shouldBe PasswordReason.NO_PIN_YET
                password().problem shouldBe PasswordProblem.NO_SERVER
            }
        }

        test("the password step says when the device goes offline, and when it is back") {
            setup(hasPin = false) {
                start(PinGoal.OWN_PIN)
                network.onlineFlow.value = false
                settle()
                password().isOnline shouldBe false
                network.onlineFlow.value = true
                settle()
                password().isOnline shouldBe true
            }
        }
    })

@OptIn(ExperimentalCoroutinesApi::class)
private class Setup(
    val scope: TestScope,
    dispatcher: TestDispatcher,
) {
    val lock = ProfilePinLock(InMemorySecureStorage(), hashing = dispatcher)
    val account = FakeAccountPin(lock)
    val network = FakeNetworkMonitor()
    val server = FakeServerSupport()
    val typed = TypedPassword()
    val signIns = mutableListOf<String>()
    var signInFails: AppError? = null
    private val users = FakeUserRepository().apply { currentUser.value = ada }
    val viewModel by lazy {
        PinSetupViewModel(
            pins = account,
            lock = lock,
            users = users,
            network = network,
            serverSupport = server,
            typedPassword = typed,
            signIn = { email, password ->
                signIns += "$email $password"
                signInFails?.let { AppResult.Failure(it) } ?: AppResult.Success(Unit)
            },
        )
    }
    val state get() = viewModel.state.value

    fun settle() {
        scope.advanceUntilIdle()
        // Whoever watches the offer does so in the background, which advanceUntilIdle doesn't wait for.
        scope.runCurrent()
    }

    fun start(goal: PinGoal) {
        viewModel.start(goal)
        settle()
    }

    fun password() = state.shouldBeInstanceOf<PinSetupUiState.EnterPassword>()

    fun currentPin() = state.shouldBeInstanceOf<PinSetupUiState.EnterCurrentPin>()

    fun chooser() = state.shouldBeInstanceOf<PinSetupUiState.ChoosePin>()
}

/** The account's PIN on the server, which this device's [lock] follows. */
private class FakeAccountPin(
    private val lock: ProfilePinLock,
) : ProfilePinRepository {
    var pin: String? = null
    var refuses: AppError? = null
    val asked = mutableListOf<String>()

    override suspend fun setWithPassword(
        pin: String,
        password: String,
    ) = save(pin, "password $password")

    override suspend fun change(
        currentPin: String,
        newPin: String,
    ) = save(newPin, "current $currentPin")

    override suspend fun refresh(): AppResult<Unit> {
        pin?.let { lock.keep(newPinRecord(it)) }
        return AppResult.Success(Unit)
    }

    override suspend fun forgetOnThisDevice() = lock.forget()

    private suspend fun save(
        pin: String,
        proof: String,
    ): AppResult<Unit> {
        refuses?.let { return AppResult.Failure(it) }
        asked += proof
        this.pin = pin
        return refresh()
    }
}
