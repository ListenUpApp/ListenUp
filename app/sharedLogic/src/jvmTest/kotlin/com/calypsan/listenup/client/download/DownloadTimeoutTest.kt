package com.calypsan.listenup.client.download

import com.calypsan.listenup.api.dto.PreparedAudioFile
import com.calypsan.listenup.api.dto.PreparedPlayback
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.DownloadState
import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.data.remote.installListenUpErrorHandling
import com.calypsan.listenup.client.data.remote.pingingHttpClient
import com.calypsan.listenup.client.data.repository.FakeDownloadRepository
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val AUDIO_PATH = "/api/v1/audio/book-1/file-1"
private const val PIECES = 6
private const val PIECE_BYTES = 1_000
private const val FILE_BYTES = PIECES * PIECE_BYTES

/** More than the engine and the sockets keep for a reader that has stopped reading. */
private const val LARGE_FILE_BYTES = 16 * 1024 * 1024

/**
 * How long a download may take: the app's own engine and Ktor's own timeout plugin, against a server on this machine,
 * so in real time. The client's limits are the app's, made short.
 */
class DownloadTimeoutTest :
    FunSpec({
        test("a download that keeps arriving outlasts the client's limit on a whole request") {
            val end =
                downloadFrom(requestTimeout = 500.milliseconds, socketTimeout = 5.seconds) {
                    repeat(PIECES) {
                        writeFully(ByteArray(PIECE_BYTES))
                        flush()
                        delay(200.milliseconds)
                    }
                }

            end.result shouldBe AppResult.Success(Unit)
        }

        test("a download whose connection has gone quiet ends") {
            val end =
                downloadFrom(requestTimeout = 30.seconds, socketTimeout = 500.milliseconds) {
                    writeFully(ByteArray(PIECE_BYTES))
                    flush()
                    awaitCancellation()
                }

            end.shouldBeCutWith(savedBytes = PIECE_BYTES)
        }

        test("a download whose connection is lost while it waits for playback keeps what it has") {
            var reads = 0
            val end =
                downloadFrom(
                    requestTimeout = 30.seconds,
                    socketTimeout = 500.milliseconds,
                    yieldToPlayback = { if (reads++ == 1) delay(1_500.milliseconds) },
                ) {
                    writeFully(ByteArray(PIECE_BYTES))
                    flush()
                    awaitCancellation()
                }

            end.shouldBeCutWith(savedBytes = PIECE_BYTES)
        }

        test("a download that waits for playback longer than a quiet connection may last goes on afterwards") {
            var waits = 1
            val end =
                downloadFrom(
                    requestTimeout = 500.milliseconds,
                    socketTimeout = 500.milliseconds,
                    fileBytes = LARGE_FILE_BYTES,
                    yieldToPlayback = { if (waits-- > 0) delay(1_500.milliseconds) },
                ) { writeFully(ByteArray(LARGE_FILE_BYTES)) }

            end.result shouldBe AppResult.Success(Unit)
        }
    })

/** What came of a download, and how much of the file is kept for the next try. */
private class DownloadEnd(
    val result: AppResult<Unit>,
    val savedBytes: Long?,
) {
    fun shouldBeCutWith(savedBytes: Int) {
        result.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<TransportError>()
        this.savedBytes shouldBe savedBytes.toLong()
    }
}

private suspend fun downloadFrom(
    requestTimeout: Duration,
    socketTimeout: Duration,
    fileBytes: Int = FILE_BYTES,
    yieldToPlayback: suspend () -> Unit = {},
    body: suspend ByteWriteChannel.() -> Unit,
): DownloadEnd {
    val root = createTempDirectory("download-timeout").toFile()
    val server =
        embeddedServer(CIO, port = 0) {
            routing {
                get(AUDIO_PATH) {
                    call.respondBytesWriter(
                        contentType = ContentType.Audio.Any,
                        contentLength = fileBytes.toLong(),
                        producer = body,
                    )
                }
            }
        }.start()
    val port =
        server.engine
            .resolvedConnectors()
            .first()
            .port
    val client =
        pingingHttpClient(pingInterval = 30.seconds) {
            installListenUpErrorHandling()
            install(HttpTimeout) {
                requestTimeoutMillis = requestTimeout.inWholeMilliseconds
                connectTimeoutMillis = 5_000
                socketTimeoutMillis = socketTimeout.inWholeMilliseconds
            }
            defaultRequest { url("http://127.0.0.1:$port") }
        }
    val files =
        DownloadFileManager(
            object : StoragePaths {
                override val filesDir: Path = Path(root.absolutePath)
            },
        )
    try {
        val result =
            downloadAudioFile(
                audioFileId = "file-1",
                bookId = "book-1",
                filename = "file-1.mp3",
                expectedSize = fileBytes.toLong(),
                httpClient = client,
                repository = FakeDownloadRepository(initial = [queuedFile(fileBytes.toLong())]),
                fileManager = files,
                prepareRepository = FakePlaybackPrepareRepository(AppResult.Success(preparedFile(fileBytes.toLong()))),
                yieldToPlayback = yieldToPlayback,
            )
        val partial = files.getAudioFilePath("book-1", "file-1", "file-1.mp3", isTemp = true)
        return DownloadEnd(result, SystemFileSystem.metadataOrNull(partial)?.size)
    } finally {
        client.close()
        server.stop(gracePeriodMillis = 0, timeoutMillis = 500)
        root.deleteRecursively()
    }
}

private fun preparedFile(sizeBytes: Long) =
    PreparedPlayback(
        bookId = "book-1",
        audioFiles =
            [
                PreparedAudioFile(
                    fileId = "file-1",
                    index = 0,
                    url = AUDIO_PATH,
                    format = "mp3",
                    durationMs = 1_000L,
                    sizeBytes = sizeBytes,
                ),
            ],
        resumePosition = null,
    )

private fun queuedFile(totalBytes: Long) =
    DownloadEntity(
        audioFileId = "file-1",
        bookId = "book-1",
        filename = "file-1.mp3",
        fileIndex = 0,
        state = DownloadState.QUEUED,
        localPath = null,
        totalBytes = totalBytes,
        downloadedBytes = 0L,
        queuedAt = 0L,
        startedAt = null,
        completedAt = null,
        errorMessage = null,
        retryCount = 0,
    )
