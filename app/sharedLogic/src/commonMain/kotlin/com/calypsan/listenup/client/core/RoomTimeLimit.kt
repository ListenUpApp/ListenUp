package com.calypsan.listenup.client.core

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * Runs [block], which reaches the database, for [limit] at most: its result, or null when it was stopped then.
 *
 * A workaround for a fault in Room 3.0, not a replacement for `withTimeoutOrNull`: use that wherever no database call can
 * be inside. Room 3.0 takes its caller's timeout for its own while it waits for a busy database, and then waits again,
 * forever. It may also take the connection once it is free and never give it back, so that every later write waits until
 * the app restarts. This stops [block] by an ordinary cancel instead, which Room obeys.
 *
 * Never call it inside a `withTimeout` or `withTimeoutOrNull`: theirs is passed down to [block] as the cause of its
 * cancel, which brings the fault back.
 *
 * Room 3.1.0 is expected to fix it (3.1.0-rc01 does). `RoomCallerTimeoutTest` fails once Room has: then remove this file.
 *
 * Nothing of [block] goes on after this returns: it waits for what it stopped to end. A [block] that finishes all the same
 * gives its result, a little after [limit].
 */
suspend fun <T : Any> resultWithin(
    limit: Duration,
    block: suspend () -> T?,
): T? =
    coroutineScope {
        // Kept apart from the Deferred, which drops the result of work that finishes after it was cancelled.
        var result: T? = null
        val work = async { result = block() }
        val isDone = withTimeoutOrNull(limit) { work.join() } != null
        if (isDone) {
            // Passes on a cancellation that [block] itself threw.
            work.await()
        } else {
            work.cancel()
            work.join()
        }
        result
    }

/** [resultWithin] for a [block] with no result: false when it was stopped at [limit]. */
internal suspend fun endsWithin(
    limit: Duration,
    block: suspend () -> Unit,
): Boolean =
    resultWithin(limit) {
        block()
        true
    } ?: false
