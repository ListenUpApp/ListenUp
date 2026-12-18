package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrElse
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val logger = KotlinLogging.logger {}

/**
 * The sign-in every assistant function asks for, answered only while the listener signed in has let assistants in
 * ("Let assistants use ListenUp", [AssistantAccessPreference]). Otherwise it answers [AuthError.AssistantAccessOff],
 * which an assistant is told as denied, before anything is read or played.
 *
 * [AssistantAccess] keeps the functions themselves on only while the switch is, but the system's record of that can
 * be stale: a process that died before turning them off for a listener who never let assistants in, or every retry
 * refused. So each call checks the switch itself, and a call that arrives while it is off (the system still thinks
 * the functions are on, or it wouldn't have made it) turns them off again, as far as the system lets it.
 */
internal class AssistantAccessGate(
    private val signIn: AssistantSignIn,
    private val access: AssistantAccessPreference,
    private val functions: AssistantFunctionSwitch?,
) : AssistantSignIn {
    override suspend fun signedIn(): AppResult<UserId> {
        val listener = signIn.signedIn().getOrElse { return AppResult.Failure(it) }
        val allowed =
            withTimeoutOrNull(SWITCH_READ_BOUND) { access.assistantAccessEnabled.first() }
                ?: return AppResult.Failure(
                    AuthError.CredentialsUnavailable(debugInfo = "assistants switch unread after $SWITCH_READ_BOUND"),
                )
        if (allowed) return AppResult.Success(listener)
        turnFunctionsOff()
        return AppResult.Failure(AuthError.AssistantAccessOff(debugInfo = "switch off for the signed-in listener"))
    }

    private suspend fun turnFunctionsOff() {
        val switch = functions ?: return
        try {
            switch.setAllEnabled(false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The call is refused either way; AssistantAccess turns them off again when the switch next changes.
            logger.warn(e) { "Could not turn the assistant functions off after a call the switch refused" }
        }
    }

    private companion object {
        /**
         * How long a call waits to read the switch once the sign-in is decided: one secure-storage read, the first
         * time a process reads it.
         */
        val SWITCH_READ_BOUND: Duration = 5.seconds
    }
}
