package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.error.LibraryWriteError
import com.calypsan.listenup.api.error.surfacedLogLine
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.server.io.isUnder
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.WriteManifest
import com.calypsan.listenup.server.librarywrite.WriteOp
import com.calypsan.listenup.server.librarywrite.ancestorPruneOps
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.LibraryLayoutLock
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private val logger = loggerFor<MoveManifestExecutor>()

/**
 * Executes one [MovePlanEntry], whose files are the book's own (see [BookOwnership]) and are checked
 * once more to still be before anything moves: moves every file in [MovePlanEntry.files] via
 * [LibraryWriteBroker] (journaled, watcher-suppressed, crash-resumable), deletes the now-empty
 * source folder and every ancestor the move left empty below the library folder root
 * ([ancestorPruneOps], shared with Delete Book), and — only once the broker reports the manifest fully applied — rewrites the
 * book's `root_rel_path` — and, for a single-file book the plan renamed, its
 * `book_audio_files.filename` — in a single narrow DB transaction
 * ([BookRepository.moveRootRelPath]).
 *
 * The scanner's disk-diff is never involved: because the DB write happens in the same logical
 * step as the disk move (not via a rescan), the book's identity — positions, collections,
 * provenance — is untouched by design (spec §5). [execute] is safe to call again on the same
 * [MovePlanEntry] after a prior failure: every [WriteOp] the manifest is built from is
 * individually idempotent to re-apply (see their KDoc on [WriteOp]), so a retry naturally skips
 * whatever already landed and finishes the rest. The manifest's `opId` is deterministic per book
 * (not re-minted per call), so a retry reuses — rather than orphans — the previous attempt's
 * journal entry.
 *
 * Crash window: if the process dies between the broker reporting success and the DB write
 * landing, the files are already at their new location but `books.root_rel_path` still points at
 * the old one. This window is narrow (a fraction of a single transaction) and **self-heals at the
 * next scan via the Differ inode fallback**: a same-filesystem move preserves inode, so when the
 * scanner's path match misses, the `(folder_id, inode)` lookup — the existing moved-book
 * detection in `BookRepository.resolveOrInsert` — re-links the book to its new path under its
 * original id, no operator intervention required.
 *
 * Scans: the file move and the path rewrite run under [layoutLock], the lock a scan's persist also
 * holds. A scan that walked the book at its old folder therefore persists either wholly before the
 * move or wholly after it, and in the second case finds the book's audio at its new path and leaves
 * it alone instead of tombstoning it (see [LibraryLayoutLock]).
 */
class MoveManifestExecutor(
    private val broker: LibraryWriteBroker,
    private val bookRepository: BookRepository,
    private val layoutLock: LibraryLayoutLock,
) {
    /** Moves [entry]'s files on disk, then rewrites the book's stored path. See the class KDoc for the ordering guarantee. */
    suspend fun execute(entry: MovePlanEntry): AppResult<Unit> =
        layoutLock.withLock {
            refuseIfNowAnotherBooks(entry)?.let { return@withLock it }
            val moveResult = broker.executeManifest(manifestFor(entry))
            if (moveResult is AppResult.Failure) {
                if (!entry.files.all { it.hasArrived() }) return@withLock moveResult
                // Only the tidying of the old folder is left undone, and the database has to say where
                // the files are.
                logger.warn {
                    "moved book ${entry.bookId}, but not every old folder went: ${moveResult.error.surfacedLogLine()}"
                }
            }

            bookRepository.moveRootRelPath(
                BookId(entry.bookId),
                entry.toRootRelPath,
                renamedAudioFilename = entry.audioRename?.to,
            )
        }

    /**
     * The refusal of an [entry] that would take a file which has become another book's since the
     * plan was made, or null. A pass over a large library runs for a long time after it was planned,
     * and a scan may catalogue a new book inside a waiting one's folder meanwhile. The layout lock is
     * held, so no scan can do that between this check and the move.
     */
    private suspend fun refuseIfNowAnotherBooks(entry: MovePlanEntry): AppResult.Failure? {
        val nestedBooks =
            bookRepository
                .livePathsBeneath(BookId(entry.bookId), entry.fromRootRelPath)
                .map { Path(entry.fromDir, it.removePrefix("${entry.fromRootRelPath}/")) }
        val taken = entry.files.firstOrNull { move -> nestedBooks.any { move.from.isUnder(it) } } ?: return null
        return AppResult.Failure(
            LibraryWriteError
                .Unavailable(debugInfo = "${taken.from} belongs to another book since this move was planned"),
        )
    }

    private fun manifestFor(entry: MovePlanEntry): WriteManifest =
        WriteManifest(
            opId = "organize-owned-files-${entry.bookId}",
            ops =
                buildList {
                    add(WriteOp.EnsureDir(entry.toDir))
                    entry.files.forEach { add(WriteOp.MoveFile(it.from, it.to)) }
                    add(WriteOp.DeleteDirIfEmpty(entry.fromDir))
                    // The folders above it too: a moved-out book was often the last occupant of its
                    // series and author folders, and leaving them standing strands empty husks
                    // that describe nothing. Bounded at the library folder root.
                    addAll(ancestorPruneOps(entry.fromDir, entry.fromRootRelPath))
                },
            // Only a crash is resumed at boot. A failure is reported, and the next run plans the rest
            // from what is on disk then; replaying this list later could find other files at its paths.
            resumeAfterReportedFailure = false,
        )
}

/** True when nothing is left at the source and the file is at its destination. */
private fun FileMove.hasArrived(): Boolean = !SystemFileSystem.exists(from) && SystemFileSystem.exists(to)
