package com.calypsan.listenup.client.data.local.db

import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/** How many connections Room reads on where those are apart from the one it writes on. It doesn't say, so a test does. */
internal const val ROOMS_READERS = 4

/**
 * Whether Room reads on connections of their own. It has one for everything in the browser, in memory, and on an Android
 * device short of memory, where it keeps no write-ahead log.
 */
internal expect suspend fun ListenUpDatabase.readsApart(): Boolean

/** What a query runs with so that [isCallerCancelled] can tell. Changes no thread, and is empty where nobody can tell. */
internal expect val callerContext: CoroutineContext

/** True when the coroutine making this database call has been cancelled. Always false where nobody can tell. */
internal expect fun isCallerCancelled(): Boolean

/**
 * Waits until nobody has a connection, by having every one of them at once. Room hands them out in the order they were
 * asked for: whoever asked before this has finished by then, a transaction waiting between two statements included, and
 * whoever asks later waits its turn. Afterwards the database is free to use, or to close.
 *
 * The writer comes first, as a transaction may be waiting for somebody else's read.
 */
internal suspend fun ListenUpDatabase.awaitIdle() {
    val readers = if (readsApart()) ROOMS_READERS else 0
    val taken = Channel<Unit>(Channel.UNLIMITED)
    val letGo = CompletableDeferred<Unit>()

    suspend fun hold() {
        taken.send(Unit)
        letGo.await()
    }

    coroutineScope {
        launch { useWriterConnection { hold() } }
        taken.receive()
        repeat(readers) { launch { useReaderConnection { hold() } } }
        repeat(readers) { taken.receive() }
        letGo.complete(Unit)
    }
}
