package com.calypsan.listenup.server.scanner

import com.calypsan.listenup.api.dto.scan.ScanIssueReason
import com.calypsan.listenup.api.dto.scanner.FileType
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.io.fileIoDispatcher
import com.calypsan.listenup.server.io.listDirectory
import com.calypsan.listenup.server.scanner.inference.FileTypeRules
import com.calypsan.listenup.server.scanner.inference.MultiDiscPattern
import com.calypsan.listenup.server.scanner.inference.SkipRules
import com.calypsan.listenup.server.sidecar.SidecarWriter
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** What the scanner may ask about the library's books, which are not its own to read. */
fun interface RecordedBooks {
    /** True when a live book is recorded at [rootRelPath] in the library folder [folderId]. */
    suspend fun isRecordedAt(
        folderId: String,
        rootRelPath: String,
    ): Boolean
}

/**
 * Checks scan issues against the disk as it is now.
 *
 * A scan reports what its walk saw, and the organizer can move a book meanwhile. The folder the server
 * has just emptied is then reported as one with no audio, and nothing would ever scan that path cleanly
 * to clear it. An issue is dropped only on proof that it is over; whenever the disk cannot be read, or a
 * library folder looks unmounted, the issue stands.
 *
 * One instance answers for one pass over the issues: it reads each directory once.
 */
internal class ScanIssueRecheck private constructor(
    private val books: RecordedBooks,
    private val roots: List<Root>,
) {
    private data class Root(
        val folderId: String,
        val path: Path,
    )

    private val listings = mutableMapOf<Path, List<Path>?>()

    /** False when the folder at [relPath] is gone, or was reported for having no audio and that is no longer a problem. */
    suspend fun stillStands(
        relPath: String,
        reason: ScanIssueReason,
    ): Boolean {
        // An absolute path is one the scan could not place under any library folder, so neither can this.
        if (roots.isEmpty() || relPath.startsWith("/")) return true
        return roots.any { root -> standsUnder(root, relPath, reason) }
    }

    private suspend fun standsUnder(
        root: Root,
        relPath: String,
        reason: ScanIssueReason,
    ): Boolean {
        // The mount point of a share that is not mounted is an empty folder: it says nothing about the library.
        if (children(root.path).isNullOrEmpty()) return true
        var place = root.path
        for (segment in relPath.split('/')) {
            val inside = children(place) ?: return true
            place = inside.firstOrNull { it.name == segment } ?: return false
        }
        return reason != ScanIssueReason.NO_RECOGNIZED_AUDIO || stillLacksAudio(root, place, relPath)
    }

    /**
     * True when the folder still holds files of its own and none is audio. A folder left with only the
     * server's own `listenup.json` is not the admin's problem, unless a book is still recorded there: that
     * book has lost its audio.
     */
    private suspend fun stillLacksAudio(
        root: Root,
        folder: Path,
        relPath: String,
    ): Boolean {
        val names = ownFileNames(folder) ?: return true
        return when {
            names.any { FileTypeRules.classify(it) == FileType.AUDIO } -> false
            names.any { it != SidecarWriter.SIDECAR_FILENAME } -> true
            else -> books.isRecordedAt(folderId = root.folderId, rootRelPath = relPath)
        }
    }

    /** The files a scan counts as [folder]'s own, disc folders' included, or null when one cannot be read. */
    private suspend fun ownFileNames(folder: Path): List<String>? {
        val names = mutableListOf<String>()
        for (child in children(folder) ?: return null) {
            when {
                SkipRules.shouldSkipByName(child) -> Unit
                !isDirectory(child) -> names += child.name
                MultiDiscPattern.matches(child.name) -> names += (children(child) ?: return null).map { it.name }
            }
        }
        return names
    }

    private suspend fun isDirectory(path: Path): Boolean =
        withContext(fileIoDispatcher) { SystemFileSystem.metadataOrNull(path)?.isDirectory == true }

    private suspend fun children(directory: Path): List<Path>? =
        listings.getOrPut(directory) {
            withContext(fileIoDispatcher) {
                try {
                    listDirectory(directory)
                } catch (_: IOException) {
                    null
                }
            }
        }

    companion object {
        /** A recheck against every library folder [db] knows. */
        suspend fun of(
            db: ListenUpDatabase,
            books: RecordedBooks,
        ): ScanIssueRecheck {
            val roots =
                suspendTransaction(db) {
                    db.libraryFoldersQueries
                        .selectLiveFolderRoots()
                        .executeAsList()
                        .map { Root(folderId = it.id, path = Path(it.root_path)) }
                }
            return ScanIssueRecheck(books, roots)
        }
    }
}
