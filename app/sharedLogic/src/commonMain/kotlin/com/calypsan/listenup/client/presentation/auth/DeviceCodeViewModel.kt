package com.calypsan.listenup.client.presentation.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrNull
import com.calypsan.listenup.client.data.sync.reconnectDelayMillis
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.usecase.auth.CollectDeviceSignInUseCase
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.client.share.ShareLinkCodec
import com.calypsan.listenup.client.share.ShareTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val CODE_GROUP = 4

/** Keeps the pause between tries at 16 seconds or less: an approval given meanwhile is only kept for a minute. */
private const val LONGEST_PAUSE_AFTER = 4

/** A connection lost for less than this isn't mentioned, so that a hiccup doesn't make the code flicker. */
private val UNMENTIONED_LOSS = 5.seconds

/** How long a first answer may take before the screen says that none comes. A request gives up much later than that. */
private val UNEXPLAINED_WAIT = 10.seconds

/**
 * Keeps a code on the screen of a device nobody is signed in to, until somebody approves it on another one.
 *
 * It needs nobody at the device: a code that runs out is replaced, and a lost connection is tried again for as long as
 * the screen is watched. Only a refusal stops it, so that the person who said no isn't asked again at once. When nobody
 * watches the screen it asks for nothing, and it goes on with the same code when somebody comes back.
 *
 * [hasOthers] says whether somebody already has a profile on this device.
 */
class DeviceCodeViewModel internal constructor(
    private val deviceSignIn: DeviceSignInRepository,
    private val collect: CollectDeviceSignInUseCase,
    private val instance: InstanceRepository,
    availabilities: FeatureAvailabilities,
    private val hasOthers: () -> Boolean,
) : ViewModel() {
    private val attempt = MutableStateFlow(0)

    /** The request whose code is on screen. It outlives [state]'s watchers. */
    private var ticket: DeviceSignInTicket? = null

    /** How this attempt ended, once it has. */
    private var outcome: DeviceCodeUiState? = null

    /** How often in a row the server couldn't be reached. */
    private var failures = 0

    /**
     * Watched all along, so that nothing is asked again of a server that turns out to be too old. One that was never
     * reached may not be: asking it for a code finds out.
     */
    private val serverTooOld: Flow<Boolean> =
        availabilities
            .observe(ServerFeature.DEVICE_SIGN_IN)
            .map { it is FeatureAvailability.NeedsNewerServer }
            .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<DeviceCodeUiState> =
        combine(attempt, serverTooOld) { _, isTooOld -> isTooOld }
            .flatMapLatest { isTooOld -> flow { emit(if (isTooOld) DeviceCodeUiState.NotSupported else showCodes()) } }
            .distinctUntilChanged()
            .transformLatest { next ->
                if (next.isConnectionLost()) delay(UNMENTIONED_LOSS)
                emit(next)
                if (next == DeviceCodeUiState.GettingCode) {
                    delay(UNEXPLAINED_WAIT)
                    emit(DeviceCodeUiState.CantGetCode(TransportError.Timeout()))
                }
            }.stateIn(viewModelScope, WhileSubscribedForUi, DeviceCodeUiState.GettingCode)

    private fun DeviceCodeUiState.isConnectionLost() =
        (this is DeviceCodeUiState.Showing && isOffline) ||
            (this is DeviceCodeUiState.CantGetCode && error !is AuthError.RateLimited)

    /** Starts again with a new code, after a refusal. */
    fun newCode() {
        if (outcome != DeviceCodeUiState.Declined) return
        outcome = null
        attempt.value++
    }

    /** Shows one code after another until somebody answers, and returns what to show then. */
    private suspend fun FlowCollector<DeviceCodeUiState>.showCodes(): DeviceCodeUiState {
        failures = 0
        while (true) {
            outcome?.let { return it }
            val current = ticket ?: requestCode().also { ticket = it }
            when (awaitAnswer(current)) {
                DeviceSignInStatus.APPROVED -> signIn(current)
                DeviceSignInStatus.DECLINED -> outcome = DeviceCodeUiState.Declined
                DeviceSignInStatus.WAITING, DeviceSignInStatus.EXPIRED, DeviceSignInStatus.UNKNOWN -> Unit
            }
            ticket = null
        }
    }

    private suspend fun FlowCollector<DeviceCodeUiState>.requestCode(): DeviceSignInTicket {
        emit(DeviceCodeUiState.GettingCode)
        while (true) {
            when (val asked = deviceSignIn.request(hasOthers())) {
                is AppResult.Success -> {
                    failures = 0
                    return asked.data
                }

                is AppResult.Failure -> {
                    emit(DeviceCodeUiState.CantGetCode(asked.error))
                    pauseAfter(asked.error)
                }
            }
        }
    }

    private suspend fun FlowCollector<DeviceCodeUiState>.awaitAnswer(ticket: DeviceSignInTicket): DeviceSignInStatus {
        val showing =
            DeviceCodeUiState.Showing(
                code = ticket.userCode.chunked(CODE_GROUP).joinToString("-"),
                link = linkTo(ticket.userCode),
            )
        emit(showing)
        while (true) {
            val answer =
                deviceSignIn.awaitAnswer(ticket.deviceSecret) {
                    failures = 0
                    emit(showing)
                }
            when (answer) {
                is AppResult.Success -> {
                    return answer.data
                }

                is AppResult.Failure -> {
                    emit(showing.copy(isOffline = true))
                    pauseAfter(answer.error)
                }
            }
        }
    }

    /** Names the server, so that somebody who is on another one learns that from the link. */
    private suspend fun linkTo(userCode: String): String {
        val server = instance.getServerInfo().getOrNull()
        return ShareLinkCodec.encode(ShareTarget.DeviceSignIn(userCode, server?.instanceId, server?.name))
    }

    /** Sets [outcome], unless the approval can't be used any more. */
    private suspend fun signIn(ticket: DeviceSignInTicket) {
        while (true) {
            // An approval can be collected once, so leaving the screen must not interrupt it halfway.
            val signedIn =
                withContext(NonCancellable) {
                    collect(ticket.deviceSecret).also { answer ->
                        if (answer is AppResult.Success) {
                            outcome = DeviceCodeUiState.SignedIn(answer.data.idString, answer.data.displayName)
                        }
                    }
                }
            if (signedIn !is AppResult.Failure || signedIn.error is AuthError.DeviceSignInNotFound) return
            pauseAfter(signedIn.error)
        }
    }

    private suspend fun pauseAfter(error: AppError) {
        val pause =
            if (error is AuthError.RateLimited) {
                error.retryAfterSeconds.seconds
            } else {
                reconnectDelayMillis(failures.coerceAtMost(LONGEST_PAUSE_AFTER)).milliseconds
            }
        delay(pause)
        failures++
    }
}
