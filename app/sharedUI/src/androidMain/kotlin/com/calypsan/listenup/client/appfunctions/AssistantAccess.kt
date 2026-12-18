package com.calypsan.listenup.client.appfunctions

import android.content.Context
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.appfunctions.AppFunctionManager
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

private val logger = KotlinLogging.logger {}

/**
 * Whether this device can host assistant functions: Android 16 (API 36) or later, with the platform's assistant
 * function service present (a build can leave it out).
 */
internal fun supportsAssistantFunctions(context: Context): Boolean =
    hostsAssistantFunctions(Build.VERSION.SDK_INT) { AppFunctionManager.getInstance(context) != null }

/** [supportsAssistantFunctions] over its two facts; [hasManager] is asked only on a release that could have one. */
@ChecksSdkIntAtLeast(parameter = 0)
internal fun hostsAssistantFunctions(
    sdkInt: Int,
    hasManager: () -> Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.BAKLAVA && hasManager()

/** Turns every one of ListenUp's assistant functions on or off together. */
internal fun interface AssistantFunctionSwitch {
    /** Set every function's enabled state to [enabled]; throws if the system refused any of them. */
    suspend fun setAllEnabled(enabled: Boolean)
}

/**
 * Keeps ListenUp's assistant functions on exactly while "Let assistants use ListenUp" reads on, which it does only
 * while the listener who turned it on is the one signed in ([switchedOn]), and off otherwise. [functions] is null
 * where the device can't host them, and then nothing is done.
 *
 * The functions are declared disabled and the system remembers what is set here across restarts, so a change the
 * system refuses (it may not have indexed them yet just after an install) is tried again a few times, further apart
 * each time, rather than left wrong until the switch next changes. A newer value calls off the retries of an older one.
 */
internal class AssistantAccess(
    private val switchedOn: Flow<Boolean>,
    private val functions: AssistantFunctionSwitch?,
    private val firstRetryAfter: Duration = 2.seconds,
) {
    /** Follows the switch until the caller's scope is cancelled. */
    suspend fun run() {
        val switch = functions ?: return
        switchedOn.distinctUntilChanged().collectLatest { allowed -> apply(switch, allowed) }
    }

    private suspend fun apply(
        switch: AssistantFunctionSwitch,
        allowed: Boolean,
    ) {
        var wait = firstRetryAfter
        repeat(ATTEMPTS) { attempt ->
            try {
                switch.setAllEnabled(allowed)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Could not turn the assistant functions ${if (allowed) "on" else "off"}" }
            }
            if (attempt < ATTEMPTS - 1) {
                delay(wait)
                wait *= 2
            }
        }
        logger.error { "Gave up turning the assistant functions ${if (allowed) "on" else "off"} after $ATTEMPTS tries" }
    }

    private companion object {
        const val ATTEMPTS = 4
    }
}
