package com.calypsan.listenup.client.appfunctions

import android.content.Context
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionManager
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

private val logger = KotlinLogging.logger {}

/** Every assistant function [ListenUpAppFunctionEntryPoint] declares, by id; a host test pins the list. */
@RequiresApi(36)
internal val ASSISTANT_FUNCTION_IDS: List<String> =
    [
        ListenUpAppFunctionService.FUNCTION_ID_PLAY_AUDIOBOOK,
    ]

/** [AssistantFunctionSwitch] over the platform's [AppFunctionManager]. */
@RequiresApi(36)
internal class PlatformAssistantFunctionSwitch(
    private val context: Context,
) : AssistantFunctionSwitch {
    override suspend fun setAllEnabled(enabled: Boolean) {
        val manager = AppFunctionManager.getInstance(context) ?: return
        val state =
            if (enabled) {
                AppFunctionManager.APP_FUNCTION_STATE_ENABLED
            } else {
                AppFunctionManager.APP_FUNCTION_STATE_DISABLED
            }
        // One function the system refuses (not indexed yet, just after an install) must not hold the rest back.
        ASSISTANT_FUNCTION_IDS.forEach { id ->
            try {
                manager.setAppFunctionEnabled(id, state)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Could not set $id to ${if (enabled) "enabled" else "disabled"}" }
            }
        }
    }
}

/** The switch for this device's assistant functions, or null where it can't host them. */
internal fun assistantFunctionSwitchOrNull(context: Context): AssistantFunctionSwitch? =
    if (supportsAssistantFunctions()) PlatformAssistantFunctionSwitch(context) else null
