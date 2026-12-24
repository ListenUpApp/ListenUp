package com.calypsan.listenup.client.download

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldNotBe

/**
 * Verifies that constructing [ListenUpWorkerFactory] does not force any of its
 * dependencies.
 *
 * This pins the fix for the WorkManager init-ordering crash: before the fix,
 * constructing the factory at DI-resolution time would eagerly resolve the download graph
 * (BookTransfers → its scheduler → WorkManager.getInstance()), which threw
 * because WorkManager.initialize() had not yet been called.  Now each is a function,
 * not called until [WorkerFactory.createWorker]
 * runs at job-dispatch time.
 */
class ListenUpWorkerFactoryLazyTest :
    FunSpec({
        // Asking for either dep throws, so construction succeeds only if it asks for neither.
        test("constructing ListenUpWorkerFactory does not force any dependency") {
            val factory =
                ListenUpWorkerFactory(
                    bookTransfers = { error("bookTransfers forced at construction") },
                    adminRepository = { error("adminRepository forced at construction") },
                )
            // If we reach here, no dep was forced — the factory was safely constructed.
            factory shouldNotBe null
        }
    })
