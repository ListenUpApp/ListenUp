package com.calypsan.listenup.client.data.local.db

import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/** How many connections Room reads on beside the one it writes on. None in the browser, where one does both. */
internal expect val READER_CONNECTIONS: Int

/** What a query runs with so that [isCallerCancelled] can tell. Changes no thread, and is empty where nobody can tell. */
internal expect val callerContext: CoroutineContext

/** True when the coroutine making this database call has been cancelled. Always false where nobody can tell. */
internal expect fun isCallerCancelled(): Boolean

/**
 * Waits until nobody has a connection, by having every one of them at once. Room hands them out in the order they were
 * asked for: whoever asked before this has finished by then, a transaction waiting between two statements included, and
 * whoever asks later waits its turn. Afterwards the database is free to use, or to close.
 *
 * The writer comes first, as a transaction may be waiting for somebody else's read. Not for a database in memory: that
 * one has a single connection, whatever the platform.
 */
internal suspend fun ListenUpDatabase.awaitIdle() {
    val taken = Channel<Unit>(Channel.UNLIMITED)
    val letGo = CompletableDeferred<Unit>()

    suspend fun hold() {
        taken.send(Unit)
        letGo.await()
    }

    coroutineScope {
        launch { useWriterConnection { hold() } }
        taken.receive()
        repeat(READER_CONNECTIONS) { launch { useReaderConnection { hold() } } }
        repeat(READER_CONNECTIONS) { taken.receive() }
        letGo.complete(Unit)
    }
}
