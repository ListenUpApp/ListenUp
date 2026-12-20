package com.calypsan.listenup.server.backup

/**
 * Work that must follow a successful live restore. [RestoreOrchestrator] runs every one once the restored
 * database is migrated and open again, still inside the maintenance window, so it finishes before any
 * request reaches the restored data. Start-up work that reads or repairs the database once per boot, and
 * state held in memory over it, is not redone by a restore otherwise: the server keeps running. A failure is
 * logged and does not undo the restore.
 */
fun interface AfterRestore {
    /** Brings this component in line with the restored database. */
    suspend fun afterRestore()
}
