package com.calypsan.listenup.client.presentation.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.ProfileError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.profile.PinAnswer
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.data.profile.TypedPassword
import com.calypsan.listenup.client.data.profile.isPin
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.core.SecureStorageUnavailableException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the app offers someone about their own PIN, in their own library. */
sealed interface PinOffer {
    /** Their server knows no PINs, so nothing about profiles shows at all. */
    data object None : PinOffer

    data object Add : PinOffer

    data object Change : PinOffer
}

/** What someone sets out to do about their PIN. */
enum class PinGoal {
    /** Add or change their own. */
    OWN_PIN,

    /** Let someone else join this device, for which they need one themselves. */
    ADD_SOMEONE,
}

/** Where someone is in setting their PIN, from inside their own library. */
sealed interface PinSetupUiState {
    data object Closed : PinSetupUiState

    /** Finding out whether they already have a PIN. */
    data object Starting : PinSetupUiState

    /** Their account's password, which proves a first PIN, or a new one for a forgotten one. */
    data class EnterPassword(
        val firstName: String,
        val reason: PasswordReason,
        val goal: PinGoal,
        val isOnline: Boolean,
        val isSaving: Boolean = false,
        val problem: PasswordProblem? = null,
    ) : PinSetupUiState

    /**
     * The screens that reset a forgotten password, for the account with [email], or one they type when that is empty.
     * Back leads to the password asked for [reason].
     */
    data class ResetPassword(
        val email: String,
        val reason: PasswordReason,
    ) : PinSetupUiState

    /** The PIN they have, before a new one. */
    data class EnterCurrentPin(
        val isOnline: Boolean,
        val isChecking: Boolean = false,
        val problem: PinProblem? = null,
    ) : PinSetupUiState

    /** The new PIN, typed twice. */
    data class ChoosePin(
        val goal: PinGoal,
        val isSecondTime: Boolean = false,
        val isSaving: Boolean = false,
        val problem: NewPinProblem? = null,
    ) : PinSetupUiState

    /** They have just made their PIN: now the device goes to the person who is joining. */
    data object HandOver : PinSetupUiState

    /** Everyone here has a PIN, so this library can close for someone new to sign in. */
    data object ReadyToAdd : PinSetupUiState

    /** Saved. [isNew] for a first PIN. */
    data class Saved(
        val isNew: Boolean,
    ) : PinSetupUiState
}

/**
 * Sets the PIN of whoever's library is open: from their profile, or on the way to letting someone else join.
 *
 * The server checks a password only together with the PIN it proves, so a wrong one comes to light after the PIN has
 * been typed twice. The PIN is kept then, and the right password saves it at once.
 */
class PinSetupViewModel internal constructor(
    private val pins: ProfilePinRepository,
    private val lock: ProfilePinLock,
    private val users: UserRepository,
    private val network: NetworkMonitor,
    serverSupport: ServerSupport,
    private val typedPassword: TypedPassword,
    private val signIn: suspend (email: String, password: String) -> AppResult<Unit>,
) : ViewModel() {
    val state: StateFlow<PinSetupUiState>
        field = MutableStateFlow<PinSetupUiState>(PinSetupUiState.Closed)

    /** As found when this began. */
    private var hadPin = false

    val offer: StateFlow<PinOffer> =
        combine(serverSupport.observe(ServerFeature.PROFILE_PIN), lock.changes.map { isPinHere() }) {
            isSupported,
            hasOne,
            ->
            when {
                !isSupported -> PinOffer.None
                hasOne -> PinOffer.Change
                else -> PinOffer.Add
            }
        }.stateIn(viewModelScope, WhileSubscribedForUi, PinOffer.None)

    private var goal = PinGoal.OWN_PIN
    private var firstName = ""

    /** Why the password was asked for last. After too many tries it doesn't lead back to the keypad. */
    private var passwordReason = PasswordReason.NO_PIN_YET

    /** What proves the new PIN: one or the other. */
    private var password: String? = null
    private var currentPin: String? = null

    /** The new PIN as typed the first time, and once both agree. */
    private var firstPin: String? = null
    private var agreedPin: String? = null

    init {
        viewModelScope.launch {
            network.onlineFlow.collect { isOnline ->
                state.update { step ->
                    when (step) {
                        is PinSetupUiState.EnterPassword -> step.copy(isOnline = isOnline)

                        is PinSetupUiState.EnterCurrentPin -> step.copy(isOnline = isOnline)

                        PinSetupUiState.Closed, PinSetupUiState.Starting, PinSetupUiState.HandOver,
                        PinSetupUiState.ReadyToAdd, is PinSetupUiState.ResetPassword, is PinSetupUiState.ChoosePin,
                        is PinSetupUiState.Saved,
                        -> step
                    }
                }
            }
        }
    }

    fun start(goal: PinGoal) {
        if (!state.value.isOver) return
        forgetTyped()
        this.goal = goal
        state.value = PinSetupUiState.Starting
        viewModelScope.launch {
            firstName = firstNameOf(users.getCurrentUser()?.displayName.orEmpty())
            // It may have been set or changed on another device since. Without the server the copy here has to do.
            val _ = pins.refresh()
            hadPin = isPinHere()
            val step = firstStep()
            if (state.value == PinSetupUiState.Starting) state.value = step
        }
    }

    /** The new person has the device. */
    fun handOver() {
        if (state.value == PinSetupUiState.HandOver) state.value = PinSetupUiState.ReadyToAdd
    }

    /** Leaves, whatever step this is. */
    fun close() {
        forgetTyped()
        state.value = PinSetupUiState.Closed
    }

    /** One step back. From the first step it closes. */
    fun back() {
        when (val now = state.value) {
            is PinSetupUiState.ChoosePin -> {
                when {
                    now.isSaving -> Unit
                    now.isSecondTime -> chooseAgain(problem = null)
                    currentPin != null -> askCurrentPin()
                    else -> askPassword(passwordReason)
                }
            }

            is PinSetupUiState.EnterPassword -> {
                when {
                    now.isSaving -> Unit
                    now.reason == PasswordReason.FORGOT_PIN -> askCurrentPin()
                    else -> close()
                }
            }

            is PinSetupUiState.ResetPassword -> {
                askPassword(now.reason)
            }

            is PinSetupUiState.EnterCurrentPin, PinSetupUiState.Closed, PinSetupUiState.Starting,
            PinSetupUiState.HandOver, PinSetupUiState.ReadyToAdd, is PinSetupUiState.Saved,
            -> {
                close()
            }
        }
    }

    fun enterPassword(typed: String) {
        val asked = state.value as? PinSetupUiState.EnterPassword ?: return
        if (typed.isEmpty() || asked.isSaving) return
        password = typed
        currentPin = null
        val agreed = agreedPin
        if (agreed == null) {
            state.value = PinSetupUiState.ChoosePin(goal)
        } else {
            state.value = asked.copy(isSaving = true, problem = null)
            save(agreed)
        }
    }

    /** Tries [pin], all four digits, as the PIN they have now. */
    fun enterCurrentPin(pin: String) {
        val asked = state.value as? PinSetupUiState.EnterCurrentPin ?: return
        if (asked.isChecking || !isPin(pin)) return
        tryCurrentPin(asked, pin) { state.value = PinSetupUiState.ChoosePin(goal) }
    }

    /** Checks [pin], and goes on with [onRight] when it is theirs. Anything else is said, or asks for the password. */
    private fun tryCurrentPin(
        asked: PinSetupUiState.EnterCurrentPin,
        pin: String,
        onRight: () -> Unit,
    ) {
        state.value = asked.copy(isChecking = true, problem = null)
        viewModelScope.launch {
            when (val answer = lock.tryPin(pin)) {
                PinAnswer.Right -> {
                    currentPin = pin
                    password = null
                    onRight()
                }

                is PinAnswer.Wrong -> {
                    askCurrentPin(PinProblem.Wrong(answer.triesLeft, isOffline = !network.isOnline()))
                }

                PinAnswer.CantTell -> {
                    askCurrentPin(PinProblem.CantCheck)
                }

                PinAnswer.PasswordNeeded -> {
                    askPassword(PasswordReason.TOO_MANY_TRIES)
                }

                PinAnswer.NoPin -> {
                    askPassword(PasswordReason.NO_PIN_YET)
                }
            }
        }
    }

    fun forgotPin() {
        val asked = state.value as? PinSetupUiState.EnterCurrentPin ?: return
        if (!asked.isChecking) askPassword(PasswordReason.FORGOT_PIN)
    }

    /** Opens the screens that reset the password being asked for. */
    fun forgotPassword() {
        val asked = state.value as? PinSetupUiState.EnterPassword ?: return
        if (asked.isSaving) return
        forgetTyped()
        typedPassword.isWanted = true
        viewModelScope.launch {
            val email = users.getCurrentUser()?.email.orEmpty()
            state.update { if (it == asked) PinSetupUiState.ResetPassword(email, asked.reason) else it }
        }
    }

    /**
     * The reset screens have a new password. The reset ended every session of the account, this device's too, so the new
     * password signs them in again before it proves their PIN.
     */
    fun passwordReset() {
        val asked = state.value as? PinSetupUiState.ResetPassword ?: return
        val new = typedPassword.value ?: return askPassword(asked.reason)
        viewModelScope.launch {
            val signedIn = signIn(asked.email, new)
            if (state.value != asked) return@launch
            when (signedIn) {
                is AppResult.Success -> {
                    forgetTyped()
                    password = new
                    state.value = PinSetupUiState.ChoosePin(goal)
                }

                is AppResult.Failure -> {
                    askPassword(asked.reason)
                    state.value = passwordStep(asked.reason).copy(problem = signedIn.error.asPasswordProblem())
                }
            }
        }
    }

    /** A new PIN as typed: the first time it is asked for again, and the second time it is saved. */
    fun choosePin(pin: String) {
        val asked = state.value as? PinSetupUiState.ChoosePin ?: return
        if (asked.isSaving || !isPin(pin)) return
        when (firstPin) {
            null -> {
                firstPin = pin
                state.value = asked.copy(isSecondTime = true, problem = null)
            }

            pin -> {
                agreedPin = pin
                state.value = asked.copy(isSaving = true, problem = null)
                save(pin)
            }

            else -> {
                chooseAgain(NewPinProblem.DIFFERENT)
            }
        }
    }

    /**
     * Everything at once, for a form that shows it all: [proof] is the password or the current PIN, whichever is asked
     * for, and [newPin] has been typed the same twice. Once the current PIN is proven, only [newPin] counts.
     */
    fun submit(
        proof: String,
        newPin: String,
    ) {
        if (!isPin(newPin)) return
        when (val asked = state.value) {
            is PinSetupUiState.EnterPassword -> {
                if (proof.isEmpty() || asked.isSaving) return
                password = proof
                currentPin = null
                agreedPin = newPin
                state.value = asked.copy(isSaving = true, problem = null)
                save(newPin)
            }

            is PinSetupUiState.EnterCurrentPin -> {
                if (!asked.isChecking && isPin(proof)) tryCurrentPin(asked, proof) { save(newPin) }
            }

            is PinSetupUiState.ChoosePin -> {
                if (asked.isSaving) return
                state.value = asked.copy(isSaving = true, problem = null)
                save(newPin)
            }

            PinSetupUiState.Closed, PinSetupUiState.Starting, PinSetupUiState.HandOver,
            PinSetupUiState.ReadyToAdd, is PinSetupUiState.ResetPassword, is PinSetupUiState.Saved,
            -> {
                return
            }
        }
    }

    private suspend fun firstStep(): PinSetupUiState =
        when {
            !hadPin -> passwordStep(PasswordReason.NO_PIN_YET)
            goal == PinGoal.ADD_SOMEONE -> PinSetupUiState.ReadyToAdd
            isLocked() -> passwordStep(PasswordReason.TOO_MANY_TRIES)
            else -> PinSetupUiState.EnterCurrentPin(isOnline = network.isOnline())
        }

    private fun save(pin: String) {
        viewModelScope.launch {
            val current = currentPin
            val saved =
                if (current ==
                    null
                ) {
                    pins.setWithPassword(pin, password.orEmpty())
                } else {
                    pins.change(current, pin)
                }
            when (saved) {
                is AppResult.Success -> {
                    forgetTyped()
                    state.value =
                        if (goal ==
                            PinGoal.ADD_SOMEONE
                        ) {
                            PinSetupUiState.HandOver
                        } else {
                            PinSetupUiState.Saved(isNew = !hadPin)
                        }
                }

                is AppResult.Failure -> {
                    notSaved(saved.error)
                }
            }
        }
    }

    private suspend fun notSaved(error: AppError) {
        val passwordProblem = error.asPasswordProblem()
        when {
            // Changed on another device while they typed.
            error is ProfileError.WrongPin -> {
                forgetTyped()
                val _ = pins.refresh()
                askCurrentPin()
            }

            currentPin == null && passwordProblem != PasswordProblem.OTHER -> {
                // With the PIN kept, only the password has to be typed again, or the same one sent again.
                state.value = passwordStep(passwordReason).copy(problem = passwordProblem)
            }

            else -> {
                chooseAgain(if (error.isNoServer()) NewPinProblem.NO_SERVER else NewPinProblem.OTHER)
            }
        }
    }

    private fun chooseAgain(problem: NewPinProblem?) {
        firstPin = null
        agreedPin = null
        state.value = PinSetupUiState.ChoosePin(goal, problem = problem)
    }

    private fun askCurrentPin(problem: PinProblem? = null) {
        forgetTyped()
        state.value = PinSetupUiState.EnterCurrentPin(isOnline = network.isOnline(), problem = problem)
    }

    private fun askPassword(reason: PasswordReason) {
        forgetTyped()
        state.value = passwordStep(reason)
    }

    private fun passwordStep(reason: PasswordReason): PinSetupUiState.EnterPassword {
        passwordReason = reason
        return PinSetupUiState.EnterPassword(
            firstName = firstName,
            reason = reason,
            goal = goal,
            isOnline = network.isOnline(),
        )
    }

    private fun forgetTyped() {
        password = null
        currentPin = null
        firstPin = null
        agreedPin = null
        typedPassword.forget()
    }

    /** When this can't be told they are offered to add one, which only needs their password and so always works. */
    private suspend fun isPinHere(): Boolean =
        try {
            lock.isSet()
        } catch (_: SecureStorageUnavailableException) {
            false
        }

    private suspend fun isLocked(): Boolean =
        try {
            lock.needsPassword()
        } catch (_: SecureStorageUnavailableException) {
            false
        }
}

/** Whether nothing is under way, so another can start. */
private val PinSetupUiState.isOver
    get() =
        this == PinSetupUiState.Closed || this == PinSetupUiState.ReadyToAdd || this is PinSetupUiState.Saved
