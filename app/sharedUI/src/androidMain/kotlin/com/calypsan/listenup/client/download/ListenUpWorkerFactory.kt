package com.calypsan.listenup.client.download

import android.content.Context
import android.os.Build
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.calypsan.listenup.client.diagnostics.JobReasonLogger
import com.calypsan.listenup.client.domain.repository.AdminRepository
import com.calypsan.listenup.client.push.RegistrationDecisionWorker

/**
 * WorkerFactory for injecting dependencies into all ListenUp workers.
 *
 * WorkManager keeps this for the life of the process, so each dependency is asked for when a worker is created and
 * never kept: the worker gets the open profile's. While none is open the work waits ([RetryLaterWorker]). Asking late
 * also means constructing the factory resolves nothing, which it must not before [WorkManager.initialize] has run.
 *
 * Handles creation of:
 * - [BookTransferWorker] — a book's download on Android 11–13
 * - [DownloadWorker] — the retired per-file worker, which drains already-persisted work for one release
 * - [RegistrationDecisionWorker] — Approve/Deny taken from a registration notification
 */
class ListenUpWorkerFactory(
    /** The open profile's book runs, or null while none is open. */
    private val bookTransfers: () -> BookTransfers?,
    /** The open profile's admin calls, for Approve/Deny straight from a registration notification (#1068). */
    private val adminRepository: () -> AdminRepository?,
) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            JobReasonLogger.logPendingReasonsFor(
                context = appContext,
                workSpecId = workerParameters.id.toString(),
                correlationId = workerParameters.id.toString(),
            )
        }
        return when (workerClassName) {
            RegistrationDecisionWorker::class.java.name -> {
                adminRepository()?.let { RegistrationDecisionWorker(appContext, workerParameters, it) }
                    ?: RetryLaterWorker(appContext, workerParameters)
            }

            BookTransferWorker::class.java.name -> {
                bookTransfers()?.let { BookTransferWorker(appContext, workerParameters, it) }
                    ?: RetryLaterWorker(appContext, workerParameters)
            }

            // The per-file worker of earlier releases: drains without a dependency, for one release.
            DownloadWorker::class.java.name -> {
                DownloadWorker(appContext, workerParameters)
            }

            else -> {
                null
            }
        }
    }
}
