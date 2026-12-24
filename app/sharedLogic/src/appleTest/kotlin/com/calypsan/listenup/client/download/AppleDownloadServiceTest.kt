@file:OptIn(ExperimentalForeignApi::class)

package com.calypsan.listenup.client.download

import com.calypsan.listenup.api.dto.PreparedAudioFile
import com.calypsan.listenup.api.dto.PreparedPlayback
import com.calypsan.listenup.api.error.DownloadError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.AudioFileDao
import com.calypsan.listenup.client.data.local.db.AudioFileLocalPath
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.DownloadDao
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.DownloadState
import com.calypsan.listenup.client.data.repository.FakeDownloadRepository
import com.calypsan.listenup.client.domain.model.DownloadPauseReason
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.playback.PlaybackBandwidthCoordinator
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSUUID
import kotlin.time.Duration.Companion.seconds

/**
 * What the iPhone checks when ListenUp starts, before it compares its downloads with the system's transfers. In real
 * time: the system answers for its transfers on a queue of its own.
 */
class AppleDownloadServiceTest :
    FunSpec({
        test("starting the app takes back a download whose file was cut short") {
            onPhone(row(DownloadState.COMPLETED)) {
                loseBytesOfFinishedFile()

                service.attach()

                withTimeout(10.seconds) { released.await() } shouldBe "f1"
            }
        }

        test("an outcome still being written down is waited for, so its file is not asked for again") {
            // The third failure: once it is written down, the file is no longer wanted.
            onPhone(row(DownloadState.DOWNLOADING, retryCount = 2)) {
                service.delegate.finished(tag, status = 500, temporaryFile = NSURL.fileURLWithPath("/unused"))
                val resuming = scope.launch { service.resumeIncompleteDownloads() }

                withTimeoutOrNull(1.seconds) { askedServer.await() }.shouldBeNull()
                repository.writes.complete(Unit)
                withTimeout(10.seconds) { resuming.join() }

                askedServer.isCompleted shouldBe false
            }
        }

        test("closing the profile doesn't wait for a server that isn't answering, and nothing starts afterwards") {
            onPhone(row(DownloadState.QUEUED)) {
                answer = { awaitCancellation() }
                val resuming = scope.launch { service.resumeIncompleteDownloads() }
                withTimeout(10.seconds) { askedServer.await() }

                withTimeout(5.seconds) {
                    service.haltAll()
                    resuming.join()
                }
                val asked = timesAsked
                service.resumeIncompleteDownloads()

                timesAsked shouldBe asked
                repository.entities.single().state shouldBe DownloadState.QUEUED
            }
        }

        test("closing the profile ends a transfer without failing or pausing its file") {
            onPhone(row(DownloadState.QUEUED)) {
                // An address set aside for documentation: the transfer starts and never hears back.
                serverUrl = ServerUrl("http://192.0.2.1:8080")
                answer = { AppResult.Success(preparedBook) }
                withTimeout(10.seconds) { service.resumeIncompleteDownloads() }
                timesAsked shouldBe 1

                withTimeout(5.seconds) { service.haltAll() }

                // Where there is no network at all the system may have paused it as lost, which also resumes by itself.
                val file = repository.entities.single()
                file.state shouldNotBe DownloadState.FAILED
                file.pauseReason shouldNotBe DownloadPauseReason.PAUSED_BY_YOU
            }
        }

        test("a profile that never used downloads closes without creating a session") {
            onPhone(row(DownloadState.QUEUED)) {
                service.haltAll()
                service.resumeIncompleteDownloads()

                sessionsCreated shouldBe 0
                timesAsked shouldBe 0
            }
        }
    })

/** The service over in-memory fakes, with sessions of this process instead of the system's background ones. */
private class Phone(
    initial: DownloadEntity,
) {
    private val root = "${NSTemporaryDirectory().trimEnd('/')}/service-${NSUUID().UUIDString}"
    private var finished: List<AudioFileLocalPath> = []
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val tag = DownloadTaskTag(bookId = "b1", audioFileId = "f1", filename = "f1.m4b")
    val repository = HeldRepository(initial)
    val released = CompletableDeferred<String>()
    val askedServer = CompletableDeferred<Unit>()

    /** What the server answers when it is asked for a book's URLs. */
    var answer: suspend () -> AppResult<PreparedPlayback> = { AppResult.Failure(DownloadError.DownloadFailed()) }
    var serverUrl: ServerUrl? = null
    var timesAsked = 0
        private set
    var sessionsCreated = 0
        private set

    private val downloads =
        mock<DownloadDao>().also { dao ->
            every { dao.observeAll() } calls { flowOf(repository.entities) }
            everySuspend { dao.getRefetchableLocalPaths() } calls { finished }
            everySuspend { dao.releaseCutShort(any()) } calls { [id: String] ->
                released.complete(id)
                1
            }
        }
    private val server =
        mock<PlaybackPrepareRepository>().also { prepare ->
            everySuspend { prepare.prepare(any(), any(), any()) } calls {
                timesAsked++
                askedServer.complete(Unit)
                answer()
            }
        }

    val service =
        AppleDownloadService(
            downloadDao = downloads,
            bookDao = mock<BookDao>(),
            audioFileDao = mock<AudioFileDao>(),
            serverConfig = mock<ServerConfig>().also { everySuspend { it.getServerUrl() } calls { serverUrl } },
            fileManager = DownloadFileManager(),
            prepareRepository = server,
            downloadRepository = repository,
            scope = scope,
            playbackBandwidthCoordinator =
                mock<PlaybackBandwidthCoordinator>().also { every { it.shouldYield } returns MutableStateFlow(false) },
            errorBus = ErrorBus(),
            localPreferences =
                mock<LocalPreferences>().also { every { it.wifiOnlyDownloads } returns MutableStateFlow(false) },
            networkMonitor = mock<NetworkMonitor>().also { every { it.onlineFlow } returns MutableStateFlow(true) },
            filesDir = root,
            identifiers = DownloadSessionIdentifiers.forBundle("test.listenup"),
            resumeData = ResumeDataStore("$root/resume"),
            configurationFor = { _, _ ->
                sessionsCreated++
                NSURLSessionConfiguration.ephemeralSessionConfiguration
            },
        )

    /** `f1` recorded finished at 100 bytes, with none of them on disk. */
    fun loseBytesOfFinishedFile() {
        val files = NSFileManager.defaultManager
        files.createDirectoryAtPath(root, withIntermediateDirectories = true, attributes = null, error = null)
        val path = "$root/f1.m4b"
        files.createFileAtPath(path, contents = null, attributes = null)
        finished = [AudioFileLocalPath("f1", localPath = path, totalBytes = 100L, librarySize = 100L)]
    }

    fun close() {
        scope.cancel()
        NSFileManager.defaultManager.removeItemAtPath(root, error = null)
    }
}

/** The shared in-memory repository, whose record of a failure waits for [writes]. */
private class HeldRepository(
    initial: DownloadEntity,
) : FakeDownloadRepository([initial]) {
    val writes = CompletableDeferred<Unit>()

    override suspend fun markFailed(
        audioFileId: String,
        error: DownloadError,
        causeCode: String?,
    ): AppResult<Int> {
        writes.await()
        return super.markFailed(audioFileId, error, causeCode)
    }
}

private suspend fun onPhone(
    initial: DownloadEntity,
    block: suspend Phone.() -> Unit,
) {
    val phone = Phone(initial)
    try {
        phone.block()
    } finally {
        phone.close()
    }
}

private fun row(
    state: DownloadState,
    retryCount: Int = 0,
): DownloadEntity =
    DownloadEntity(
        audioFileId = "f1",
        bookId = "b1",
        filename = "f1.m4b",
        fileIndex = 0,
        state = state,
        localPath = null,
        totalBytes = 100L,
        downloadedBytes = 0L,
        queuedAt = 0L,
        startedAt = null,
        completedAt = null,
        errorMessage = null,
        retryCount = retryCount,
    )

private val preparedBook =
    PreparedPlayback(
        bookId = "b1",
        audioFiles =
            [
                PreparedAudioFile(
                    fileId = "f1",
                    index = 0,
                    url = "/audio/f1",
                    format = "m4b",
                    durationMs = 1_000L,
                    sizeBytes = 100L,
                ),
            ],
        resumePosition = null,
    )
