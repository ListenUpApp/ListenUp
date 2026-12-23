package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.AudioFileLocalPath
import com.calypsan.listenup.client.data.local.db.DownloadDao
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.download.DownloadFileManager
import com.calypsan.listenup.core.IODispatcher
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * The finished downloads, checked against the files themselves: a row that says finished is not enough. A device that
 * loses power can keep the row and lose the end of the file, and a listener who meets that file can never play it.
 * Shared by Android's and iOS's download services.
 *
 * [resolvePath] turns the path a row stores into the one the file has now.
 */
internal class FinishedDownloadStore(
    private val downloadDao: DownloadDao,
    private val downloadRepository: DownloadRepository,
    private val fileManager: DownloadFileManager,
    private val resolvePath: (String) -> String = { it },
) {
    /**
     * Where each of [audioFileIds] can be played from disk. A file that is missing or cut short is left out, so it
     * streams, and its row stops saying finished, so it is downloaded again.
     */
    suspend fun localPaths(audioFileIds: List<String>): Map<String, String> {
        // Asked first because it also heals downloads the server re-keyed.
        val finished = downloadRepository.getLocalPaths(audioFileIds).keys.toList()
        val rows = finished.chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE).flatMap { downloadDao.getLocalPaths(it) }
        return buildMap {
            for (row in rows) {
                val path = row.localPath?.let(resolvePath) ?: continue
                when {
                    !fileManager.fileExists(path) -> {
                        logger.warn { "Downloaded file missing, cleaning up: ${row.audioFileId}" }
                        downloadDao.updateError(row.audioFileId, "File missing - deleted externally")
                    }

                    row.isCutShort(path) -> {
                        release(row)
                    }

                    else -> {
                        put(row.audioFileId, path)
                    }
                }
            }
        }
    }

    /**
     * Take back every finished download whose file was cut short, so the book stops reading as downloaded before anyone
     * relies on it offline. One query and one look at each file's size, off the caller's dispatcher. Returns how many.
     *
     * Only downloads the server could send again. One whose id the server has replaced can still be moved to the new id,
     * but only while it says finished, so it is left to [localPaths], which moves it first; so is every download of a
     * library that has not synced yet. A withdrawn or held book could never be fetched, and would read as failed.
     *
     * Nothing is deleted on the strength of a size. The replacement lands on the short file when it has the same name;
     * when the file was renamed since, the short one stays beside it until the download is removed. A file that is not
     * there at all is left to [localPaths], so a device restored without its downloads does not fetch them all at once.
     */
    @IgnorableReturnValue
    suspend fun releaseCutShort(): Int =
        withContext(IODispatcher) {
            downloadDao.getRefetchableLocalPaths().count { row ->
                val path = row.localPath?.let(resolvePath)
                path != null && fileManager.fileExists(path) && row.isCutShort(path) && release(row)
            }
        }

    /**
     * Whether the file at [path] lost its end. It did not at the size it was recorded at or the size the library gives
     * (the server's file may have changed since, and an older row can hold a wrong total), nor at a size beyond both.
     * With neither size known, only an empty file has certainly lost something.
     */
    private fun AudioFileLocalPath.isCutShort(path: String): Boolean {
        val size = fileManager.getFileSize(path)
        val wholeSizes = listOfNotNull(totalBytes, librarySize)
        return size == 0L || (size !in wholeSizes && size < wholeSizes.max())
    }

    @IgnorableReturnValue
    private suspend fun release(row: AudioFileLocalPath): Boolean {
        logger.warn { "download: file cut short, downloading again file=${row.audioFileId} expected=${row.totalBytes}" }
        return downloadDao.releaseCutShort(row.audioFileId) > 0
    }
}
