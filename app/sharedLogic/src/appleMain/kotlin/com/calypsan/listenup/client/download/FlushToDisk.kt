package com.calypsan.listenup.client.download

import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.F_FULLFSYNC
import platform.posix.O_RDONLY
import platform.posix.close
import platform.posix.fcntl
import platform.posix.open

/**
 * Forces the file at [path] out of the caches and onto the storage itself, so a power loss cannot take the end of it.
 * `F_FULLFSYNC` rather than `fsync`, which on Apple platforms stops at the drive's own cache (`man 2 fsync`).
 * Returns whether it did.
 */
@OptIn(ExperimentalForeignApi::class)
internal fun flushToDisk(path: String): Boolean {
    val file = open(path, O_RDONLY)
    if (file < 0) return false
    val flushed = fcntl(file, F_FULLFSYNC) != -1
    val _ = close(file)
    return flushed
}
