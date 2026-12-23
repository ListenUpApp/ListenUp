package com.calypsan.listenup.server.db

import com.calypsan.listenup.api.dto.backup.RestoreResult
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay

/** Time for a transaction to reach the pool's wait, and for a close to reach the pool. */
private val SETTLE = 300.milliseconds

/**
 * Closing the native driver while a transaction waits for its single write connection. The driver's
 * pool destroys the condition variable that transaction waits on, and glibc blocks the destroy until
 * every waiter has left, which none ever does. A server stopping and a restore both close the driver.
 *
 * The JVM driver opens a connection per transaction and has no such queue, hence a native spec.
 */
class CloseWithQueuedTransactionNativeTest :
    FunSpec({
        suspend fun DatabaseUnderLoad.queueWrite(): Deferred<Unit> {
            val asking = CompletableDeferred<Unit>()
            val queued =
                scope.async {
                    asking.complete(Unit)
                    suspendTransaction(db) { insert("queued") }
                }
            asking.await()
            delay(SETTLE)
            return queued
        }

        test("shutdown returns with one transaction running and another queued behind it") {
            DatabaseUnderLoad().use { load ->
                val held = load.holdWrite()
                val queued = load.queueWrite()

                val closing = load.scope.async { load.handle.close() }
                delay(SETTLE)
                held.release()

                closing.orHang("the close")
                held.result.orHang("the running transaction")
                shouldThrow<DatabaseClosedException> { queued.orHang("the queued transaction") }
                load.rows() shouldContainExactly ["held-1", "held-2"]
            }
        }

        test("a restore returns with one transaction running and another queued behind it") {
            DatabaseUnderLoad().use { load ->
                load.insert("from-backup")
                val restore = load.backUp()
                val held = load.holdWrite()
                val queued = load.queueWrite()

                val restoring = load.scope.async { restore.run() }
                load.awaitRefusing()
                held.release()

                restoring.orHang("the restore").shouldBeInstanceOf<AppResult.Success<RestoreResult>>()
                held.result.orHang("the running transaction")
                shouldThrow<DatabaseClosedException> { queued.orHang("the queued transaction") }
                load.rows() shouldContainExactly ["from-backup"]
                load.handle.close()
            }
        }
    })
