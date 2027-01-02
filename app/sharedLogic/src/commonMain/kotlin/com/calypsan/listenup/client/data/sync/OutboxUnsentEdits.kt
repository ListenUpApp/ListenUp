package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.endsWithin
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.UnsentEdits
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/** How long saving and sending may take together. Someone is waiting for the answer. */
private val LAST_TRY_TIMEOUT = 5.seconds

/**
 * [UnsentEdits] over the outbox.
 *
 * @param saveWhatIsHeld Saves what the player still holds back: where it is, and a finish that could be taken back.
 */
internal class OutboxUnsentEdits(
    private val queue: PendingOperationQueue,
    private val edits: PendingOperationV2Dao,
    private val state: SyncEngineState,
    private val authState: StateFlow<AuthState>,
    private val saveWhatIsHeld: suspend () -> Unit,
) : UnsentEdits {
    /** Whether the last [send] ran out of time: another one right after it would only keep them waiting longer. */
    @Volatile
    var ranOutOfTime = false
        private set

    override suspend fun send(): Boolean {
        ranOutOfTime = false
        val result =
            suspendRunCatching {
                var isSaved = false
                ranOutOfTime =
                    !endsWithin(LAST_TRY_TIMEOUT) {
                        saveWhatIsHeld()
                        isSaved = true
                        if (edits.countDispatchable() > 0 && canTry()) sendWaiting()
                    }
                isSaved && edits.countDispatchable() == 0 && edits.countDeadLetters() == 0
            }
        return when (result) {
            is AppResult.Success -> {
                result.data
            }

            is AppResult.Failure -> {
                logger.warn { "Can't tell what the server lacks: ${result.error}" }
                false
            }
        }
    }

    /**
     * Whether a try can get anywhere. In an open library the live connection says whether the server is there. A profile
     * opened only to be removed has asked for none yet, so there it takes a try to find out.
     */
    private fun canTry(): Boolean {
        val engine = state.value
        val isServerAway = engine.realtimeWanted && engine.connection !is ConnectionState.Connected
        return !isServerAway && authState.value !is AuthState.SessionLapsed
    }

    /**
     * One drain sends one edit per book, shelf and so on: this goes on while that gets anywhere. It is the last chance,
     * so an edit still waiting after a failure is tried too.
     */
    private suspend fun sendWaiting() {
        while (queue.drain(ignoringWaits = true).madeProgress) logger.debug { "Sent a wave of edits" }
    }
}
