package com.calypsan.listenup.server.backup

import com.calypsan.listenup.api.dto.backup.BackupEvent
import com.calypsan.listenup.api.dto.backup.RestoreResult
import com.calypsan.listenup.api.error.BackupError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.SyncControl
import com.calypsan.listenup.core.BackupId
import com.calypsan.listenup.server.db.DatabaseHandle
import com.calypsan.listenup.server.io.copyDirectoryRecursively
import com.calypsan.listenup.server.io.deleteRecursively
import com.calypsan.listenup.server.io.fileIoDispatcher
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.media.ManagedImageDirs
import com.calypsan.listenup.server.sync.ChangeBus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private val logger = loggerFor<RestoreOrchestrator>()

private const val ROLLBACK_DB_NAME = "listenup.db"

/** Shown to the admin, after "the old database was put back:". */
private const val BUSY_REASON = "the server was still saving other changes. Try again in a moment."

/**
 * Orchestrates a live in-process restore: validate → drain → extract → copy image dirs aside → close
 * pool → safety-copy the db (nothing can write now) → swap db file in place → migrate → reopen pool →
 * [afterRestore] steps → done. If running work does not leave the database in time, the restore fails
 * with nothing changed. On any failure in the swap/migrate window, rolls back to the safety copy
 * and reopens the pool on the original db. A failure before the pool closes (e.g. extraction) touches
 * nothing.
 *
 * The [maintenance] gate is single-flight: only one restore can run at a time.
 * The [DatabaseHandle.sqlDriver] object identity is preserved across the swap so repositories
 * that captured it at construction keep working after the restore.
 */
class RestoreOrchestrator(
    private val paths: BackupPaths,
    private val archive: BackupArchive,
    private val dbHandle: DatabaseHandle,
    private val maintenance: MaintenanceState,
    private val eventBus: MutableSharedFlow<BackupEvent>,
    private val changeBus: ChangeBus,
    private val afterRestore: List<AfterRestore> = [],
) {
    suspend fun restore(id: BackupId): AppResult<RestoreResult> =
        withContext(fileIoDispatcher) {
            val archivePath = paths.archiveFor(id.value)
            if (!SystemFileSystem.exists(archivePath)) {
                return@withContext AppResult.Failure(BackupError.BackupNotFound())
            }

            // 1. Validate (touches nothing)
            eventBus.tryEmit(BackupEvent.Validating)
            val manifest =
                try {
                    archive.validate(archivePath)
                } catch (e: BackupArchive.CorruptArchiveException) {
                    return@withContext AppResult.Failure(BackupError.CorruptArchive(debugInfo = e.message))
                }

            val currentSchema = dbHandle.currentSchemaVersion() ?: "0"
            val backupSchema = manifest.schemaVersion.toIntOrNull() ?: 0
            val currentSchemaInt = currentSchema.toIntOrNull() ?: 0
            if (backupSchema > currentSchemaInt) {
                return@withContext AppResult.Failure(BackupError.IncompatibleSchema())
            }

            // 2. Single-flight gate
            if (!maintenance.enter()) {
                return@withContext AppResult.Failure(BackupError.RestoreInProgress())
            }

            try {
                eventBus.tryEmit(BackupEvent.Draining)
                if (!maintenance.drain()) {
                    logger.warn {
                        "restore: requests still in flight after drain timeout; they fail once the database closes"
                    }
                }

                // 3. Extract snapshot to staging (slow; the database is untouched and still serving)
                extractToStaging(archivePath)?.let { return@withContext AppResult.Failure(it) }

                // 4. Image directories aside — only when this restore replaces them; a database-only restore
                // leaves them in place, so there is nothing to roll back. A stale database copy from an earlier
                // attempt must not survive into this one, or rollback could swap it in.
                SystemFileSystem.createDirectories(paths.rollbackDir)
                val rollbackDb = Path(paths.rollbackDir, ROLLBACK_DB_NAME)
                SystemFileSystem.delete(rollbackDb, mustExist = false)
                SystemFileSystem.delete(partialOf(rollbackDb), mustExist = false)
                val asideDirs =
                    if (manifest.includesImages) {
                        ManagedImageDirs.ALL.mapNotNull { name ->
                            copyDirAside(paths.imageDir(name), Path(paths.rollbackDir, name))
                                ?.let { aside -> aside to paths.imageDir(name) }
                        }
                    } else {
                        []
                    }

                // 5. Swap — NonCancellable so a cancellation mid-swap cannot leave the
                // pool closed forever. Once closePool() is called the swap MUST run to a
                // consistent end (pool reopened on either success or rollback path) before
                // cancellation can propagate.
                withContext(NonCancellable) {
                    eventBus.tryEmit(BackupEvent.Swapping)
                    val migratedTo =
                        try {
                            if (!dbHandle.closePool()) return@withContext abandonBusy()
                            swapInBackup(manifest, rollbackDb)
                        } catch (e: Exception) {
                            // Inside NonCancellable there is no cooperative cancellation to preserve;
                            // any throwable (incl. an explicit CancellationException) must trigger
                            // rollback so the pool is always reopened.
                            return@withContext rolledBack(e, rollbackDb, asideDirs)
                        }

                    // The restored database is open and taking writes. Nothing from here on may roll back:
                    // that would swap the file from under them.
                    finishRestore(manifest)
                    AppResult.Success(
                        RestoreResult(
                            restoredFrom = id,
                            includedImages = manifest.includesImages,
                            schemaMigratedFrom = manifest.schemaVersion,
                            schemaMigratedTo = migratedTo,
                        ),
                    )
                }
            } finally {
                maintenance.exit()
            }
        }

    /**
     * Puts the staged backup in place of the closed live database, keeping a safety copy at [rollbackDb], and
     * reopens the pool on it as its last step. Returns the schema version the backup was migrated to.
     */
    private fun swapInBackup(
        manifest: BackupManifest,
        rollbackDb: Path,
    ): String {
        // Read once nothing can write: a client may have seen any revision committed before.
        val revisionBeforeRestore = dbHandle.revisionCounter()
        // Safety copy of the database as it stands now that the driver refuses work. Written
        // to a .partial name and renamed only when complete, so rollback never sees half a copy.
        dbHandle.vacuumInto(partialOf(rollbackDb).toString())
        swapFile(partialOf(rollbackDb), rollbackDb)

        swapFile(Path(paths.stagingDir, "listenup.db"), paths.dbFile)
        deleteDbSidecars()
        swapStagedImages(manifest)

        // 6. migrate the swapped-in db forward to the current schema while the pool is
        // still closed (the migration runs on its own admin connection), so no request or
        // worker ever queries an old-schema file with today's SQL.
        eventBus.tryEmit(BackupEvent.Migrating)
        val migratedTo = dbHandle.migrate() ?: manifest.schemaVersion
        dbHandle.restampRevisionsAbove(revisionBeforeRestore ?: 0L)
        dbHandle.reopenPool()
        return migratedTo
    }

    private fun partialOf(rollbackDb: Path) = Path("$rollbackDb.partial")

    /** Follows a completed swap: the [afterRestore] steps, telling every client, and clearing the working files. */
    private suspend fun finishRestore(manifest: BackupManifest) {
        runAfterRestore()

        eventBus.tryEmit(BackupEvent.RestoreComplete(manifest.includesImages))

        // Every restored row now sorts above anything a client has seen, so catch-up takes
        // it. Rows a client holds that the backup never had are found only by a digest
        // reconcile: broadcast the accelerator so every connected client re-derives,
        // exactly like ImportApplier's bulk path.
        changeBus.broadcastControl(SyncControl.LibraryDataChanged)

        discardWorkingDirs()
    }

    /** Undoes a swap that failed with [cause] and reports the restore as failed, the previous data back in place. */
    private fun rolledBack(
        cause: Exception,
        rollbackDb: Path,
        asideDirs: List<Pair<Path, Path>>,
    ): AppResult.Failure {
        logger.error(cause) { "restore swap/migrate failed — rolling back to safety copy" }
        rollback(rollbackDb = rollbackDb, asideDirs = asideDirs)
        deleteRecursively(paths.stagingDir)
        eventBus.tryEmit(BackupEvent.RolledBack(cause.message ?: "restore failed"))
        return AppResult.Failure(BackupError.RestoreFailed(rolledBack = true, debugInfo = cause.message))
    }

    /**
     * Runs each [AfterRestore] in turn over the restored database. One that fails is logged and skipped: the
     * restore itself succeeded, and rolling it back would not repair the follow-up. It runs under
     * [NonCancellable], so a cancellation is the step's own (a timeout, say) and counts as its failure.
     */
    private suspend fun runAfterRestore() {
        for (step in afterRestore) {
            @Suppress("SuspendFunSwallowedCancellation") // Deliberate: see above.
            try {
                step.afterRestore()
            } catch (e: Exception) {
                logger.error(e) { "restore follow-up ${step::class.simpleName.orEmpty()} failed — the restore stands" }
            }
        }
    }

    /** Ends a restore that could not get the database to itself. It is open again on the file it never left. */
    private fun abandonBusy(): AppResult.Failure {
        logger.warn { "restore: abandoned, the database is still busy; nothing was changed" }
        discardWorkingDirs()
        eventBus.tryEmit(BackupEvent.RolledBack(BUSY_REASON))
        return AppResult.Failure(BackupError.RestoreFailed(rolledBack = true, debugInfo = BUSY_REASON))
    }

    /**
     * Deletes the safety copy and the staging area. A failure is only logged: the live database is open
     * again by now, and rolling back would swap the file away from under whatever has been written since.
     */
    private fun discardWorkingDirs() {
        [paths.rollbackDir, paths.stagingDir].forEach { dir ->
            runCatching { deleteRecursively(dir) }
                .onFailure { logger.warn(it) { "restore: could not delete $dir" } }
        }
    }

    /**
     * Extracts [archivePath] into a fresh staging directory. A corrupt archive returns
     * [BackupError.CorruptArchive]; any other failure (I/O, cancellation) propagates. Either way a failed
     * extraction leaves no staging directory behind.
     */
    private fun extractToStaging(archivePath: Path): BackupError.CorruptArchive? {
        if (SystemFileSystem.exists(paths.stagingDir)) deleteRecursively(paths.stagingDir)
        SystemFileSystem.createDirectories(paths.stagingDir)
        return try {
            val _ = archive.extractTo(archivePath, paths.stagingDir)
            null
        } catch (e: BackupArchive.CorruptArchiveException) {
            deleteRecursively(paths.stagingDir)
            BackupError.CorruptArchive(debugInfo = e.message)
        } catch (e: Throwable) {
            deleteRecursively(paths.stagingDir)
            throw e
        }
    }

    /**
     * Copies [src] directory aside to [dest]. Returns [dest] (or null if [src] doesn't exist —
     * nothing to copy).
     */
    private fun copyDirAside(
        src: Path,
        dest: Path,
    ): Path? {
        if (!SystemFileSystem.exists(src)) return null
        copyDirectoryRecursively(src, dest)
        return dest
    }

    /** Moves [src] to [dest], replacing any existing file at [dest] (same-filesystem atomic rename). */
    private fun swapFile(
        src: Path,
        dest: Path,
    ) {
        SystemFileSystem.atomicMove(src, dest)
    }

    /** Moves the backup's image directories into place, when it carries any. */
    private fun swapStagedImages(manifest: BackupManifest) {
        if (!manifest.includesImages) return
        ManagedImageDirs.ALL.forEach { swapDir(Path(paths.stagingDir, it), paths.imageDir(it)) }
    }

    /**
     * Replaces [dest] directory with [src]: deletes [dest] if it exists, then moves [src] in place.
     * Gracefully handles a missing [src] (nothing staged → nothing to swap).
     */
    private fun swapDir(
        src: Path,
        dest: Path,
    ) {
        if (!SystemFileSystem.exists(src)) return
        if (SystemFileSystem.exists(dest)) deleteRecursively(dest)
        SystemFileSystem.atomicMove(src, dest)
    }

    /** Deletes the SQLite `-wal` / `-shm` sidecar files next to the live db, if present. */
    private fun deleteDbSidecars() {
        val parent = paths.dbFile.parent ?: return
        val name = paths.dbFile.name
        SystemFileSystem.delete(Path(parent, "$name-wal"), mustExist = false)
        SystemFileSystem.delete(Path(parent, "$name-shm"), mustExist = false)
    }

    /**
     * Rolls back to the safety copy after a failed swap/migrate.
     *
     * The pool is already hard-closed by [restore] before the swap begins. This function swaps
     * the safety copy back in place and then reopens the pool in a [finally] block so the server
     * is never left with a closed pool regardless of whether the file swap itself succeeds.
     * [asideDirs] pairs each directory that was copied aside with the live directory it restores.
     */
    private fun rollback(
        rollbackDb: Path,
        asideDirs: List<Pair<Path, Path>>,
    ) {
        try {
            if (SystemFileSystem.exists(rollbackDb)) {
                swapFile(rollbackDb, paths.dbFile)
                deleteDbSidecars()
            }
            for ([aside, live] in asideDirs) {
                if (SystemFileSystem.exists(aside)) swapDir(aside, live)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "rollback failed — server may be in an inconsistent state" }
        } finally {
            // Always reopen so the server isn't left with a closed pool.
            try {
                dbHandle.reopenPool()
            } catch (e: Exception) {
                logger.error(e) { "failed to reopen pool after rollback — server may be unavailable" }
                dbHandle.abandonSwap()
            }
        }
    }
}
