package com.calypsan.listenup.client.download

import com.calypsan.listenup.api.dto.PreparedAudioFile
import com.calypsan.listenup.api.dto.PreparedPlayback
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.DownloadState
import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.data.remote.installListenUpErrorHandling
import com.calypsan.listenup.client.data.repository.FakeDownloadRepository
import com.calypsan.listenup.client.domain.model.DownloadPauseReason
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.net.SocketException
import java.security.cert.CertificateException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlin.io.path.createTempDirectory

private const val FILE_BYTES = 6_000L
private const val ARRIVED_BYTES = 1_000L

/**
 * What a TLS failure means to a download, through the app's own HTTP engine. Over https a connection the phone lost
 * ends in one too, just as a certificate it does not trust does.
 */
class DownloadTlsLossTest :
    FunSpec({
        for (arrivedBytes in [ARRIVED_BYTES, 0L]) {
            test("a connection lost over https after $arrivedBytes bytes of the file waits, and spends no retry") {
                val bytesAreTaken = CountDownLatch(if (arrivedBytes > 0) 2 else 0)
                val end =
                    download(yieldToPlayback = { bytesAreTaken.countDown() }) { chain ->
                        chain.replyThatBreaksAfter(arrivedBytes, bytesAreTaken)
                    }

                end.verdict shouldBe DownloadFailureVerdict.RETRY_LATER
                end.row.state shouldBe DownloadState.PAUSED
                end.row.pauseReason shouldBe DownloadPauseReason.NETWORK_LOST
                end.row.retryCount shouldBe 0
                end.savedBytes shouldBe arrivedBytes
            }
        }

        test("a certificate the phone does not trust is a failure, which waiting would not heal") {
            val end =
                download { _ ->
                    throw SSLHandshakeException("Trust anchor for certification path not found.").apply {
                        initCause(CertificateException())
                    }
                }

            end.row.state shouldBe DownloadState.FAILED
            end.row.retryCount shouldBe 1
        }
    })

private data class TlsEnd(
    val verdict: DownloadFailureVerdict,
    val row: DownloadEntity,
    val savedBytes: Long?,
)

/** The reply begins, and the connection is lost once [bytes] of the file have arrived and [areTaken]. */
private fun Interceptor.Chain.replyThatBreaksAfter(
    bytes: Long,
    areTaken: CountDownLatch,
): Response =
    Response
        .Builder()
        .request(request())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .header("Content-Length", "$FILE_BYTES")
        .body(BreakingBody(bytes, areTaken))
        .build()

private class BreakingBody(
    arrivedBytes: Long,
    areTaken: CountDownLatch,
) : ResponseBody() {
    private val source =
        object : ForwardingSource(Buffer().write(ByteArray(arrivedBytes.toInt()))) {
            override fun read(
                sink: Buffer,
                byteCount: Long,
            ): Long {
                val read = super.read(sink, byteCount)
                if (read != -1L) return read
                val _ = areTaken.await(10, TimeUnit.SECONDS)
                throw SSLException("Read error", SocketException("Software caused connection abort"))
            }
        }.buffer()

    override fun contentType(): MediaType? = null

    override fun contentLength(): Long = FILE_BYTES

    override fun source(): BufferedSource = source
}

/**
 * Downloads the file from a server that [answers] so, and settles the failure as a run does. [yieldToPlayback] is
 * called before each read of the file.
 */
private suspend fun download(
    yieldToPlayback: suspend () -> Unit = {},
    answers: (Interceptor.Chain) -> Response,
): TlsEnd {
    val root = createTempDirectory("download-tls").toFile()
    val client =
        HttpClient(OkHttp) {
            engine { addInterceptor(answers) }
            installListenUpErrorHandling()
        }
    val files =
        DownloadFileManager(
            object : StoragePaths {
                override val filesDir: Path = Path(root.absolutePath)
            },
        )
    val repository = FakeDownloadRepository(initial = [queuedFile()])
    try {
        val failure =
            downloadAudioFile(
                audioFileId = "file-1",
                bookId = "book-1",
                filename = "file-1.mp3",
                expectedSize = FILE_BYTES,
                httpClient = client,
                repository = repository,
                fileManager = files,
                prepareRepository = FakePlaybackPrepareRepository(AppResult.Success(preparedFile())),
                yieldToPlayback = yieldToPlayback,
            ).shouldBeInstanceOf<AppResult.Failure>()
        val verdict = settleDownloadFailure("file-1", failure.error, repository, ErrorBus())
        val partial = files.getAudioFilePath("book-1", "file-1", "file-1.mp3", isTemp = true)
        return TlsEnd(verdict, repository.entities.single(), SystemFileSystem.metadataOrNull(partial)?.size)
    } finally {
        client.close()
        root.deleteRecursively()
    }
}

private fun preparedFile() =
    PreparedPlayback(
        bookId = "book-1",
        audioFiles =
            [
                PreparedAudioFile(
                    fileId = "file-1",
                    index = 0,
                    url = "https://listenup.test/api/v1/audio/book-1/file-1",
                    format = "mp3",
                    durationMs = 1_000L,
                    sizeBytes = FILE_BYTES,
                ),
            ],
        resumePosition = null,
    )

private fun queuedFile() =
    DownloadEntity(
        audioFileId = "file-1",
        bookId = "book-1",
        filename = "file-1.mp3",
        fileIndex = 0,
        state = DownloadState.QUEUED,
        localPath = null,
        totalBytes = FILE_BYTES,
        downloadedBytes = 0L,
        queuedAt = 0L,
        startedAt = null,
        completedAt = null,
        errorMessage = null,
        retryCount = 0,
    )
