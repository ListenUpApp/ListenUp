package com.calypsan.listenup.server.audio

import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * The absolute path of a stored audio file: `<folderRoot>/<rootRelPath>/<filename>`, or
 * `<folderRoot>/<rootRelPath>` for a book that is one file loose in the library root, whose
 * [rootRelPath] is that file.
 *
 * A loose `Book.m4b` and a folder `Book.m4b` holding a `Book.m4b` are stored identically, so only the
 * disk can tell them apart. It is asked only when the two names match; every other path is built
 * without touching it.
 */
internal fun audioFilePath(
    folderRoot: String,
    rootRelPath: String,
    filename: String,
): Path {
    val bookPath = Path(folderRoot, rootRelPath)
    val isLooseFile = rootRelPath == filename && SystemFileSystem.metadataOrNull(bookPath)?.isDirectory != true
    return if (isLooseFile) bookPath else Path(bookPath, filename)
}
