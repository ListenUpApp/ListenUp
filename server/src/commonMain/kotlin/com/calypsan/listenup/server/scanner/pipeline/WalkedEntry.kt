package com.calypsan.listenup.server.scanner.pipeline

import com.calypsan.listenup.server.io.FileAttributes
import com.calypsan.listenup.server.io.isSymlink
import com.calypsan.listenup.server.io.statFile
import com.calypsan.listenup.server.librarywrite.isRegularFileInsideAnyRoot
import com.calypsan.listenup.server.scanner.inference.SkipRules
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** The recovery folder ext-family filesystems create at their root; usually unreadable to the server. */
private const val LOST_AND_FOUND = "lost+found"

/** What a scan makes of one entry of a library directory. */
internal sealed interface WalkedEntry {
    /** A directory to descend into. */
    data object Folder : WalkedEntry

    /** A file the scan takes. */
    data class File(
        val attributes: FileAttributes,
    ) : WalkedEntry

    /** A file the scan would take, but cannot stat. */
    data object Unreadable : WalkedEntry

    /** An entry the scan leaves alone. [why] is null for what nobody expects it to take. */
    data class Skipped(
        val why: String?,
    ) : WalkedEntry
}

/**
 * Decides what a scan makes of [entry]. The one place that says so, for the [Walker] and for whoever has to
 * judge a folder the way the walk did. [containmentRoots] are the library's folder roots.
 */
internal fun walkedEntry(
    entry: Path,
    containmentRoots: List<Path>,
    skipByName: (Path) -> Boolean = SkipRules::shouldSkipByName,
): WalkedEntry {
    // Root level only: that is where a filesystem creates its recovery folder, and it is never a book.
    val isRecoveryFolder =
        entry.name == LOST_AND_FOUND && containmentRoots.any { it.toString() == entry.parent?.toString() }
    if (isRecoveryFolder || skipByName(entry)) return WalkedEntry.Skipped(why = null)
    // The isSymlink probe precedes every other test: metadataOrNull follows links, so a
    // linked directory would otherwise look recursable and a linked file would look plain.
    if (isSymlink(entry)) {
        return if (isRegularFileInsideAnyRoot(entry, containmentRoots)) {
            fileEntry(entry)
        } else {
            WalkedEntry.Skipped(why = "is a link that does not lead to a file inside the library")
        }
    }
    val metadata = SystemFileSystem.metadataOrNull(entry)
    return when {
        metadata?.isDirectory == true -> WalkedEntry.Folder
        metadata?.isRegularFile == true -> fileEntry(entry)
        else -> WalkedEntry.Skipped(why = "is not a regular file")
    }
}

private fun fileEntry(file: Path): WalkedEntry = statFile(file)?.let { WalkedEntry.File(it) } ?: WalkedEntry.Unreadable
