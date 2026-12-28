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
 * forever. This stops [block] by an ordinary cancel instead, which Room obeys. So don't call it inside a `withTimeout`
 * either: that brings the fault back.
 *
 * Room 3.1.0 is expected to fix it (3.1.0-rc01 does). `RoomCallerTimeoutTest` fails once Room has: then remove this file.
 *
 * Nothing of [block] goes on after this returns: it waits for what it stopped to end.
 */
suspend fun <T : Any> resultWithin(
    limit: Duration,
    block: suspend () -> T?,
): T? =
    coroutineScope {
        val work = async { block() }
        val isDone = withTimeoutOrNull(limit) { work.join() } != null
        if (isDone) {
            work.await()
        } else {
            work.cancel()
            null
        }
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
