package com.calypsan.listenup.server.services

import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.scanner.RecordedBooks

/** Answers the scanner's [RecordedBooks] from the live rows of the books table. */
class SqlRecordedBooks(
    private val sql: ListenUpDatabase,
) : RecordedBooks {
    override suspend fun isRecordedAt(
        folderId: String,
        rootRelPath: String,
    ): Boolean =
        suspendTransaction(sql) {
            sql.booksQueries
                .selectLiveIdByPath(folder_id = folderId, root_rel_path = rootRelPath)
                .executeAsOneOrNull() != null
        }
}
