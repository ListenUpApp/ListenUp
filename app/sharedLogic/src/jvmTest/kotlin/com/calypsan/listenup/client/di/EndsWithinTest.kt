package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class EndsWithinTest :
    FunSpec({
        test("work that ends in time is let finish") {
            endsWithin(5.seconds) {} shouldBe true
        }

        test("work that waits for a busy database is stopped") {
            val database = createInMemoryTestDatabase()
            val runner = RoomTransactionRunner(database)
            val scope = CoroutineScope(Dispatchers.Default)
            val nowBusy = CompletableDeferred<Unit>()
            val mayEnd = CompletableDeferred<Unit>()
            try {
                scope.launch {
                    runner.atomically {
                        nowBusy.complete(Unit)
                        mayEnd.await()
                    }
                }
                nowBusy.await()
                val asked = scope.async { endsWithin(100.milliseconds) { runner.atomically {} } }

                withTimeoutOrNull(5.seconds) { asked.await() } shouldBe false
                database.closeAfterCancelling(scope)
            } finally {
                // Not waited for: work that can't be stopped would hang the test instead of failing it.
                mayEnd.complete(Unit)
                scope.cancel()
            }
        }
    })
