package com.calypsan.listenup.client.download

import com.calypsan.listenup.api.error.DownloadError
import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.client.core.TypedAppErrorException
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private val logger = KotlinLogging.logger {}

/**
 * Result of [resolveDownloadUrl]. Only [Ready] — the [WaitForServer] variant has been removed
 * because the RPC [com.calypsan.listenup.api.PlaybackService.prepare] always returns signed URLs
 * for files that are ready; there is no transcoding-in-progress state in the new path.
 */
internal sealed interface ResolveResult {
    /** Server is ready to stream the audio at [url]; caller proceeds with the download. */
    data class Ready(
        val url: String,
    ) : ResolveResult
}

private const val PROGRESS_INTERVAL_MS = 500L
private const val BUFFER_SIZE = 8 * 1024
private const val PROGRESS_BYTES_INTERVAL = 256 * 1024L // 256KB — emit progress at least every quarter MB

/**
 * Core download logic for a single audio file, called by [BookTransferRun] and kept apart so it can be
 * driven from commonTest/jvmTest without WorkManager or an Android Context.
 *
 * Returns [AppResult.Success] when the file is fully downloaded. Returns
 * [AppResult.Failure] with a typed [com.calypsan.listenup.api.error.AppError] on any failure;
 * [kotlinx.coroutines.CancellationException] still propagates so callers can distinguish
 * cancellation from failure.
 *
 * Features:
 * - Signed URL resolution via [PlaybackService.prepare]
 * - Resume support (Range headers); a partial of the full size or more starts over
 * - Progress updates via [setProgress] lambda
 * - Cancellation handling via [isStopped] lambda
 * - [DownloadError.InsufficientStorage] when a write to the temp file fails while the device has
 *   less free space ([availableBytes]) than the download still needs — decided where the bytes are
 *   written, never by reading an error message
 */
internal suspend fun downloadAudioFile(
    audioFileId: String,
    bookId: String,
    filename: String,
    expectedSize: Long,
    httpClient: HttpClient,
    repository: DownloadRepository,
    fileManager: DownloadFileManager,
    prepareRepository: PlaybackPrepareRepository,
    isStopped: () -> Boolean = { false },
    setProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    yieldToPlayback: suspend () -> Unit = {},
    availableBytes: () -> Long = fileManager::getAvailableSpace,
): AppResult<Unit> =
    suspendRunCatching {
        withContext(IODispatcher) {
            val [destPath, tempPath] = fileManager.downloadPaths(bookId, audioFileId, filename)
            val savedBytes = resumableBytes(tempPath, expectedSize)
            // Resolve the signed download URL from PlaybackService.prepare.
            // The download HTTP client uses a defaultRequest base URL, so the URL must be
            // RELATIVE (e.g. /api/v1/audio/{book}/{fileId}?u=&exp=&sig=).
            val url = resolveDownloadUrl(bookId, audioFileId, prepareRepository).url
            val fetchFrom: suspend (Long) -> Long = { startByte ->
                fetchToTemp(
                    url = url,
                    startByte = startByte,
                    tempPath = tempPath,
                    audioFileId = audioFileId,
                    expectedSize = expectedSize,
                    httpClient = httpClient,
                    repository = repository,
                    isStopped = isStopped,
                    setProgress = setProgress,
                    yieldToPlayback = yieldToPlayback,
                    availableBytes = availableBytes,
                )
            }
            val sizeBytes =
                try {
                    fetchFrom(savedBytes)
                } catch (e: ResponseException) {
                    if (e.response.status != HttpStatusCode.RequestedRangeNotSatisfiable) throw e
                    // The partial reaches the end of the server's file or past it, so it can never be resumed:
                    // kept, every later try would be refused the same way.
                    logger.warn { "download: partial cannot be resumed, starting over file=$audioFileId" }
                    SystemFileSystem.delete(tempPath)
                    fetchFrom(0L)
                }

            // Together, whatever stops the run: between the two, a stop would leave a finished file that no row
            // knows of, to be downloaded again. A row cancelled or deleted meanwhile still wins in the second.
            withContext(NonCancellable) {
                if (!fileManager.moveFile(tempPath, destPath)) {
                    // Storage that refused the flush may have lost the bytes and not say so again, so they are not
                    // trusted by the next try, which starts over.
                    SystemFileSystem.delete(tempPath, mustExist = false)
                    throw downloadFailure("Failed to move temp file to destination")
                }
                recordCompletion(
                    repository = repository,
                    audioFileId = audioFileId,
                    destPath = destPath,
                    sizeBytes = sizeBytes,
                    filename = filename,
                )
            }
        }
    }

/**
 * How many bytes of [tempPath] a download can go on from. A partial that has reached [expectedSize] is deleted and
 * starts over, because a power cut can keep a file's length and lose its last bytes, which nothing would notice later.
 */
private fun resumableBytes(
    tempPath: Path,
    expectedSize: Long,
): Long {
    val savedBytes = SystemFileSystem.metadataOrNull(tempPath)?.size ?: 0L
    if (expectedSize <= 0 || savedBytes < expectedSize) return savedBytes
    SystemFileSystem.delete(tempPath)
    return 0L
}

/**
 * Fetches the file from [startByte] on into [tempPath], and returns its size once it is known to be whole. A file of
 * the wrong size, or of one that cannot be checked, is deleted and fails.
 */
@Suppress("CyclomaticComplexMethod", "CognitiveComplexMethod")
private suspend fun fetchToTemp(
    url: String,
    startByte: Long,
    tempPath: Path,
    audioFileId: String,
    expectedSize: Long,
    httpClient: HttpClient,
    repository: DownloadRepository,
    isStopped: () -> Boolean,
    setProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
    yieldToPlayback: suspend () -> Unit,
    availableBytes: () -> Long,
): Long =
    httpClient
        .prepareGet(url) {
            // A file takes as long as it takes. The client's own limit on a quiet connection still stands, and counts
            // only while bytes are waited for, so [yieldToPlayback] never runs into it.
            timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
            if (startByte > 0) {
                header(HttpHeaders.Range, "bytes=$startByte-")
                logger.debug { "Resuming download from byte $startByte" }
            }
        }.receive { response ->
            // HttpResponseValidator (installed by ApiClientFactory) raises typed exceptions on
            // non-2xx; we only see successful or partial-content responses here. Status code 206
            // is success per RFC 7233; treat it the same as 200.

            // Range-honored guard: we only send a Range header when startByte > 0. A 200 OK back
            // means the server (or an intervening proxy) IGNORED the Range and is streaming the
            // WHOLE body. Appending that full body onto the partial temp would yield a corrupt
            // startByte+fullSize file. Truncate the temp and restart cleanly from byte 0 instead.
            val serverIgnoredRange = startByte > 0 && response.status != HttpStatusCode.PartialContent
            if (serverIgnoredRange) {
                logger.warn {
                    "Server ignored Range for $audioFileId (status ${response.status.value}); " +
                        "restarting from byte 0 to avoid a corrupt append"
                }
                SystemFileSystem.delete(tempPath)
            }
            val effectiveStartByte = if (serverIgnoredRange) 0L else startByte

            val contentLength = response.contentLength() ?: -1L
            val totalSize =
                if (effectiveStartByte > 0 && response.status == HttpStatusCode.PartialContent) {
                    effectiveStartByte + contentLength
                } else {
                    contentLength
                }

            // Update total size in DB up front so the UI shows progress against the right denominator.
            if (totalSize > 0) {
                // Progress write is best-effort UI feedback; a dropped update is corrected by the next tick.
                val _ = repository.updateProgress(audioFileId, effectiveStartByte, totalSize)
            }

            // Stream the body into the temp file. Append mode iff we're genuinely resuming.
            val channel = response.bodyAsChannel()
            var totalBytesRead = effectiveStartByte
            val bytesStillNeeded = { if (totalSize > 0) totalSize - totalBytesRead else BUFFER_SIZE.toLong() }
            val sink =
                writingToDisk(bytesStillNeeded(), availableBytes) {
                    SystemFileSystem.sink(tempPath, append = effectiveStartByte > 0).buffered()
                }
            try {
                val buffer = ByteArray(BUFFER_SIZE)
                var lastProgressUpdate = 0L
                var lastProgressBytes = effectiveStartByte

                while (!channel.isClosedForRead) {
                    if (isStopped()) {
                        throw CancellationException("Download stopped")
                    }
                    // Soft-pause between chunks while playback is buffering a stream, so the
                    // stream gets the bandwidth. Keeps the connection + partial file warm
                    // (no cancel). The caller bounds how long this can suspend.
                    yieldToPlayback()

                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    writingToDisk(bytesStillNeeded(), availableBytes) { sink.write(buffer, 0, read) }
                    totalBytesRead += read

                    val now = currentEpochMilliseconds()
                    val sinceLastProgress = totalBytesRead - lastProgressBytes
                    if (now - lastProgressUpdate > PROGRESS_INTERVAL_MS ||
                        sinceLastProgress >= PROGRESS_BYTES_INTERVAL
                    ) {
                        if (totalSize > 0) {
                            val _ = repository.updateProgress(audioFileId, totalBytesRead, totalSize)
                        }
                        setProgress(totalBytesRead, totalSize)
                        lastProgressUpdate = now
                        lastProgressBytes = totalBytesRead
                    }
                }
                // A connection lost between two reads only closes the channel. It is no short file: the partial stays.
                channel.closedCause?.let { throw it }
            } finally {
                writingToDisk(bytesStillNeeded(), availableBytes) { sink.close() }
            }

            // Integrity gate. Prefer the caller's [expectedSize]; fall back to the server's
            // advertised total ([totalSize], from Content-Length, adjusted for resume). A
            // download we cannot verify against ANY known size is a FAILURE — a stream that
            // closes early without a transport error would otherwise be atomicMove'd and
            // markCompleted'd at a bogus 100%.
            val writtenSize = SystemFileSystem.metadataOrNull(tempPath)?.size ?: 0L
            val verificationTarget = if (expectedSize > 0) expectedSize else totalSize
            if (verificationTarget > 0) {
                if (writtenSize != verificationTarget) {
                    SystemFileSystem.delete(tempPath)
                    throw downloadFailure(
                        "Size mismatch for $audioFileId: expected $verificationTarget, got $writtenSize",
                    )
                }
            } else {
                SystemFileSystem.delete(tempPath)
                throw downloadFailure(
                    "Download for $audioFileId is unverifiable (no expected size and no " +
                        "Content-Length); failing rather than finalizing a possibly-truncated file",
                )
            }
            writtenSize
        }

/**
 * Runs one write to the temp file. A write the platform refuses while fewer than
 * [bytesStillNeeded] bytes are free is the disk being full, and becomes
 * [DownloadError.InsufficientStorage]. Any other write failure is a local fault, typed as a failed
 * download like [downloadFailure]: left an [IOException], the boundary would read it as a lost
 * connection and wait on it instead of spending a retry.
 */
private inline fun <T> writingToDisk(
    bytesStillNeeded: Long,
    availableBytes: () -> Long,
    write: () -> T,
): T =
    try {
        write()
    } catch (e: IOException) {
        if (availableBytes() < bytesStillNeeded.coerceAtLeast(1L)) {
            throw TypedAppErrorException(DownloadError.InsufficientStorage(debugInfo = e.message), cause = e)
        }
        throw TypedAppErrorException(DownloadError.DownloadFailed(debugInfo = e.message), cause = e)
    }

/**
 * [HttpStatement.execute], where a TLS failure is a lost connection once the reply has begun. [ErrorMapper] cannot tell:
 * to it any TLS failure may be a certificate the phone does not trust, but that ends the request before there is a reply.
 */
private suspend fun <T> HttpStatement.receive(block: suspend (HttpResponse) -> T): T {
    var hasReply = false
    return try {
        execute { response ->
            hasReply = true
            block(response)
        }
    } catch (e: IOException) {
        if (!hasReply || ErrorMapper.map(e) !is ServerConnectError.TlsFailure) throw e
        throw TypedAppErrorException(TransportError.NetworkUnavailable(debugInfo = e.message), cause = e)
    }
}

/**
 * Mark the row complete now that the file is on disk. If the DB write fails the row is still
 * DOWNLOADING, so surface it as a FAILURE (B10c) rather than logging "complete" over a lying state —
 * the worker then records FAILED honestly.
 *
 * If the row was cancelled or deleted while the last bytes landed, nothing points at the file, so
 * remove it rather than orphan it and end as a cancellation does: the worker records neither FAILED
 * nor a retry.
 */
private suspend fun recordCompletion(
    repository: DownloadRepository,
    audioFileId: String,
    destPath: Path,
    sizeBytes: Long,
    filename: String,
) {
    when (
        val completed =
            repository.markCompleted(
                audioFileId = audioFileId,
                localPath = destPath.toString(),
                sizeBytes = sizeBytes,
                completedAt = currentEpochMilliseconds(),
            )
    ) {
        is AppResult.Success -> {
            if (!completed.data) {
                SystemFileSystem.delete(destPath)
                logger.info { "Discarded $filename: it finished after the download was cancelled or deleted" }
                throw CancellationException("Download of $audioFileId was cancelled before it completed")
            }
        }

        is AppResult.Failure -> {
            logger.error {
                "Download finished on disk but markCompleted failed for $audioFileId: " +
                    completed.error.message
            }
            throw downloadFailure(
                "markCompleted failed after file landed for $audioFileId: ${completed.error.message}",
            )
        }
    }
}

/**
 * Resolve the correct download URL via [PlaybackService.prepare], wrapping the shared
 * [resolveSignedDownloadUrl] in the [ResolveResult.Ready]/throw contract this download path expects.
 *
 * The signed URL is the **relative** path (the download HTTP client has a defaultRequest base — do
 * NOT prepend the server base URL here).
 *
 * On [AppResult.Failure] it throws the failure's own error as a [TypedAppErrorException], so a
 * prepare that failed on a lost connection still reads as one at [downloadAudioFile]'s boundary.
 */
private suspend fun resolveDownloadUrl(
    bookId: String,
    audioFileId: String,
    prepareRepository: PlaybackPrepareRepository,
): ResolveResult.Ready =
    when (val resolved = resolveSignedDownloadUrl(bookId, audioFileId, prepareRepository)) {
        is AppResult.Success -> {
            ResolveResult.Ready(resolved.data)
        }

        is AppResult.Failure -> {
            throw TypedAppErrorException(resolved.error)
        }
    }

/**
 * A download that ran but cannot be finalised: a short or unverifiable body, a file that would not
 * move, a row that would not complete. Typed as a failed download rather than thrown as an I/O
 * error, which the boundary would read as a lost connection and wait on instead of retrying.
 */
private fun downloadFailure(detail: String) = TypedAppErrorException(DownloadError.DownloadFailed(debugInfo = detail))

/** The final destination path and the in-progress temp path (which supports resume) for one audio file. */
private fun DownloadFileManager.downloadPaths(
    bookId: String,
    audioFileId: String,
    filename: String,
): Pair<Path, Path> =
    getAudioFilePath(bookId = bookId, audioFileId = audioFileId, filename = filename, isTemp = false) to
        getAudioFilePath(bookId = bookId, audioFileId = audioFileId, filename = filename, isTemp = true)
