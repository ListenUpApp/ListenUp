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
import com.calypsan.listenup.server.sidecar.SidecarWriter
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private val logger = loggerFor<MoveManifestExecutor>()

/**
 * Executes one [MovePlanEntry]: moves its files, tidies the folders they came from, and then rewrites
 * the book's `root_rel_path` — and, for a single-file book the plan renamed, its
 * `book_audio_files.filename` — in a single narrow DB transaction ([BookRepository.moveRootRelPath]).
 *
 * **Only the book's own files move.** The plan lists nothing else ([BookOwnership] has the rule), and
 * because a plan can wait a long time for its turn, the move is checked once more against the database as
 * it is now. Every folder the move needs is an explicit step too, created parents first; the
 * broker makes none of its own accord. Folders at the source go only when the move emptied them:
 * those the files were in, the book's own, and every ancestor below the library folder root
 * ([ancestorPruneOps], shared with Delete Book).
 *
 * All of it goes through [LibraryWriteBroker] (journaled, watcher-suppressed) as one manifest. The
 * scanner's disk-diff is never involved: because the DB write happens in the same logical step as the
 * disk move (not via a rescan), the book's identity — positions, collections, provenance — is
 * untouched by design.
 *
 * **A move that can be seen to fail never starts.** With anything already in the way of any file, or a
 * database that no longer agrees with the plan, the whole move is refused, and disk and database stay as
 * they were.
 *
 * **When a move fails halfway** for a cause nothing showed beforehand, the files that arrived stay
 * where they are, the database keeps the old path, and the failure is returned. The next plan for the
 * book moves the rest and then rewrites the path. Executing the same entry again does too: every
 * [WriteOp] is idempotent to re-apply. When all the files arrived and only tidying failed, the path is
 * rewritten all the same.
 *
 * **When the process dies during a move**, the broker finishes the manifest at the next boot, but the
 * database still has the old path. The next scan relinks the book under its original id by inode, which
 * a same-filesystem move preserves. It cannot where the filesystem has no stable inodes, or where the
 * old folder still stands because another book lives in it: there the book is catalogued as a new one.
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
    /** Moves [planned]'s files on disk, then rewrites the book's stored path. See the class KDoc for the ordering guarantee. */
    suspend fun execute(planned: MovePlanEntry): AppResult<Unit> =
        layoutLock.withLock {
            val entry = planned.withLateSidecar()
            refuseIfTheDatabaseDisagrees(entry)?.let { return@withLock it }
            refuseIfSomethingIsInTheWay(entry)?.let { return@withLock it }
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
     * The refusal of an [entry] the database no longer agrees with, or null. A pass over a large library
     * runs for a long time after it was planned. Meanwhile an edit can move a waiting book, a scan can
     * catalogue a new one inside its folder, and a restore can replace every row. The layout lock is
     * held, so no scan or other move can do that between this check and the move.
     */
    private suspend fun refuseIfTheDatabaseDisagrees(entry: MovePlanEntry): AppResult.Failure? {
        val bookId = BookId(entry.bookId)
        val standing = bookRepository.moveStanding(bookId, entry.fromRootRelPath, entry.toRootRelPath)
        val reason =
            when {
                standing == null -> {
                    "book ${entry.bookId} is no longer in the library"
                }

                standing.folderId != entry.folderId || standing.rootRelPath != entry.fromRootRelPath -> {
                    "book ${entry.bookId} is no longer stored at ${entry.fromDir}"
                }

                standing.targetHolder != null && standing.targetHolder != bookId -> {
                    "${entry.toDir} is held by book ${standing.targetHolder.value}"
                }

                else -> {
                    val nestedBooks =
                        standing.nestedPaths.map { Path(entry.fromDir, it.removePrefix("${entry.fromRootRelPath}/")) }
                    val taken =
                        entry.files.firstOrNull { move -> nestedBooks.any { move.from.isUnder(it) } } ?: return null
                    "${taken.from} belongs to another book"
                }
            }
        return AppResult.Failure(
            LibraryWriteError.Unavailable(debugInfo = "the library changed since this move was planned: $reason"),
        )
    }

    /**
     * The refusal of an [entry] when a file it would move has something at its destination already, or
     * shares that destination with another of its files, or null. The broker would refuse such a move
     * too, but only at that file's turn, with the files before it moved and the book in two places.
     */
    private fun refuseIfSomethingIsInTheWay(entry: MovePlanEntry): AppResult.Failure? {
        val blocked = entry.files.firstOrNull { SystemFileSystem.exists(it.from) && SystemFileSystem.exists(it.to) }
        val shared =
            entry.files
                .groupBy { it.to }
                .values
                .firstOrNull { it.size > 1 }
        val reason =
            when {
                blocked != null -> "ambiguous move: both ${blocked.from} and ${blocked.to} exist"
                shared != null -> "ambiguous move: ${shared.map { it.from }} would all become ${shared.first().to}"
                else -> return null
            }
        return AppResult.Failure(LibraryWriteError.Unavailable(debugInfo = reason))
    }

    private fun manifestFor(entry: MovePlanEntry): WriteManifest =
        WriteManifest(
            opId = "organize-owned-files-${entry.bookId}",
            ops =
                buildList {
                    foldersHolding(entry.files.map { it.to }, entry.toDir).forEach { add(WriteOp.EnsureDir(it)) }
                    entry.files.forEach { add(WriteOp.MoveFile(it.from, it.to)) }
                    foldersHolding(entry.files.map { it.from }, entry.fromDir)
                        .asReversed()
                        .forEach { add(WriteOp.DeleteDirIfEmpty(it)) }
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

/**
 * This entry, with the book's `listenup.json` added if it was written after the plan was made. A plan can
 * wait its turn longer than that write does. Left out, the file would keep the old folder standing with
 * nothing else in it, and the book would arrive without it.
 */
private fun MovePlanEntry.withLateSidecar(): MovePlanEntry {
    val sidecar =
        FileMove(from = Path(fromDir, SidecarWriter.SIDECAR_FILENAME), to = Path(toDir, SidecarWriter.SIDECAR_FILENAME))
    val isLate =
        isRelocation &&
            files.none { it.from == sidecar.from } &&
            SystemFileSystem.exists(sidecar.from) &&
            !SystemFileSystem.exists(sidecar.to)
    return if (isLate) copy(files = files + sidecar) else this
}

/** True when nothing is left at the source and the file is at its destination. */
private fun FileMove.hasArrived(): Boolean = !SystemFileSystem.exists(from) && SystemFileSystem.exists(to)

/**
 * Every folder from [base] down that [files] sit in, parents before the folders inside them. Empty
 * when [base] is itself the one file, as it is for a book loose in the library root.
 */
private fun foldersHolding(
    files: List<Path>,
    base: Path,
): List<Path> =
    files
        .flatMap { file -> generateSequence(file.parent) { it.parent }.takeWhile { it.isUnder(base) } }
        .distinct()
        .sortedBy { it.toString().length }
