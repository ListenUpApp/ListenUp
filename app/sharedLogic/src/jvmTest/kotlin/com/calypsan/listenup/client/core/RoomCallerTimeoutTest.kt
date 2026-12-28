package com.calypsan.listenup.client.core

import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What Room itself does when its caller's time is up while another writer holds the database. */
class RoomCallerTimeoutTest :
    FunSpec({
        test("Room still needs endsWithin: it goes on waiting when its caller's own time is up") {
            withBusyDatabase { runner, scope, _ ->
                // A slow machine can run out of the short limits before Room even waits, so only the longest one decides.
                val honoursTimeout = CALLER_LIMITS.all { limit -> scope.givesUpAt(limit, runner) }

                withClue("Room now honours the caller's timeout: remove endsWithin and resultWithin, and go back to withTimeout") {
                    honoursTimeout shouldBe false
                }
            }
        }

        test("endsWithin stops a call that waits for the database, which can be written again afterwards") {
            withBusyDatabase { runner, scope, release ->
                val asked = scope.async { endsWithin(100.milliseconds) { runner.atomically {} } }
                withTimeoutOrNull(ENOUGH) { asked.await() } shouldBe false

                release()
                val next = scope.async { runner.atomically { "written" } }
                withTimeoutOrNull(ENOUGH) { next.await() } shouldBe "written"
            }
        }
    })

private val CALLER_LIMITS = [250.milliseconds, 1.seconds, 4.seconds]

/** Far longer than any of these calls needs, so that a slow machine is not taken for one that hangs. */
private val ENOUGH = 30.seconds

/** Runs [spec] while another writer holds the database, until the spec releases it. Never waits for what can't be stopped. */
private suspend fun withBusyDatabase(spec: suspend (runner: TransactionRunner, scope: CoroutineScope, release: () -> Unit) -> Unit) {
    val database: ListenUpDatabase = createInMemoryTestDatabase()
    val runner = RoomTransactionRunner(database)
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    val nowBusy = CompletableDeferred<Unit>()
    val mayEnd = CompletableDeferred<Unit>()
    try {
        val writer =
            scope.async {
                runner.atomically {
                    nowBusy.complete(Unit)
                    mayEnd.await()
                }
            }
        // A writer that fails to start says why here, at once.
        writer.invokeOnCompletion { failure -> if (failure != null) nowBusy.completeExceptionally(failure) }
        withTimeout(ENOUGH) { nowBusy.await() }
        spec(runner, scope) { mayEnd.complete(Unit) }
        mayEnd.complete(Unit)
        withTimeoutOrNull(ENOUGH) { database.closeAfterCancelling(scope) }
    } finally {
        mayEnd.complete(Unit)
        scope.cancel()
    }
}

/** Whether a write that waits for the database ends once a `withTimeout` of [limit] around it is up. */
private suspend fun CoroutineScope.givesUpAt(
    limit: Duration,
    runner: TransactionRunner,
): Boolean {
    val waits = EndsEndlessWait()
    val call = async(waits) { withTimeoutOrNull(limit) { runner.atomically {} } }
    val hasEnded = withTimeoutOrNull(ENOUGH) { call.join() } != null
    return hasEnded && !waits.isEndless
}

/**
 * Ends Room's endless wait, which nothing else can: it would keep a processor busy, and the log filling, for the rest of
 * the test run. Room names the waiting coroutine each time it logs a wait that timed out, so this one fails to be named
 * once it has been asked for more often than a Room that gives up would.
 */
private class EndsEndlessWait : AbstractCoroutineContextElement(EndsEndlessWait) {
    private val timesNamed = AtomicInteger()

    val isEndless: Boolean get() = timesNamed.get() >= ENDLESS

    override fun toString(): String {
        check(timesNamed.incrementAndGet() < ENDLESS) { "Room went on waiting after its caller's time was up" }
        return "a caller with a time limit"
    }

    companion object : CoroutineContext.Key<EndsEndlessWait> {
        private const val ENDLESS = 3
    }
}
