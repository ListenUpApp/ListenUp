package com.calypsan.listenup.client.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.DownloadDao
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.DownloadState
import com.calypsan.listenup.client.data.local.db.DownloadStopEventDao
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.repository.BookTransferStore
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A car, a media button or a push can start ListenUp with no screen, and only a screen loads the saved settings. An
 * unfinished download resumes there all the same, so until the listener's choice has been read it must wait for Wi-Fi:
 * someone who allows mobile data loses a little time, where the other way round someone who doesn't would pay for it.
 */
@RunWith(RobolectricTestRunner::class)
class BackgroundStartWifiOnlyTest {
    private val storage =
        mock<SecureStorage>().also { storage ->
            everySuspend { storage.readCredential(any()) } returns null
            everySuspend { storage.read(any()) } returns null
            everySuspend { storage.readCredential("wifi_only_downloads") } returns "false"
        }
    private val settings = SettingsRepositoryImpl(storage, lazyOf(mock<AuthSession>()), allowsFallback = { _, _ -> true })
    private val scheduled = mutableListOf<BookTransferRequest>()

    @Test
    fun `a download resumed before the saved setting is read waits for Wi-Fi`() =
        runTest {
            transfers().resumeAll()

            scheduled.map { it.bookId to it.wifiOnly } shouldBe ["b1" to true]
        }

    @Test
    fun `once the setting is read, a listener who allows mobile data gets it`() =
        runTest {
            settings.initializeLocalPreferences()

            transfers().resumeAll()

            scheduled.map { it.bookId to it.wifiOnly } shouldBe ["b1" to false]
        }

    private fun TestScope.transfers(): BookTransfers {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val downloads =
            mock<DownloadDao>().also { dao ->
                everySuspend { dao.getDownloading() } returns []
                everySuspend { dao.booksWithRunnableFiles(any()) } returns ["b1"]
                everySuspend { dao.getForBook("b1") } returns [unfinishedFile()]
            }
        val store = BookTransferStore(downloads, mock<DownloadStopEventDao>(), mock<TransactionRunner>())
        val registry = BookTransferRegistry()
        val files = DownloadFileManager(context)
        val device = AndroidDownloadDeviceState(context, settings)
        return BookTransfers(
            run =
                BookTransferRun(
                    store = store,
                    repository = mock<DownloadRepository>(),
                    fileManager = files,
                    downloader = mock<AudioFileDownloader>(),
                    registry = registry,
                    errorBus = ErrorBus(),
                    deviceState = device,
                ),
            store = store,
            registry = registry,
            scheduler = recordingScheduler(),
            notifications = mock<DownloadNotifications>(),
            bookDao = mock<BookDao>().also { dao -> everySuspend { dao.getById(any()) } returns null },
            fileManager = files,
            localPreferences = settings,
            networkMonitor = mock<NetworkMonitor>(),
            deviceState = device,
            scope = this,
        )
    }

    private fun recordingScheduler(): BookTransferScheduler =
        object : BookTransferScheduler {
            override val transport = DownloadTransport.UIDT

            override suspend fun schedule(
                request: BookTransferRequest,
                replace: Boolean,
            ): ScheduleResult {
                scheduled += request
                return ScheduleResult.SCHEDULED
            }

            override suspend fun cancel(bookId: String) = error("nothing is cancelled here")

            override suspend fun isScheduled(bookId: String): Boolean = false
        }

    private fun unfinishedFile() =
        DownloadEntity(
            audioFileId = "f1",
            bookId = "b1",
            filename = "f1.mp3",
            fileIndex = 0,
            state = DownloadState.QUEUED,
            localPath = null,
            totalBytes = 100,
            downloadedBytes = 0,
            queuedAt = 0,
            startedAt = null,
            completedAt = null,
            errorMessage = null,
        )
}
