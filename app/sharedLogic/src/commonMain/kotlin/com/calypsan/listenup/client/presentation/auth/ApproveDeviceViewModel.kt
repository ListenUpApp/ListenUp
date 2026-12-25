package com.calypsan.listenup.client.presentation.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.DeviceSignInDetails
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrNull
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.device.deviceDisplayName
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.profiles.isNoServer
import com.calypsan.listenup.core.SecureStorageUnavailableException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val CODE_LENGTH = 8
private const val CODE_GROUP = 4

/** Longer names end in dots, so that a name can't pass itself off as part of the question. */
private const val LONGEST_NAME = 60

/**
 * Signs another device in as the person whose library is open here, once they have seen what it is and said yes.
 *
 * Opening a code, by scanning or typing it, only ever asks: somebody can be sent a code that isn't their own device's.
 *
 * It asks for no PIN. Only somebody who has none, joining a device that others use, makes one before approving, because
 * there a PIN is what keeps their library from the others. The screens for that are `PinSetupViewModel`'s.
 *
 * Leaving without an answer sends nothing: the other device keeps its code until it runs out.
 */
class ApproveDeviceViewModel internal constructor(
    private val deviceSignIn: DeviceSignInRepository,
    private val pins: ProfilePinRepository,
    private val lock: ProfilePinLock,
    private val users: UserRepository,
    private val instance: InstanceRepository,
    private val connectedServerId: suspend () -> String?,
) : ViewModel() {
    val state: StateFlow<ApproveDeviceUiState>
        field = MutableStateFlow<ApproveDeviceUiState>(ApproveDeviceUiState.EnterCode())

    private var code = ""
    private var hasOthers = false
    private var lookup: Job? = null
    private var pinWatch: Job? = null

    /** The server a scanned code says it is for. */
    private var scannedFrom: ScannedFrom? = null

    /** The question to come back to once there is a PIN. */
    private var question: ApproveDeviceUiState.Asking? = null

    /**
     * Looks up a code that was scanned, for the server [serverId], which calls itself [serverName]. Does nothing while an
     * answer is on its way.
     */
    fun open(
        scanned: String,
        serverId: String?,
        serverName: String?,
    ) {
        if (isAnswering()) return
        code = plain(scanned)
        scannedFrom = ScannedFrom(serverId, serverName?.let(::oneShortLine))
        lookUpScanned()
    }

    /** Looks up a code that was typed, with or without its dash. Does nothing until it is complete. */
    fun enterCode(typed: String) {
        val asked = state.value as? ApproveDeviceUiState.EnterCode ?: return
        val entered = plain(typed)
        if (asked.isChecking || entered.length != CODE_LENGTH) return
        code = entered
        scannedFrom = null
        state.value = ApproveDeviceUiState.EnterCode(isChecking = true)
        lookUp { problem -> ApproveDeviceUiState.EnterCode(problem = problem) }
    }

    /** Tries a scanned code again after a problem. */
    fun retry() {
        val stopped = state.value as? ApproveDeviceUiState.LookingUp ?: return
        if (stopped.problem != null) lookUpScanned()
    }

    /** Goes to typing a code, from wherever this has ended. */
    fun typeAnother() {
        if (isAnswering()) return
        lookup?.cancel()
        question = null
        state.value = ApproveDeviceUiState.EnterCode()
    }

    /** Yes: signs the device in, or asks for a PIN first. */
    fun approve() {
        answer { asked ->
            when (val pin = isPinMissing()) {
                is AppResult.Failure -> {
                    asked.failed(pin.error)
                }

                is AppResult.Success -> {
                    if (pin.data) {
                        question = asked.copy(isAnswering = false, problem = null)
                        awaitPin()
                        ApproveDeviceUiState.PinNeeded(asked.device, asked.personId, asked.personName)
                    } else {
                        asked.decided(approve = true, then = ApproveDeviceUiState.Approved(asked.device))
                    }
                }
            }
        }
    }

    /** No: turns the device away. */
    fun decline() {
        answer { it.decided(approve = false, then = ApproveDeviceUiState.Declined) }
    }

    /** Returns to the question once a PIN has been made. Nothing is approved by that. */
    private fun awaitPin() {
        pinWatch?.cancel()
        pinWatch =
            viewModelScope.launch {
                lock.changes.first { hasPinHere() }
                if (state.value is ApproveDeviceUiState.PinNeeded) question?.let { state.value = it }
            }
    }

    private fun lookUpScanned() {
        state.value = ApproveDeviceUiState.LookingUp()
        lookUp { problem ->
            if (problem == DeviceCodeProblem.NOT_VALID) {
                ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.EXPIRED)
            } else {
                ApproveDeviceUiState.LookingUp(problem)
            }
        }
    }

    private fun lookUp(onProblem: (DeviceCodeProblem) -> ApproveDeviceUiState) {
        question = null
        lookup?.cancel()
        lookup =
            viewModelScope.launch {
                state.value =
                    otherServer() ?: when (val found = deviceSignIn.find(code)) {
                        is AppResult.Success -> ask(found.data) ?: onProblem(DeviceCodeProblem.OTHER)
                        is AppResult.Failure -> onProblem(found.error.asCodeProblem())
                    }
            }
    }

    /** What to say when the scanned code is for a server other than this one, or null when it isn't, or can't be told. */
    private suspend fun otherServer(): ApproveDeviceUiState.OtherServer? {
        val from = scannedFrom ?: return null
        val theirs = from.serverId ?: return null
        val ours =
            try {
                connectedServerId()
            } catch (_: SecureStorageUnavailableException) {
                null
            }
        if (ours == null || ours == theirs) return null
        return ApproveDeviceUiState.OtherServer(theirs = from.serverName, ours = ourServerName())
    }

    private suspend fun ourServerName(): String? = instance.getServerInfo().getOrNull()?.name

    /** Null when nobody's library is open any more. */
    private suspend fun ask(found: DeviceSignInDetails): ApproveDeviceUiState.Asking? {
        val person = users.getCurrentUser() ?: return null
        hasOthers = found.hasOthers
        return ApproveDeviceUiState.Asking(
            device = found.device.toApprove(),
            personId = person.idString,
            personName = person.displayName,
            serverName = ourServerName(),
            code = code.chunked(CODE_GROUP).joinToString("-"),
        )
    }

    private fun isAnswering() = (state.value as? ApproveDeviceUiState.Asking)?.isAnswering == true

    private fun answer(result: suspend (ApproveDeviceUiState.Asking) -> ApproveDeviceUiState) {
        val asked = state.value as? ApproveDeviceUiState.Asking ?: return
        if (asked.isAnswering) return
        state.value = asked.copy(isAnswering = true, problem = null)
        viewModelScope.launch { state.value = result(asked) }
    }

    private suspend fun ApproveDeviceUiState.Asking.decided(
        approve: Boolean,
        then: ApproveDeviceUiState,
    ): ApproveDeviceUiState =
        when (val decided = deviceSignIn.decide(this@ApproveDeviceViewModel.code, approve)) {
            is AppResult.Success -> then
            is AppResult.Failure -> failed(decided.error)
        }

    private fun ApproveDeviceUiState.Asking.failed(error: AppError): ApproveDeviceUiState {
        val problem = error.asCodeProblem()
        // The code can't be answered any more, so there is nothing left to ask.
        if (problem == DeviceCodeProblem.NOT_VALID) {
            return ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.EXPIRED)
        }
        return copy(isAnswering = false, problem = problem)
    }

    /** Whether the device has others and this person has no PIN. Asks their account only when this device knows of none. */
    private suspend fun isPinMissing(): AppResult<Boolean> {
        if (!hasOthers || hasPinHere()) return AppResult.Success(false)
        return when (val refreshed = pins.refresh()) {
            is AppResult.Success -> AppResult.Success(!hasPinHere())
            is AppResult.Failure -> refreshed
        }
    }

    /** When this can't be told they go on: the other device lets nobody join without a PIN, whatever is said here. */
    private suspend fun hasPinHere(): Boolean =
        try {
            lock.isSet()
        } catch (_: SecureStorageUnavailableException) {
            true
        }
}

private data class ScannedFrom(
    val serverId: String?,
    val serverName: String?,
)

/** Capitals and digits only, as the server reads it. Codes never have an O, I or L, so those are what they look like. */
private fun plain(code: String) =
    code
        .uppercase()
        .filter { it in 'A'..'Z' || it in '0'..'9' }
        .replace('O', '0')
        .replace('I', '1')
        .replace('L', '1')

private fun oneShortLine(name: String): String? {
    val line = name.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    return if (line.length > LONGEST_NAME) line.take(LONGEST_NAME).trimEnd() + "…" else line.ifEmpty { null }
}

private fun DeviceInfo.toApprove() =
    DeviceToApprove(
        // Its platform is said beside its name, and doesn't stand in for one.
        name = deviceDisplayName(systemName = deviceName, model = deviceModel)?.let(::oneShortLine),
        platform = platform?.takeIf { it.isNotBlank() },
        deviceType = deviceType,
    )

private fun AppError.asCodeProblem() =
    when {
        this is AuthError.DeviceSignInNotFound -> DeviceCodeProblem.NOT_VALID
        this is AuthError.RateLimited -> DeviceCodeProblem.TOO_MANY_TRIES
        isNoServer() -> DeviceCodeProblem.NO_SERVER
        else -> DeviceCodeProblem.OTHER
    }
