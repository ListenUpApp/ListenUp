package com.calypsan.listenup.client.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * The starts still being answered, of which only the last asked for may go on: each prepares a book for the one player,
 * and Media3 runs the requests of today's cars side by side, so whichever finished last would otherwise win.
 *
 * A start that is replaced is cancelled, as all of them are when [serviceScope] is. Not thread-safe: it is for the
 * session's own thread, which [serviceScope] runs on too. That is also what makes a cancelled start harmless, because
 * nothing can replace it between the prepare handing its book to the player's state and the start being answered.
 */
internal class StartsInFlight(
    serviceScope: CoroutineScope,
) {
    private val requests = SupervisorJob(serviceScope.coroutineContext[Job])
    private val scope = serviceScope + requests
    private var latestStart: Job? = null

    /** Runs [answer] for a start someone asked for, in place of everything in flight. */
    fun replaceWith(answer: suspend CoroutineScope.() -> Unit): Job {
        requests.cancelChildren()
        return scope.launch(block = answer).also { latestStart = it }
    }

    /**
     * Runs [answer] for a request that starts nothing, the system's resume card. It gives way to any start: cancelled
     * from the outset when one is in flight, and by the next one that comes.
     */
    fun giveWayWith(answer: suspend CoroutineScope.() -> Unit): Job =
        if (latestStart?.isActive == true) {
            scope.launch(start = CoroutineStart.LAZY, block = answer).apply { cancel() }
        } else {
            scope.launch(block = answer)
        }
}
