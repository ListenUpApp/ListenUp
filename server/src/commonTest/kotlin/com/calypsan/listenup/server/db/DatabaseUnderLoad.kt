package com.calypsan.listenup.server.db

import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.api.dto.backup.BackupEvent
import com.calypsan.listenup.api.dto.backup.RestoreResult
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BackupId
import com.calypsan.listenup.server.backup.AfterRestore
import com.calypsan.listenup.server.backup.BackupArchive
import com.calypsan.listenup.server.backup.BackupPaths
import com.calypsan.listenup.server.backup.MaintenanceState
import com.calypsan.listenup.server.backup.RestoreOrchestrator
import com.calypsan.listenup.server.db.sqldelight.DriverFactory
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.io.deleteRecursively
import com.calypsan.listenup.server.sync.ChangeBus
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

/** Ceiling on every wait in these specs: a hang must fail as the named test, never stall the lane. */
internal val HANG_LIMIT = 20.seconds

/**
 * A real migrated database in its own temp home, holding a one-column table `t`, for closing while
 * work is under way.
 *
 * Everything started through it runs in a detached [scope]: a thread blocked for good in the driver
 * cannot be cancelled, and as a child of the test it would hang the test it is meant to fail.
 * [wrapDriver] lets a test stand between the server and the first real driver.
 */
internal class DatabaseUnderLoad(
    wrapDriver: (SqlDriver) -> SqlDriver = { it },
) : AutoCloseable {
    val home = Path(SystemTemporaryDirectory, "db-under-load-${Random.nextLong().toString(16)}")
    val handle: DatabaseHandle
    val db: ListenUpDatabase
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        SystemFileSystem.createDirectories(home)
        val dbPath = Path(home, "listenup.db").toString()
        val _ = MigrationRunner(dbPath).migrate()
        val driver = SwappableSqlDriver(wrapDriver(DriverFactory().createDriver(dbPath)))
        handle = DatabaseHandle(sqlDriver = driver, dbPath = dbPath)
        db = ListenUpDatabase(handle.sqlDriver)
        openAdminConnection(handle.dbPath, readOnly = false).use { it.execute("CREATE TABLE t(v TEXT)") }
    }

    /** Adds [value] to `t` through the server's own driver. */
    fun insert(value: String) {
        handle.sqlDriver.execute(identifier = null, sql = "INSERT INTO t(v) VALUES ('$value')", parameters = 0)
    }

    /** What the database file holds, read past the server's driver. */
    fun rows(): List<String?> =
        openAdminConnection(handle.dbPath, readOnly = false).use { conn ->
            conn.query("SELECT v FROM t ORDER BY v") { it.getString("v") }
        }

    /** A transaction that has written `held-1` and holds its connection until [HeldWrite.release]; [beforeCommit] runs last in it. */
    suspend fun holdWrite(beforeCommit: () -> Unit = {}): HeldWrite {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val result =
            scope.async {
                suspendTransaction(db) {
                    insert("held-1")
                    started.complete(Unit)
                    runBlocking { release.await() }
                    insert("held-2")
                    beforeCommit()
                    "saved"
                }
            }
        started.orHang("starting the held write")
        return HeldWrite(result = result, gate = release)
    }

    /** Waits until a close under way has stopped taking new work. */
    suspend fun awaitRefusing() {
        withTimeoutOrNull(HANG_LIMIT) { while (handle.sqlDriver.isOpen) delay(1.milliseconds) }
            ?: throw AssertionError("the close never stopped taking new work")
    }

    /** Takes a backup of the database as it stands, and returns what restores it. */
    suspend fun backUp(
        eventBus: MutableSharedFlow<BackupEvent> = MutableSharedFlow(extraBufferCapacity = 64),
        afterRestore: List<AfterRestore> = [],
    ): Restore {
        val paths = BackupPaths(home)
        val archive =
            BackupArchive(
                paths = paths,
                dbHandle = handle,
                serverId = { "srv-test" },
                appVersion = "0.0.0-test",
                schemaVersion = { "1" },
                counts = { 0 to 0 },
            )
        val _ = archive.create("backup", includeImages = false, onEvent = {})
        val orchestrator =
            RestoreOrchestrator(
                paths = paths,
                archive = archive,
                dbHandle = handle,
                maintenance = MaintenanceState(),
                eventBus = eventBus,
                changeBus = ChangeBus(),
                afterRestore = afterRestore,
            )
        return Restore { orchestrator.restore(BackupId("backup")) }
    }

    override fun close() {
        deleteRecursively(home)
    }
}

/** Restores the backup [DatabaseUnderLoad.backUp] took. */
internal fun interface Restore {
    suspend fun run(): AppResult<RestoreResult>
}

/** Awaits work that must end on its own, failing by [name] after [HANG_LIMIT] when it hangs. */
internal suspend fun <T> Deferred<T>.orHang(name: String): T {
    withTimeoutOrNull(HANG_LIMIT) { join() } ?: throw AssertionError("$name hung for $HANG_LIMIT")
    return await()
}

/** A transaction in progress: [release] lets it finish, [result] is what its caller was told. */
internal class HeldWrite(
    val result: Deferred<String>,
    private val gate: CompletableDeferred<Unit>,
) {
    fun release() {
        gate.complete(Unit)
    }
}
