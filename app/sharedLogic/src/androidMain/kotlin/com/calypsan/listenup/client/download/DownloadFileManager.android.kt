package com.calypsan.listenup.client.download

import com.calypsan.listenup.client.core.safePathSegment
import android.content.Context
import com.calypsan.listenup.client.data.local.images.AndroidStoragePaths
import com.calypsan.listenup.client.data.local.images.StoragePaths
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

private val logger = KotlinLogging.logger {}

/**
 * Android implementation of DownloadFileManager.
 * Files go under the profile's own folder.
 *
 * Uses kotlinx-io for most file operations, with java.io.File only for:
 * - Recursive deletion (no kotlinx-io equivalent)
 * - Storage calculation with walkTopDown (no kotlinx-io equivalent)
 * - Available space query (platform-specific)
 *
 * [flushToDisk] forces a file, or a directory's entries, out of memory and onto the storage.
 */
actual class DownloadFileManager(
    private val context: Context,
    private val storagePaths: StoragePaths = AndroidStoragePaths(context),
    private val flushToDisk: (Path) -> Unit = ::forceToStorage,
) {
    private val downloadDir: Path
        get() {
            val dir = Path(storagePaths.filesDir, "audiobooks")
            // Ensure directory exists using kotlinx-io
            if (!SystemFileSystem.exists(dir)) {
                SystemFileSystem.createDirectories(dir)
            }
            return dir
        }

    actual fun getAudioFilePath(
        bookId: String,
        audioFileId: String,
        filename: String,
        isTemp: Boolean,
    ): Path {
        val bookDir = Path(downloadDir.toString(), safePathSegment(bookId))
        // Ensure book directory exists using kotlinx-io
        if (!SystemFileSystem.exists(bookDir)) {
            SystemFileSystem.createDirectories(bookDir)
        }
        val stem = "${safePathSegment(audioFileId)}_${safePathSegment(filename)}"
        val finalName = if (isTemp) "$stem.tmp" else stem
        return Path(bookDir.toString(), finalName)
    }

    actual fun deleteBookFiles(bookId: String): Boolean {
        // java.io.File needed for recursive deletion
        val bookDir = File(downloadDir.toString(), safePathSegment(bookId))
        // A sanitised segment cannot climb out, so this never fires for a path built above. It is here so
        // a future edit to the path building cannot turn into a recursive delete of the wrong directory.
        if (bookDir.parentFile != File(downloadDir.toString())) return true
        return if (bookDir.exists()) bookDir.deleteRecursively() else true
    }

    actual fun deleteAllFiles() {
        // java.io.File needed for recursive deletion
        val dir = File(downloadDir.toString())
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    actual fun calculateStorageUsed(): Long {
        // java.io.File needed for walkTopDown
        val dir = File(downloadDir.toString())
        return if (dir.exists()) {
            dir
                .walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        } else {
            0L
        }
    }

    actual fun fileExists(path: String): Boolean = SystemFileSystem.exists(Path(path))

    actual fun getFileSize(path: String): Long {
        val filePath = Path(path)
        return SystemFileSystem.metadataOrNull(filePath)?.size ?: 0L
    }

    actual fun moveFile(
        source: Path,
        destination: Path,
    ): Boolean =
        try {
            // The bytes before the name: a rename survives a power loss that takes data still waiting in memory, and
            // leaves a file that looks finished and is cut short.
            flushToDisk(source)
            SystemFileSystem.atomicMove(source, destination)
            flushRename(destination)
            true
        } catch (_: Exception) {
            false
        }

    /**
     * Best effort: the file is whole and in place. A power loss that takes the new name leaves the bytes under the old
     * one, and the row finds its file missing when it is played.
     */
    private fun flushRename(destination: Path) {
        try {
            destination.parent?.let(flushToDisk)
        } catch (e: IOException) {
            logger.warn(e) { "download: could not flush the rename of ${destination.name}" }
        }
    }

    actual fun getAvailableSpace(): Long = context.filesDir.usableSpace

    actual fun sweepOrphanedTempFiles(activeAudioFileIds: Set<String>): Int {
        // java.io.File is used here for walkTopDown — consistent with the existing recursive
        // operations in this actual (deleteBookFiles, deleteAllFiles, calculateStorageUsed).
        val dir = java.io.File(downloadDir.toString())
        if (!dir.exists()) return 0

        var deleted = 0
        dir
            .walkTopDown()
            .filter { it.isFile && it.name.endsWith(".tmp") }
            .forEach { file ->
                // Filename format: "${audioFileId}_${filename}.tmp". A .tmp is orphaned iff NO active
                // id is a prefix of its name. Matching the FULL id ("${id}_") — not substring-before-
                // first-'_' — keeps ids that legitimately contain '_' from being mis-parsed and their
                // ACTIVE partials wrongly deleted (B10e).
                val isActive = activeAudioFileIds.any { file.name.startsWith("${safePathSegment(it)}_") }
                if (!isActive && file.delete()) deleted++
            }
        return deleted
    }
}

private fun forceToStorage(path: Path) {
    FileChannel.open(File(path.toString()).toPath(), StandardOpenOption.READ).use { it.force(true) }
}
