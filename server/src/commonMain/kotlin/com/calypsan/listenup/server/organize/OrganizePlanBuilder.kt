package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.server.audio.audioFilePath
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.sqlIoDispatcher
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.io.relativeTo
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.services.readBookPayloads
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private val logger = loggerFor<OrganizePlanBuilder>()

/**
 * Plans the moves the organizer executes, for a whole library ([build]) or one edited book
 * ([buildForBook]): derives each book's canonical path via [OrganizerPathPlanner], and expands a book
 * whose current path differs into a [MovePlanEntry]. The files come from a fresh look at the disk,
 * not from the ones the scanner tracks in the DB, so unmodeled sidecars travel with their book.
 *
 * **Only a book's own files are ever planned**, as [BookOwnership] defines them: a book nested in
 * this one's folder, or sharing it through an overlapping library folder, keeps its files, and a book
 * stored at the library root is never moved at all. And an entry is planned only when it moves
 * something and leaves none of the book's audio behind, because executing it repoints the
 * database at the new folder: every audio file must be moving, or have arrived there in an earlier
 * run that stopped halfway.
 *
 * A book with exactly ONE audio file also has that file renamed to match its folder segment
 * ([AudioFileRename]) — half a job otherwise, and visible to anyone browsing the filesystem.
 * That holds whether the folder is moving or was **already canonical and only the filename
 * lagged** (`Book 1 - The Land Founding/The Land - Founding.m4b`): such a book yields an in-place
 * rename entry rather than being skipped, because a sweep that can never clean up what it left
 * behind leaves the user no remedy but the filesystem. Multi-file books' filenames are left alone.
 *
 * A book that is fully conformant — right folder AND right filename — is excluded, which is what
 * keeps a second sweep at zero moves. A target that is taken gets a ` (2)`, ` (3)`, … suffix on its
 * leaf segment, deterministically because books are processed in `bookId` order. Taken means planned
 * for an earlier book, or occupied by any other book now, even one this plan moves away: that move
 * can fail, and two books' files in one folder cannot be told apart again.
 */
class OrganizePlanBuilder(
    private val sql: ListenUpDatabase,
) {
    /**
     * Plans a full reorganization of [libraryId] under [settings]. Read-only — no filesystem or DB writes.
     *
     * Everything the database has to say is read first, in one transaction, and the plan is made from that
     * once the transaction is over. Looking up a whole library on a network drive can take minutes, and
     * an open transaction would hold up a restore for all of them. The answers are those of one moment,
     * and [MoveManifestExecutor] checks each entry against the database again when its turn comes.
     */
    suspend fun build(
        libraryId: LibraryId,
        settings: OrganizerSettings,
    ): MovePlan {
        val snapshot = suspendTransaction(sql) { readSnapshot(libraryId) }
        if (snapshot.books.isEmpty()) return MovePlan([])
        return withContext(sqlIoDispatcher) {
            val ownership = snapshot.layout.resolved()
            val plannedTargets = mutableSetOf<Path>()
            MovePlan(
                snapshot.books.mapNotNull { book ->
                    val folderRoot = snapshot.folderRoots[book.folderId.value] ?: return@mapNotNull null
                    planBook(
                        book = book,
                        folderRoot = folderRoot,
                        settings = settings,
                        ownership = ownership,
                        recordedPaths = snapshot,
                        plannedTargets = plannedTargets,
                    )?.also { plannedTargets += it.toDir }
                },
            )
        }
    }

    private fun readSnapshot(libraryId: LibraryId): LibrarySnapshot {
        val bookIds =
            sql.booksQueries
                .selectLiveIdsAndPathsForLibrary(libraryId.value)
                .executeAsList()
                .map { it.id }
        val books = sql.readBookPayloads(bookIds).sortedBy { it.id }
        val folderIds = books.map { it.folderId.value }.distinct()
        return LibrarySnapshot(
            books = books,
            folderRoots =
                sql.libraryFoldersQueries
                    .selectByIds(folderIds)
                    .executeAsList()
                    .associate { it.id to it.root_path },
            layout = sql.readRecordedLayout(),
            bookIdsByPath =
                sql.booksQueries
                    .selectNaturalKeysInFolders(folderIds)
                    .executeAsList()
                    .associate { (it.folder_id to it.root_rel_path) to it.id },
        )
    }

    /**
     * True when [payload]'s stored path is already what the rules would produce for it.
     *
     * This is how "conformance is maintained, never imposed" is decided. A book that already sits
     * where the rules say is under the organizer's care, so a later metadata edit may move it to
     * keep it there. A book that does not is somewhere its owner put it, and is left alone —
     * consulting the *pre-edit* payload matters, since after an edit every book looks non-canonical.
     */
    fun isCanonical(
        payload: BookSyncPayload,
        settings: OrganizerSettings,
    ): Boolean = OrganizerPathPlanner.planFor(payload.toOrganizeFacts(), settings) == payload.rootRelPath

    /**
     * Plans a single book's relocation — the metadata-edit hook's replan. Returns null when the
     * book is missing/tombstoned, or there is nothing to do for it. The rules are exactly [build]'s,
     * so the two paths never disagree about what "organized" means. This runs after every edit, so a
     * book that turns out to be conformant costs no look at any other book or at the disk. No
     * transaction is open while it looks at the disk, which it can have to wait for.
     */
    suspend fun buildForBook(
        bookId: BookId,
        settings: OrganizerSettings,
    ): MovePlanEntry? {
        val [book, folderRoot] =
            suspendTransaction<Pair<BookSyncPayload, String>?>(sql) {
                val book = sql.readBookPayloads([bookId.value]).firstOrNull { it.deletedAt == null }
                val folder =
                    book?.let { sql.libraryFoldersQueries.selectById(it.folderId.value).executeAsOneOrNull() }
                if (book == null || folder == null) null else book to folder.root_path
            } ?: return null
        return withContext(sqlIoDispatcher) {
            planBook(
                book = book,
                folderRoot = folderRoot,
                settings = settings,
                ownership = SingleBookOwnership(sql),
                recordedPaths = ::holderOf,
                plannedTargets = [],
            )
        }
    }

    /** [book]'s entry, or null when it is conformant or may not be moved. [plannedTargets] are the folders this plan has already given out. */
    private suspend fun planBook(
        book: BookSyncPayload,
        folderRoot: String,
        settings: OrganizerSettings,
        ownership: BookOwnership,
        recordedPaths: RecordedPaths,
        plannedTargets: Set<Path>,
    ): MovePlanEntry? {
        val canonical = OrganizerPathPlanner.planFor(book.toOrganizeFacts(), settings)
        // The book's own path is always free to it, so a conformant one never collides with itself,
        // and one settled at a numbered path stays there for as long as the plain one is taken.
        val target =
            generateSequence(1) { it + 1 }
                .map { n -> if (n == 1) canonical else withCollisionSuffix(canonical, n) }
                .first { candidate ->
                    val dir = Path(folderRoot, candidate)
                    candidate == book.rootRelPath ||
                        (
                            dir !in plannedTargets &&
                                recordedPaths.holderOf(book.folderId, candidate).let { it == null || it == book.id } &&
                                !ownership.isTakenFrom(book, dir)
                        )
                }
        return if (target == book.rootRelPath) {
            renameInPlace(book, folderRoot, ownership)
        } else {
            relocate(book = book, folderRoot = folderRoot, target = target, ownership = ownership)
                ?.copy(collisionResolved = target != canonical)
        }
    }

    private suspend fun holderOf(
        folderId: FolderId,
        relPath: String,
    ): String? =
        suspendTransaction(sql) {
            sql.booksQueries
                .selectIdByNaturalKey(folder_id = folderId.value, root_rel_path = relPath)
                .executeAsOneOrNull()
        }

    /**
     * The in-place-rename entry for a book already at its canonical folder, or null when its
     * filename is already right, it is multi-file, or it is a loose file with no folder to be named
     * after — the "nothing to do" case that keeps a second sweep at zero moves.
     *
     * [MovePlanEntry.files] carries ONLY the rename. Enumerating the folder here and mapping every
     * file onto itself would hand the broker a set of `MoveFile(x, x)` ops, and a move whose source
     * and destination both exist is exactly the ambiguity it refuses rather than guesses at.
     */
    private suspend fun renameInPlace(
        book: BookSyncPayload,
        folderRoot: String,
        ownership: BookOwnership,
    ): MovePlanEntry? {
        val rename = book.renameFor(book.rootRelPath) ?: return null
        val dir = Path(folderRoot, book.rootRelPath)
        val source = Path(dir, rename.from)
        // Not on disk, or not this book's: the DB must not be renamed to point at nothing.
        if (source !in ownership.filesOf(book, folderRoot)) return null
        return MovePlanEntry(
            bookId = book.id,
            folderId = book.folderId,
            fromDir = dir,
            fromRootRelPath = book.rootRelPath,
            toDir = dir,
            toRootRelPath = book.rootRelPath,
            files = [FileMove(from = source, to = Path(dir, rename.to))],
            collisionResolved = false,
            audioRename = rename,
        )
    }

    /** The entry that moves [book]'s own files to [target], or null when that would move nothing or strand its audio. */
    private suspend fun relocate(
        book: BookSyncPayload,
        folderRoot: String,
        target: String,
        ownership: BookOwnership,
    ): MovePlanEntry? {
        val fromDir = Path(folderRoot, book.rootRelPath)
        val toDir = Path(folderRoot, target)
        val rename = book.renameFor(target)
        val audioMoves =
            book.audioFiles.associateWith { audio ->
                FileMove(
                    from = audioFilePath(folderRoot, book.rootRelPath, audio.filename),
                    to = Path(toDir, rename?.to ?: audio.filename),
                )
            }
        val owned = ownership.filesOf(book, folderRoot, arrivedAt = toDir)
        val stranded =
            audioMoves.entries.firstOrNull { [audio, move] -> move.from !in owned && !move.hasLanded(audio.size) }
        if (owned.isEmpty() || stranded != null) {
            logger.info {
                "organizer leaves book ${book.id} at $fromDir: " +
                    (
                        stranded?.let { "its audio file ${it.key.filename} is not there to move" }
                            ?: "it has no files of its own there"
                    )
            }
            return null
        }
        val targetsByAudioFile = audioMoves.values.associate { it.from to it.to }
        return MovePlanEntry(
            bookId = book.id,
            folderId = book.folderId,
            fromDir = fromDir,
            fromRootRelPath = book.rootRelPath,
            toDir = toDir,
            toRootRelPath = target,
            // `?: file.name` cannot be reached: every file here was found under fromDir.
            files = owned.map { FileMove(it, targetsByAudioFile[it] ?: Path(toDir, it.relativeTo(fromDir) ?: it.name)) },
            collisionResolved = false,
            audioRename = rename,
        )
    }
}

/** Which book's row holds a path, live or tombstoned: the unique natural key counts both. */
private fun interface RecordedPaths {
    /** The id of the book recorded at [relPath] in the library folder [folderId], or null when the path is free. */
    suspend fun holderOf(
        folderId: FolderId,
        relPath: String,
    ): String?
}

/** What the database says about one library, and about every place its plan has to keep clear of, at one moment. */
private class LibrarySnapshot(
    val books: List<BookSyncPayload>,
    val folderRoots: Map<String, String>,
    val layout: RecordedLayout,
    private val bookIdsByPath: Map<Pair<String, String>, String>,
) : RecordedPaths {
    override suspend fun holderOf(
        folderId: FolderId,
        relPath: String,
    ): String? = bookIdsByPath[folderId.value to relPath]
}

/** True when an earlier run already made this move: the source is gone and a file of [size] bytes is at the destination. */
private fun FileMove.hasLanded(size: Long): Boolean =
    !SystemFileSystem.exists(from) &&
        SystemFileSystem.metadataOrNull(to)?.let { it.isRegularFile && it.size == size } == true

/**
 * The rename that aligns a single-file book's audio filename with the folder leaf of [rootRelPath],
 * keeping its extension, or null when there is nothing to do.
 *
 * Null in every case that isn't unambiguously pure gain: a multi-file book (its filenames often
 * encode ordering, and other tools key on them), a filename nested in a sub-folder, or a name that
 * already matches. The one place the single-file naming rule is spelled out, so the move path and
 * the rename-only path cannot drift.
 */
private fun BookSyncPayload.renameFor(rootRelPath: String): AudioFileRename? {
    val current = audioFiles.singleOrNull()?.filename ?: return null
    if ('/' in current) return null
    val extension = current.substringAfterLast('.', missingDelimiterValue = "")
    val leaf = rootRelPath.substringAfterLast('/')
    val renamed = if (extension.isEmpty()) leaf else "$leaf.$extension"
    return if (renamed == current) null else AudioFileRename(from = current, to = renamed)
}

/**
 * Appends a deterministic ` (n)` disambiguation suffix to [relPath]'s leaf segment.
 *
 * Shared with the upload arrival path, which faces the same question from the other direction:
 * the organizer resolves a collision between two books it is moving, an upload resolves one
 * between the book arriving and whatever already occupies its canonical path. One suffix
 * spelling for both, so a library never grows two flavours of "same title, second copy".
 */
internal fun withCollisionSuffix(
    relPath: String,
    n: Int,
): String {
    val idx = relPath.lastIndexOf('/')
    val dirPrefix = if (idx >= 0) relPath.substring(0, idx + 1) else ""
    val leaf = if (idx >= 0) relPath.substring(idx + 1) else relPath
    return "$dirPrefix$leaf ($n)"
}

/** Projects a [BookSyncPayload] down to the facts [OrganizerPathPlanner] needs. */
private fun BookSyncPayload.toOrganizeFacts(): BookOrganizeFacts {
    val primaryAuthor = contributors.firstOrNull { it.role == "author" }?.let { it.creditedAs ?: it.name }
    val primarySeries = series.firstOrNull()
    return BookOrganizeFacts(
        title = title,
        subtitle = subtitle,
        primaryAuthor = primaryAuthor,
        seriesName = primarySeries?.name,
        // Already a number on the payload — the planner owns the folder-segment spelling.
        seriesSequence = primarySeries?.sequence,
        isMultiFile = audioFiles.size > 1,
    )
}
