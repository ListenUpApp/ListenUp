package com.calypsan.listenup.client.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.calypsan.listenup.client.data.local.db.AudioFileDao
import com.calypsan.listenup.client.data.local.db.AudioFileLocalPath
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.DownloadDao
import com.calypsan.listenup.client.data.local.db.DownloadStopEventDao
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.repository.BookTransferStore
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Android looks at the files themselves, at start-up and at play, before it calls a download finished. */
@RunWith(RobolectricTestRunner::class)
class DownloadManagerCutShortTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val files = DownloadFileManager(context)
    private val whole = saved("whole", bytes = 50)
    private val cut = saved("cut", bytes = 33)
    private val released = mutableListOf<String>()

    private val downloads =
        mock<DownloadDao>().also { dao ->
            val rows = [whole, cut]
            everySuspend { dao.getLocalPaths(any()) } returns rows
            everySuspend { dao.getRefetchableLocalPaths() } returns rows
            everySuspend { dao.releaseCutShort(any()) } calls { [id: String] ->
                released += id
                1
            }
            everySuspend { dao.getIncomplete() } returns []
            every { dao.observeAll() } returns flowOf([])
        }

    @Test
    fun `playing a book leaves the file that was cut short to be streamed`() =
        runTest {
            manager().getLocalPaths(["whole", "cut"]) shouldBe mapOf("whole" to whole.localPath)

            released shouldBe ["cut"]
        }

    @Test
    fun `asking for the one file cut short finds nothing`() =
        runTest {
            manager().getLocalPath("cut") shouldBe null
        }

    @Test
    fun `starting the app releases the file that was cut short and only that one`() =
        runTest {
            manager().resumeIncompleteDownloads()

            released shouldBe ["cut"]
            File(whole.localPath.orEmpty()).length() shouldBe 50
        }

    private fun saved(
        id: String,
        bytes: Int,
    ): AudioFileLocalPath {
        val path = files.getAudioFilePath("b1", id, "$id.m4b", isTemp = false).toString()
        File(path).writeBytes(ByteArray(bytes))
        return AudioFileLocalPath(audioFileId = id, localPath = path, totalBytes = 50, librarySize = 50)
    }

    private fun TestScope.manager(): DownloadManager {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val repository =
            mock<DownloadRepository>().also { repository ->
                everySuspend { repository.getLocalPaths(any()) } returns
                    mapOf("whole" to whole.localPath.orEmpty(), "cut" to cut.localPath.orEmpty())
            }
        return DownloadManager(
            downloadDao = downloads,
            bookDao = mock<BookDao>(),
            audioFileDao = mock<AudioFileDao>(),
            workManager = WorkManager.getInstance(context),
            fileManager = files,
            downloadRepository = repository,
            transactionRunner = mock<TransactionRunner>(),
            errorBus = ErrorBus(),
            transfers = transfers(repository),
        )
    }

    private fun TestScope.transfers(repository: DownloadRepository): BookTransfers {
        val settings =
            SettingsRepositoryImpl(mock<SecureStorage>(), lazyOf(mock<AuthSession>()), allowsFallback = { _, _ -> true })
        val store = BookTransferStore(downloads, mock<DownloadStopEventDao>(), mock<TransactionRunner>())
        val registry = BookTransferRegistry()
        val device = AndroidDownloadDeviceState(context, settings)
        return BookTransfers(
            run =
                BookTransferRun(
                    store = store,
                    repository = repository,
                    fileManager = files,
                    downloader = mock<AudioFileDownloader>(),
                    registry = registry,
                    errorBus = ErrorBus(),
                    deviceState = device,
                ),
            store = store,
            registry = registry,
            scheduler = bookTransferSchedulerFor(context),
            notifications = mock<DownloadNotifications>(),
            bookDao = mock<BookDao>(),
            fileManager = files,
            localPreferences = settings,
            networkMonitor = mock<NetworkMonitor>(),
            deviceState = device,
            scope = this,
        )
    }
}
