package com.calypsan.listenup.client.presentation.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.sync.reconnectDelayMillis
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.client.domain.usecase.auth.CollectDeviceSignInUseCase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val CODE_GROUP = 4

/** Keeps the pause between tries at 16 seconds or less: an approval given meanwhile is only kept for a minute. */
private const val LONGEST_PAUSE_AFTER = 4

/**
 * Keeps a code on the screen of a device nobody is signed in to, until somebody approves it on another one.
 *
 * It needs nobody at the device: a code that runs out is replaced, and a lost connection is tried again for as long as
 * the screen is open. Only a refusal stops it, so that the person who said no isn't asked again at once.
 *
 * [hasOthers] says whether somebody already has a profile on this device.
 */
class DeviceCodeViewModel internal constructor(
    private val deviceSignIn: DeviceSignInRepository,
    private val collect: CollectDeviceSignInUseCase,
    private val hasOthers: () -> Boolean,
) : ViewModel() {
    val state: StateFlow<DeviceCodeUiState>
        field = MutableStateFlow<DeviceCodeUiState>(DeviceCodeUiState.GettingCode)

    private var showing: Job? = null

    /** How often in a row the server couldn't be reached. */
    private var failures = 0

    init {
        newCode()
    }

    /** Starts again with a new code, after a refusal. */
    fun newCode() {
        showing?.cancel()
        showing = viewModelScope.launch { showCodes() }
    }

    private suspend fun showCodes() {
        state.value = DeviceCodeUiState.GettingCode
        failures = 0
        while (true) {
            when (val asked = deviceSignIn.request(hasOthers())) {
                is AppResult.Failure -> {
                    state.value = DeviceCodeUiState.CantGetCode(asked.error)
                    pauseAfter(asked.error)
                }

                is AppResult.Success -> {
                    failures = 0
                    if (!needsAnother(asked.data)) return
                }
            }
        }
    }

    /** Shows [ticket]'s code until it is answered or runs out. Whether a new code should take its place. */
    private suspend fun needsAnother(ticket: DeviceSignInTicket): Boolean =
        when (awaitAnswer(ticket)) {
            DeviceSignInStatus.APPROVED -> {
                !signIn(ticket)
            }

            DeviceSignInStatus.DECLINED -> {
                state.value = DeviceCodeUiState.Declined
                false
            }

            DeviceSignInStatus.WAITING, DeviceSignInStatus.EXPIRED, DeviceSignInStatus.UNKNOWN -> {
                true
            }
        }

    private suspend fun awaitAnswer(ticket: DeviceSignInTicket): DeviceSignInStatus {
        val showing = DeviceCodeUiState.Showing(ticket.userCode.chunked(CODE_GROUP).joinToString("-"))
        state.value = showing
        while (true) {
            val answer =
                deviceSignIn.awaitAnswer(ticket.deviceSecret) {
                    failures = 0
                    state.value = showing
                }
            when (answer) {
                is AppResult.Success -> {
                    return answer.data
                }

                is AppResult.Failure -> {
                    state.value = showing.copy(isOffline = true)
                    pauseAfter(answer.error)
                }
            }
        }
    }

    /** False when the approval can't be used any more. */
    private suspend fun signIn(ticket: DeviceSignInTicket): Boolean {
        while (true) {
            when (val signedIn = collect(ticket.deviceSecret)) {
                is AppResult.Success -> {
                    state.value = DeviceCodeUiState.SignedIn(signedIn.data.displayName)
                    return true
                }

                is AppResult.Failure -> {
                    if (signedIn.error is AuthError.DeviceSignInNotFound) return false
                    pauseAfter(signedIn.error)
                }
            }
        }
    }

    private suspend fun pauseAfter(error: AppError) {
        val asTold = (error as? AuthError.RateLimited)?.retryAfterSeconds?.seconds
        delay(asTold ?: reconnectDelayMillis(failures.coerceAtMost(LONGEST_PAUSE_AFTER)).milliseconds)
        failures++
    }
}
