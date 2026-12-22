package com.calypsan.listenup.server.db.sqldelight

import app.cash.sqldelight.TransactionWithReturn
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Max attempts for a transaction that keeps hitting a transient SQLite busy/snapshot error. */
private const val MAX_TX_ATTEMPTS = 10

/** Jitter bounds (ms) between retry attempts. */
private const val MIN_RETRY_DELAY_MS = 10L
private const val MAX_RETRY_DELAY_MS = 500L

/**
 * Runs [body] inside a SQLDelight [TransactionWithReturn] on [sqlIoDispatcher], returning [body]'s
 * result on commit. The transaction commits on normal return (including a returned
 * [com.calypsan.listenup.api.result.AppResult.Failure]); an exception thrown from [body] rolls back
 * and re-throws.
 *
 * Retries the WHOLE transaction up to [MAX_TX_ATTEMPTS] times when it fails with a transient
 * [isRetryableSqliteError] (SQLITE_BUSY / SQLITE_BUSY_SNAPSHOT), with a jittered backoff between
 * attempts. `busy_timeout` on the driver covers plain SQLITE_BUSY; this covers
 * SQLITE_BUSY_SNAPSHOT (returned immediately, snapshot stale). A [CancellationException] is never
 * retried.
 *
 * The [ListenUpDatabase] implements the synchronous [app.cash.sqldelight.Transacter] — there is no
 * suspending variant — so the [withContext] wrapper is the canonical way to keep coroutine dispatch
 * honest. [sqlIoDispatcher] delegates to [com.calypsan.listenup.core.IODispatcher], which resolves to
 * `Dispatchers.IO` on both JVM and Kotlin/Native.
 */
suspend fun <T> suspendTransaction(
    db: ListenUpDatabase,
    body: TransactionWithReturn<T>.() -> T,
): T =
    withContext(sqlIoDispatcher) {
        // Mirror any TransactionLocal carried in the coroutine context onto this thread for the
        // synchronous transaction body — the cross-platform replacement for the JVM-only
        // ThreadContextElement. The desired value is read from the context once (it doesn't change
        // across attempts), but applied fresh on EVERY attempt: a retry resumes after `delay(...)`,
        // which can land on a different worker thread where the mirror was never set, or one still
        // holding a previous coroutine's value. Save/restore the prior value per attempt so nested
        // transactions compose.
        val desired = coroutineContext[TransactionLocal]?.value
        var lastError: Throwable? = null
        repeat(MAX_TX_ATTEMPTS) { attempt ->
            val priorTxLocal = currentTransactionLocal()
            setTransactionLocal(desired)
            try {
                return@withContext db.transactionWithResult { body() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (!e.isRetryableSqliteError()) throw e
                lastError = e
            } finally {
                setTransactionLocal(priorTxLocal)
                // Already ended, unless its COMMIT threw: SQLDelight then runs no hook, and a close would
                // wait for this transaction for as long as the process lives.
                currentRunningTransaction()?.end()
                setRunningTransaction(null)
            }
            if (attempt < MAX_TX_ATTEMPTS - 1) {
                delay(Random.nextLong(MIN_RETRY_DELAY_MS, MAX_RETRY_DELAY_MS + 1))
            }
        }
        throw lastError ?: error("suspendTransaction retry loop exited without a result")
    }
