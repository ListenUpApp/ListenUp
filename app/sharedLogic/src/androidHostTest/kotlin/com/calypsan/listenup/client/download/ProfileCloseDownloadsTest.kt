package com.calypsan.listenup.client.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode.Companion.not
import dev.mokkery.verifySuspend
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Closing a profile stops its downloads for a reason that isn't the listener's: they carry on when it is opened again,
 * and the next person sees no trace of them.
 */
@RunWith(RobolectricTestRunner::class)
class ProfileCloseDownloadsTest {
    private val registry = BookTransferRegistry()
    private val cancelled = mutableListOf<String>()
    private var onCancel: suspend (String) -> Unit = {}
    private val notifications = mock<DownloadNotifications>(MockMode.autoUnit)
    private val downloads =
        mock<DownloadDao>().also { dao -> everySuspend { dao.booksWithRunnableFiles(any()) } returns ["waiting"] }

    @Test
    fun `running and waiting books are stopped as a closed profile, never as paused`() =
        runTest {
            val run = registry.register("running")
            var recorded: DownloadStopReason? = null
            onCancel = { bookId ->
                if (bookId == "running") {
                    recorded = registry.expectedStopOf(run)
                    registry.unregister(run)
                }
            }

            transfers().haltAll()

            cancelled shouldBe ["running", "waiting"]
            recorded shouldBe DownloadStopReason.PROFILE_CLOSED
            verifySuspend(not) { val _ = downloads.pauseBookForUser(any()) }
            verify { notifications.cancelActive() }
            verify { notifications.clearHeld() }
        }

    @Test
    fun `it returns only once the run has recorded its stop`() =
        runTest {
            val run = registry.register("running")
            onCancel = { bookId ->
                if (bookId == "running") {
                    launch {
                        delay(500)
                        registry.unregister(run)
                    }
                }
            }

            transfers().haltAll()

            registry.runningBooks() shouldBe emptySet()
        }

    @Test
    fun `a run that never ends doesn't hold the switch for ever`() =
        runTest {
            val _ = registry.register("stuck")

            transfers().haltAll()

            currentTime shouldBe 2_000
        }

    @Test
    fun `a closed profile's download says nothing to the next person`() {
        BookTransferEnd(outcome = null, appStop = DownloadStopReason.PROFILE_CLOSED).announcesWait shouldBe false
    }

    private fun TestScope.transfers(): BookTransfers {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings =
            SettingsRepositoryImpl(mock<SecureStorage>(), lazyOf(mock<AuthSession>()), allowsFallback = { _, _ -> true })
        val store = BookTransferStore(downloads, mock<DownloadStopEventDao>(), mock<TransactionRunner>())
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
            notifications = notifications,
            bookDao = mock<BookDao>(),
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
            ): ScheduleResult = error("nothing is scheduled here")

            override suspend fun cancel(bookId: String) {
                cancelled += bookId
                onCancel(bookId)
            }

            override suspend fun isScheduled(bookId: String): Boolean = false
        }
}
