package com.calypsan.listenup.client.test.fake

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A database another writer holds for good, as a caller finds it with Room 3.0: an ordinary cancel ends the wait, a
 * timeout around it never does. Here that timeout fails the wait instead of hanging the spec, and sets [heardTimeout] for
 * callers that catch failures. `RoomCallerTimeoutTest` shows the same on the real Room.
 */
internal class BusyDatabase {
    var heardTimeout = false
        private set

    suspend fun read(): Nothing =
        try {
            awaitCancellation()
        } catch (e: TimeoutCancellationException) {
            heardTimeout = true
            throw AssertionError(
                "A timeout reached a database call, which Room 3.0 never gives up on: use resultWithin",
                e,
            )
        }

    fun <T> observe(): Flow<T> = flow { read() }
}
