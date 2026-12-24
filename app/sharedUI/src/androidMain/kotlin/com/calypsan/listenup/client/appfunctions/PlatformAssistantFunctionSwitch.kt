package com.calypsan.listenup.client.appfunctions

import android.content.Context
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionManager
import com.calypsan.listenup.core.appCoroutineExceptionHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** Every assistant function [ListenUpAppFunctionEntryPoint] declares, by id; a host test pins the list. */
@RequiresApi(36)
internal val ASSISTANT_FUNCTION_IDS: List<String> =
    [
        ListenUpAppFunctionService.FUNCTION_ID_PLAY_AUDIOBOOK,
        ListenUpAppFunctionService.FUNCTION_ID_RESUME_LISTENING,
        ListenUpAppFunctionService.FUNCTION_ID_SEARCH_AUDIOBOOKS,
        ListenUpAppFunctionService.FUNCTION_ID_GET_CONTINUE_LISTENING,
        ListenUpAppFunctionService.FUNCTION_ID_GET_LISTENING_STATS,
        ListenUpAppFunctionService.FUNCTION_ID_LIST_MY_SHELVES,
        ListenUpAppFunctionService.FUNCTION_ID_ADD_TO_SHELF,
        ListenUpAppFunctionService.FUNCTION_ID_SET_SLEEP_TIMER,
        ListenUpAppFunctionService.FUNCTION_ID_SET_PLAYBACK_SPEED,
        ListenUpAppFunctionService.FUNCTION_ID_GO_TO_CHAPTER,
    ]

/**
 * Where calls to the system run. The system can keep a call's callback long after its caller was cancelled, and with it
 * everything the calling coroutine reaches, which is a whole profile. Started here, a call reaches only itself.
 */
@Suppress("InjectDispatcher") // outlives every graph that could inject one
private val systemCalls = CoroutineScope(SupervisorJob() + Dispatchers.Default + appCoroutineExceptionHandler)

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
        // One function the system refuses must not hold the rest back; the refusal is reported once all were tried.
        val refusals = mutableListOf<Exception>()
        ASSISTANT_FUNCTION_IDS.forEach { id ->
            try {
                systemCalls.async { manager.setAppFunctionEnabled(id, state) }.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                refusals += e
            }
        }
        refusals.firstOrNull()?.let { first ->
            refusals.drop(1).forEach(first::addSuppressed)
            throw first
        }
    }
}

/** The switch for this device's assistant functions, or null where it can't host them. */
internal fun assistantFunctionSwitchOrNull(context: Context): AssistantFunctionSwitch? =
    if (supportsAssistantFunctions(context)) PlatformAssistantFunctionSwitch(context) else null
