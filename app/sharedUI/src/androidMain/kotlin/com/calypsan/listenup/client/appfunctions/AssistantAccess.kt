package com.calypsan.listenup.client.appfunctions

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import com.calypsan.listenup.client.domain.model.AuthState
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull

private val logger = KotlinLogging.logger {}

/** Whether this device can host assistant functions: the platform service exists from Android 16 (API 36). */
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.BAKLAVA)
internal fun supportsAssistantFunctions(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA

/** Turns every one of ListenUp's assistant functions on or off together. */
internal fun interface AssistantFunctionSwitch {
    /** Set every function's enabled state to [enabled]. */
    suspend fun setAllEnabled(enabled: Boolean)
}

/**
 * Keeps ListenUp's assistant functions on exactly while someone is signed in and has turned "Let assistants use
 * ListenUp" on, and off otherwise. [functions] is null where the device can't host them, and then nothing is done.
 *
 * The functions are declared disabled, and the system remembers what is set here across restarts, so nothing is
 * decided while either input is still unknown: the auth state before startup has settled, or the switch before
 * storage has been read. A cold start by an assistant's own call must not switch the functions off under it.
 */
internal class AssistantAccess(
    private val authStates: Flow<AuthState>,
    private val switchedOn: Flow<Boolean>,
    private val functions: AssistantFunctionSwitch?,
) {
    /** Follows both inputs until the caller's scope is cancelled. */
    suspend fun run() {
        val switch = functions ?: return
        combine(authStates.mapNotNull { it.hasListener() }, switchedOn) { signedIn, on -> signedIn && on }
            .distinctUntilChanged()
            .collect { allowed -> apply(switch, allowed) }
    }

    private suspend fun apply(
        switch: AssistantFunctionSwitch,
        allowed: Boolean,
    ) {
        try {
            switch.setAllEnabled(allowed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Could not turn the assistant functions ${if (allowed) "on" else "off"}" }
        }
    }
}

/**
 * Whether a listener is signed in on this device, or null while startup has not decided. A lapsed session keeps its
 * listener and their library on the device, so it counts as signed in. An exhaustive `when` with no `else`: a new
 * [AuthState] must be classified here, as `isInShell` requires.
 */
private fun AuthState.hasListener(): Boolean? =
    when (this) {
        is AuthState.Authenticated,
        is AuthState.SessionLapsed,
        -> true

        is AuthState.NeedsServerUrl,
        is AuthState.NeedsSetup,
        is AuthState.NeedsLogin,
        is AuthState.PendingApproval,
        -> false

        is AuthState.Initializing,
        is AuthState.CheckingServer,
        -> null
    }
