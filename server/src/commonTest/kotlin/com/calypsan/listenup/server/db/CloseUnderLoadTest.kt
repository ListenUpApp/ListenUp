package com.calypsan.listenup.server.db

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.api.dto.backup.BackupEvent
import com.calypsan.listenup.api.dto.backup.RestoreResult
import com.calypsan.listenup.api.error.BackupError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.server.backup.AfterRestore
import com.calypsan.listenup.server.db.sqldelight.DriverFactory
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.sqlIoDispatcher
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.measureTime
import kotlin.time.measureTimedValue
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Enough threads refused at once that a close nearly always meets one that is being turned away. */
private const val HAMMERING_WORKERS = 24

/**
 * What the database promises work that is under way when it closes, for a shutdown or for a restore.
 * In `commonTest` so the JVM server and the shipped native one keep the same promises.
 */
class CloseUnderLoadTest :
    FunSpec({
        test("shutdown waits for the running transaction, and its write is kept") {
            DatabaseUnderLoad().use { load ->
                val held = load.holdWrite()

                val closing = load.scope.async { load.handle.close() }
                load.awaitRefusing()
                closing.isCompleted shouldBe false
                held.release()

                closing.orHang("the close")
                held.result.orHang("the running transaction") shouldBe "saved"
                load.rows() shouldContainExactly ["held-1", "held-2"]
            }
        }

        test("work that arrives once the database is closing or closed is refused, and writes nothing") {
            DatabaseUnderLoad().use { load ->
                val held = load.holdWrite()
                val closing = load.scope.async { load.handle.close() }
                load.awaitRefusing()

                shouldThrow<DatabaseClosedException> { suspendTransaction(load.db) { load.insert("late") } }
                shouldThrow<DatabaseClosedException> { load.insert("late") }
                held.release()
                closing.orHang("the close")
                held.result.orHang("the running transaction")

                shouldThrow<DatabaseClosedException> { suspendTransaction(load.db) { load.insert("late") } }
                shouldThrow<DatabaseClosedException> { load.insert("late") }
                load.rows() shouldContainExactly ["held-1", "held-2"]
            }
        }

        test("a restore replaces the database only after the running transaction has finished in it") {
            DatabaseUnderLoad().use { load ->
                val events = MutableSharedFlow<BackupEvent>(extraBufferCapacity = 64)
                load.insert("from-backup")
                val restore = load.backUp(events)
                val held =
                    load.holdWrite {
                        val sql = "UPDATE sync_meta SET value = '900' WHERE key = 'revision_counter'"
                        load.handle.sqlDriver.execute(identifier = null, sql = sql, parameters = 0)
                    }
                // Unconfined + UNDISPATCHED resumes inline inside tryEmit, so this reads the instant the
                // replaced file is about to be migrated.
                val finishedBeforeSwap = mutableListOf<Boolean>()
                val probe =
                    launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                        events.collect { if (it is BackupEvent.Migrating) finishedBeforeSwap += held.result.isCompleted }
                    }

                val restoring = load.scope.async { restore.run() }
                load.awaitRefusing()
                delay(500.milliseconds)
                finishedBeforeSwap.shouldBeEmpty()
                held.release()

                restoring.orHang("the restore").shouldBeInstanceOf<AppResult.Success<RestoreResult>>()
                probe.cancel()
                finishedBeforeSwap shouldBe [true]
                load.rows() shouldContainExactly ["from-backup"]
                // Clients saw revision 900 before the swap and refuse restored rows numbered below it.
                checkNotNull(load.handle.revisionCounter()) shouldBeGreaterThan 900L
                load.handle.close()
            }
        }

        test("shutdown gives up on a transaction that outlasts its limit, without breaking it") {
            DatabaseUnderLoad().use { load ->
                val held = load.holdWrite()

                val closing = load.scope.async { measureTime { load.handle.close() } }
                closing.orHang("the close") shouldBeLessThan 5.seconds
                held.result.isCompleted shouldBe false
                shouldThrow<DatabaseClosedException> { suspendTransaction(load.db) { load.insert("late") } }

                held.release()
                held.result.orHang("the running transaction") shouldBe "saved"
                load.rows() shouldContainExactly ["held-1", "held-2"]
            }
        }

        test("a close for a restore that outlasts its limit leaves the same database open and working") {
            DatabaseUnderLoad().use { load ->
                val held = load.holdWrite()

                load.handle.closePool(limit = 200.milliseconds) shouldBe false
                load.handle.sqlDriver.isOpen shouldBe true

                held.release()
                held.result.orHang("the running transaction") shouldBe "saved"
                suspendTransaction(load.db) { load.insert("later") }
                load.rows() shouldContainExactly ["held-1", "held-2", "later"]
                load.handle.closePool() shouldBe true
            }
        }

        test("a restore that cannot get the database to itself fails and changes nothing") {
            DatabaseUnderLoad().use { load ->
                val events = MutableSharedFlow<BackupEvent>(replay = 64)
                val restore = load.backUp(events)
                val held = load.holdWrite()

                val outcome = load.scope.async { restore.run() }.orHang("the restore")
                outcome.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<BackupError.DatabaseBusy>()
                // Nothing was swapped, so nothing may be announced as put back.
                events.replayCache.filterIsInstance<BackupEvent.RolledBack>().shouldBeEmpty()

                held.release()
                held.result.orHang("the running transaction") shouldBe "saved"
                suspendTransaction(load.db) { load.insert("later") }
                load.rows() shouldContainExactly ["held-1", "held-2", "later"]
                load.handle.close()
            }
        }

        test("a transaction that waited for its connection until the database was closing is refused") {
            DatabaseUnderLoad().use { load ->
                val waiting = CompletableDeferred<Unit>()
                val connectionFree = CompletableDeferred<Unit>()
                val real = DriverFactory().createDriver(load.handle.dbPath)
                val driver =
                    SwappableSqlDriver(
                        object : SqlDriver by real {
                            override fun newTransaction(): QueryResult<Transacter.Transaction> {
                                waiting.complete(Unit)
                                runBlocking { connectionFree.await() }
                                return real.newTransaction()
                            }
                        },
                    )
                val queued =
                    load.scope.async {
                        suspendTransaction(ListenUpDatabase(driver)) {
                            driver.execute(null, "INSERT INTO t(v) VALUES ('queued')", 0)
                        }
                    }
                waiting.orHang("reaching the pool")

                val closing = load.scope.async { driver.closeUnderlying(HANG_LIMIT) }
                withTimeout(HANG_LIMIT) { while (driver.isOpen) delay(1.milliseconds) }
                connectionFree.complete(Unit)

                shouldThrow<DatabaseClosedException> { queued.orHang("the queued transaction") }
                closing.orHang("the close") shouldBe true
                load.rows().shouldBeEmpty()
                load.handle.close()
            }
        }

        test("a transaction whose commit failed does not hold up a close") {
            DatabaseUnderLoad().use { load ->
                openAdminConnection(load.handle.dbPath, readOnly = false).use { conn ->
                    conn.execute("CREATE TABLE parent(id TEXT PRIMARY KEY)")
                    conn.execute(
                        "CREATE TABLE child(parent_id TEXT REFERENCES parent(id) DEFERRABLE INITIALLY DEFERRED)",
                    )
                }
                shouldThrowAny {
                    suspendTransaction(load.db) {
                        load.handle.sqlDriver.execute(null, "INSERT INTO child(parent_id) VALUES ('absent')", 0)
                    }
                }

                load.handle.closePool(limit = 1.seconds) shouldBe true
            }
        }

        test("a close never gives up early, however much work it is refusing") {
            DatabaseUnderLoad().use { load ->
                val hammering = atomic(true)
                val workers =
                    List(HAMMERING_WORKERS) {
                        load.scope.async(sqlIoDispatcher) {
                            while (hammering.value) {
                                runCatching { load.handle.sqlDriver.execute(null, "DELETE FROM t WHERE v = 'none'", 0) }
                                    .onFailure { if (it !is DatabaseClosedException) throw it }
                            }
                        }
                    }
                val gaveUp = mutableListOf<Duration>()
                val until = TimeSource.Monotonic.markNow() + 2.seconds
                try {
                    while (until.hasNotPassedNow() && gaveUp.isEmpty()) {
                        val [closed, took] = measureTimedValue { load.handle.closePool(HANG_LIMIT) }
                        if (closed) load.handle.reopenPool() else gaveUp += took
                    }
                } finally {
                    hammering.value = false
                }
                workers.forEach { it.orHang("a worker") }

                gaveUp.shouldBeEmpty()
                load.handle.close()
            }
        }

        test("shutdown waits for a swap that has begun") {
            DatabaseUnderLoad().use { load ->
                load.handle.closePool() shouldBe true

                val closing = load.scope.async { load.handle.close() }
                delay(300.milliseconds)
                closing.isCompleted shouldBe false

                load.handle.reopenPool()
                closing.orHang("the close")
                shouldThrow<DatabaseClosedException> { load.insert("late") }
            }
        }

        test("shutdown does not wait for a swap that was abandoned, and work stays refused") {
            DatabaseUnderLoad().use { load ->
                load.handle.closePool() shouldBe true
                load.handle.abandonSwap()

                shouldThrow<DatabaseClosedException> { load.insert("late") }
                measureTime { load.handle.close() } shouldBeLessThan 2.seconds
            }
        }

        test("a swap still waiting for running work when the server shuts down does not begin") {
            DatabaseUnderLoad().use { load ->
                val held = load.holdWrite()
                val swapping = load.scope.async { load.handle.closePool(HANG_LIMIT) }
                load.awaitRefusing()

                val closing = load.scope.async { load.handle.close() }
                withTimeout(HANG_LIMIT) { while (!load.handle.isPoolClosed()) delay(1.milliseconds) }
                delay(100.milliseconds)
                held.release()

                swapping.orHang("the swap") shouldBe false
                closing.orHang("the close")
            }
        }

        test("a restore whose old driver cannot be closed fails, and the server keeps working") {
            val failing: (SqlDriver) -> SqlDriver = { real ->
                object : SqlDriver by real {
                    override fun close() = error("the driver will not close")
                }
            }
            DatabaseUnderLoad(wrapDriver = failing).use { load ->
                val restore = load.backUp()

                val outcome = restore.run()

                suspendTransaction(load.db) { load.insert("later") }
                load.rows() shouldContainExactly ["later"]
                outcome.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<BackupError.RestoreFailed>()
                load.handle.close()
            }
        }

        test("a follow-up that is cancelled leaves the restore standing, and what was written since") {
            DatabaseUnderLoad().use { load ->
                load.insert("from-backup")
                val writeThenCancel =
                    AfterRestore {
                        load.insert("written-since")
                        throw CancellationException("the follow-up gave up")
                    }
                val restore = load.backUp(afterRestore = [writeThenCancel])

                restore.run().shouldBeInstanceOf<AppResult.Success<RestoreResult>>()

                load.rows() shouldContainExactly ["from-backup", "written-since"]
                load.handle.close()
            }
        }
    })
