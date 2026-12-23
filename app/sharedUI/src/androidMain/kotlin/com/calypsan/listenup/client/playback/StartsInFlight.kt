package com.calypsan.listenup.client.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * The starts still being answered, of which only one may go on: each prepares a book for the one player, and Media3 runs
 * the requests of today's cars side by side, so whichever finished last would otherwise win. The one is the last that
 * named what to play; a resumption names nothing, so it only goes ahead when no start is in flight.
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

    /** Runs [answer] for a request that names what to play, in place of everything in flight. */
    fun replaceWith(answer: suspend CoroutineScope.() -> Unit): Job {
        requests.cancelChildren()
        return scope.launch(block = answer).also { latestStart = it }
    }

    /**
     * Runs [answer] for a resumption of the loaded book, unless a start is in flight: then it is cancelled from the
     * outset and the start goes on. Media3 asks for one at every Play on an empty player, so a Play while a book is
     * still being prepared means that book, not the one loaded before it.
     *
     * With [isForPlayback] it is a start itself, and replaces a resumption that only draws the system's resume card.
     */
    fun resumeWith(
        isForPlayback: Boolean,
        answer: suspend CoroutineScope.() -> Unit,
    ): Job =
        when {
            latestStart?.isActive == true -> {
                scope.launch(start = CoroutineStart.LAZY, block = answer).apply { cancel() }
            }

            isForPlayback -> {
                replaceWith(answer)
            }

            else -> {
                scope.launch(block = answer)
            }
        }
}
