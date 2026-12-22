package com.calypsan.listenup.server.services

import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.librarywrite.resolvedForContainment
import kotlinx.io.files.Path

/** A live book and the [path] its row says it occupies: its folder, or its one file when it is loose in the library root. */
internal data class LiveBookPlace(
    val bookId: String,
    val title: String,
    val rootRelPath: String,
    val path: Path,
)

/**
 * Where every live book on the server says it is, across **all** libraries and library folders.
 *
 * Anything that moves or removes files by folder has to ask this first, and has to compare the
 * answers as [resolved][resolvedForContainment] absolute paths rather than as stored
 * `(folder, relative path)` pairs: a book can be nested in another book's folder, two library folders
 * can overlap on disk, and a link can put two books in one place, all without their stored paths ever
 * looking alike.
 */
internal suspend fun ListenUpDatabase.liveBookPlaces(): List<LiveBookPlace> =
    suspendTransaction(this) { readLiveBookPlaces() }

/** [liveBookPlaces], for a caller already inside a transaction. */
internal fun ListenUpDatabase.readLiveBookPlaces(): List<LiveBookPlace> {
    val rootsByFolderId =
        libraryFoldersQueries.selectLiveFolderRoots().executeAsList().associate { it.id to it.root_path }
    return booksQueries.selectLiveIdsTitlesAndPaths().executeAsList().mapNotNull { book ->
        rootsByFolderId[book.folder_id]?.let { root ->
            LiveBookPlace(
                bookId = book.id,
                title = book.title,
                rootRelPath = book.root_rel_path,
                path = Path(root, book.root_rel_path),
            )
        }
    }
}
