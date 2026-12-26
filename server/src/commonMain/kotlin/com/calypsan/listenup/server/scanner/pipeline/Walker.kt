package com.calypsan.listenup.server.scanner.pipeline

import com.calypsan.listenup.api.dto.scanner.FileEntry
import com.calypsan.listenup.server.io.FileAttributes
import com.calypsan.listenup.server.io.fileIoDispatcher
import com.calypsan.listenup.server.io.listDirectory
import com.calypsan.listenup.server.io.relativeTo
import com.calypsan.listenup.server.scanner.inference.FileTypeRules
import com.calypsan.listenup.server.scanner.inference.SkipRules
import com.calypsan.listenup.server.logging.loggerFor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private val logger = loggerFor<Walker>()

/**
 * Stage 1 of the scanner pipeline: enumerates every file beneath a library
 * root and emits one [FileEntry] per file the [SkipRules] don't filter out.
 *
 * Implementation notes:
 *  - Built on a recursive [listDirectory] descent (kotlinx-io paths), so the
 *    same code compiles for the JVM server and the Kotlin/Native server. The
 *    descent prunes `@eaDir` directories and `.ignore`-flagged subtrees the
 *    moment [SkipRules] rejects them, never recursing beneath.
 *  - Children are visited in name-sorted order, so a scan is deterministic.
 *    Consumers are order-independent, but a stable order keeps logs and tests
 *    reproducible.
 *  - [walkedEntry] decides what each entry is.
 *  - Links are never descended, so cycles can't crash the walk. A link to a file is emitted
 *    only when it resolves to a regular file inside one of the `containmentRoots` (the
 *    library's folder roots); a link that leaves them, dangles, loops or points at a directory
 *    is skipped with a warning. Devices, FIFOs and sockets are never emitted — opening a FIFO
 *    blocks forever and would hold the library's scan lock.
 *  - `size`/`mtimeMs` come from a stat. `inode` is the file's inode on the native server;
 *    on the JVM it is null on filesystems without stable file keys (Windows default, FAT, some
 *    SMB mounts) and the Differ degrades to name-only cross-folder move detection.
 *  - [FileEntry.relPath] uses POSIX separators on every OS (kotlinx-io paths are
 *    already `/`-separated), so the wire format stays uniform.
 *  - The walk is collected into a list before emission. Library sizes are
 *    bounded (thousands of files, not a streamed firehose); the simplicity beats
 *    the backpressure precision of channelFlow here.
 */
internal class Walker(
    private val skipByName: (Path) -> Boolean = SkipRules::shouldSkipByName,
    private val hasIgnoreSentinel: (Path) -> Boolean = SkipRules::hasIgnoreSentinel,
) {
    /**
     * Walks [root]. Every directory that cannot be listed and every file that cannot be stat'ed is
     * skipped and handed to [onUnreadable]: the walk must not fail on one of them, but a caller that
     * treats "not walked" as "gone" has to know the difference between the two.
     */
    fun walk(
        root: Path,
        containmentRoots: List<Path> = [root],
        onUnreadable: (Path) -> Unit = {},
    ): Flow<FileEntry> =
        flow {
            if (SystemFileSystem.metadataOrNull(root)?.isDirectory != true) return@flow
            val collected = mutableListOf<FileEntry>()
            descend(
                root = root,
                dir = root,
                containmentRoots = containmentRoots,
                out = collected,
                onUnreadable = onUnreadable,
            )
            collected.forEach { emit(it) }
        }.flowOn(fileIoDispatcher)

    private fun descend(
        root: Path,
        dir: Path,
        containmentRoots: List<Path>,
        out: MutableList<FileEntry>,
        onUnreadable: (Path) -> Unit,
    ) {
        // `.ignore` sentinel: one probe as we enter the directory prunes the whole subtree, instead
        // of an exists() syscall for every walked entry (100k+ redundant probes on a large NAS).
        if (hasIgnoreSentinel(dir)) return
        val children =
            try {
                listDirectory(dir).sortedBy { it.name }
            } catch (e: IOException) {
                // Never stranded: one unreadable directory must not fail the scan.
                logger.warn(e) { "walk: failed to list $dir — skipping subtree" }
                onUnreadable(dir)
                return
            }
        for (child in children) {
            when (val entry = walkedEntry(child, containmentRoots, skipByName)) {
                WalkedEntry.Folder -> {
                    descend(
                        root = root,
                        dir = child,
                        containmentRoots = containmentRoots,
                        out = out,
                        onUnreadable = onUnreadable,
                    )
                }

                is WalkedEntry.File -> {
                    out += fileEntryOf(root = root, file = child, attributes = entry.attributes)
                }

                WalkedEntry.Unreadable -> {
                    logger.warn { "walk: failed to stat $child — skipping" }
                    onUnreadable(child)
                }

                is WalkedEntry.Skipped -> {
                    entry.why?.let { why -> logger.warn { "walk: $child $why — skipping" } }
                }
            }
        }
    }

    private fun fileEntryOf(
        root: Path,
        file: Path,
        attributes: FileAttributes,
    ): FileEntry {
        val name = file.name
        return FileEntry(
            // The walker only ever emits files discovered beneath root, so relativeTo is
            // non-null here; the filename fallback covers the unreachable non-descendant case.
            relPath = file.relativeTo(root) ?: file.name,
            name = name,
            ext = name.substringAfterLast('.', missingDelimiterValue = "").lowercase(),
            size = attributes.size,
            mtimeMs = attributes.mtimeMs,
            inode = attributes.inode,
            fileType = FileTypeRules.classify(name),
        )
    }
}
