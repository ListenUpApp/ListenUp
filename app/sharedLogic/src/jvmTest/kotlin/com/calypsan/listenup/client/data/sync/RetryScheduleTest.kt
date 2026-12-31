package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** How long a failed op waits, and what a wave does with one that is still waiting. */
class RetryScheduleTest :
    FunSpec({
        test("an op that never failed is due at once") {
            RetrySchedule([10.seconds]).waitLeft(op(failureCount = 0, lastAttemptAt = 1_000), nowMillis = 1_000) shouldBe
                Duration.ZERO
        }

        test("each failure makes the wait longer, the last wait stands for any after it, and time passing shortens it") {
            val schedule = RetrySchedule([2.seconds, 10.seconds])

            schedule.waitLeft(op(failureCount = 1, lastAttemptAt = 1_000), nowMillis = 1_000) shouldBe 2.seconds
            schedule.waitLeft(op(failureCount = 2, lastAttemptAt = 1_000), nowMillis = 1_000) shouldBe 10.seconds
            schedule.waitLeft(op(failureCount = 3, lastAttemptAt = 1_000), nowMillis = 1_000) shouldBe 10.seconds
            schedule.waitLeft(op(failureCount = 2, lastAttemptAt = 1_000), nowMillis = 5_000) shouldBe 6.seconds
            schedule.waitLeft(op(failureCount = 2, lastAttemptAt = 1_000), nowMillis = 60_000) shouldBe Duration.ZERO
        }

        test("a clock set back doesn't leave an op waiting for it to catch up") {
            RetrySchedule([10.seconds]).waitLeft(op(failureCount = 1, lastAttemptAt = 9_000_000), nowMillis = 1_000) shouldBe
                Duration.ZERO
        }

        test("the app's own waits outlast half an hour of errors before an op is given up") {
            val schedule = RetrySchedule()
            val inAll =
                (1..MAX_RETRYABLE_ATTEMPTS).fold(Duration.ZERO) { sum, failures ->
                    sum + schedule.waitLeft(op(failureCount = failures, lastAttemptAt = 0), nowMillis = 0)
                }

            inAll shouldBeGreaterThan 30.minutes
        }

        test("a wave passes over an op that is waiting, and what is behind it, but nothing else") {
            withFailingQueue { rig ->
                rig.edit("t1")
                rig.edit("t1")
                rig.queue.drain().retryableFailures shouldBe 1
                rig.edit("t2")
                rig.sent.clear()

                val outcome = rig.queue.drain()

                rig.sent shouldContainExactly ["t2"]
                outcome.waiting shouldBe 1
                outcome.remainingDispatchable shouldBe 3
                rig.queue.observeNextRetry().first() shouldBe 2.seconds
            }
        }

        test("an op tried ahead of its wait costs no attempt when it fails, and its wait goes on") {
            withFailingQueue { rig ->
                rig.edit("t1")
                rig.queue.drain()
                rig.now += 1_500

                rig.queue.drain(ignoringWaits = true).retryableFailures shouldBe 1

                rig.failures() shouldContainExactly [1]
                rig.queue.observeNextRetry().first() shouldBe 2.seconds - 1.5.seconds
                rig.now += 500
                rig.queue.drain()
                rig.failures() shouldContainExactly [2]
                rig.queue.observeNextRetry().first() shouldBe 10.seconds
            }
        }

        test("a new edit tries the older one of the same thing at once, which goes first and pays nothing for failing") {
            withFailingQueue { rig ->
                rig.edit("t1")
                rig.edit("t2")
                rig.queue.drain()
                rig.sent.clear()

                rig.edit("t1")
                rig.queue.drain()
                rig.queue.drain()

                rig.sent shouldContainExactly ["t1"]
                rig.failures() shouldContainExactly [1, 1, 0]
            }
        }

        test("an op tried ahead of its wait that gets no answer goes on waiting as before") {
            withFailingQueue { rig ->
                rig.edit("t1")
                rig.queue.drain()
                rig.now += 1_500
                rig.error = TransportError.NetworkUnavailable()

                rig.queue.drain(ignoringWaits = true).parkedFailures shouldBe 1

                rig.queue.observeNextRetry().first() shouldBe 2.seconds - 1.5.seconds
                rig.now += 500
                rig.queue.drain().waiting shouldBe 0
            }
        }

        test("an op that was due and gets no answer stays due, and is timed again in a minute") {
            withFailingQueue { rig ->
                rig.edit("t1")
                rig.queue.drain()
                rig.now += 2_000
                rig.error = TransportError.NetworkUnavailable()

                rig.queue.drain().parkedFailures shouldBe 1

                rig.failures() shouldContainExactly [1]
                rig.queue.observeNextRetry().first() shouldBe 1.minutes
                rig.queue.drain().waiting shouldBe 0
            }
        }

        test("a queue built over the same database goes on with the waits of the one before it") {
            withFailingQueue { rig ->
                rig.edit("t1")
                rig.queue.drain()
                rig.sent.clear()

                val next = rig.newQueue()
                next.drain().waiting shouldBe 1
                rig.sent.shouldBeEmpty()

                rig.now += 2_000
                next.drain().waiting shouldBe 0
                rig.sent shouldContainExactly ["t1"]
            }
        }

        test("nothing is timed for an op the server never answered, nor for one that has been given up") {
            withFailingQueue { rig ->
                rig.error = TransportError.NetworkUnavailable()
                rig.edit("t1")
                rig.queue.drain()
                rig.queue.observeNextRetry().first() shouldBe null

                rig.error = TransportError.Server5xx(statusCode = 503)
                repeat(MAX_RETRYABLE_ATTEMPTS + 1) {
                    rig.queue.drain()
                    rig.now += 60_000
                }
                rig.queue
                    .observeFailedOperations()
                    .first()
                    .map { it.entityId } shouldContainExactly ["t1"]
                rig.queue.observeNextRetry().first() shouldBe null
            }
        }
    })

private fun op(
    failureCount: Int,
    lastAttemptAt: Long,
) = PendingOperationV2Entity(
    clientOpId = "op",
    domainName = "tags",
    entityId = "t1",
    opType = OpKind.Update.wire,
    payload = "{}",
    enqueuedAt = 0,
    lastAttemptAt = lastAttemptAt,
    failureCount = failureCount,
    lastError = null,
    ownerUserId = "u1",
)

/** A queue whose server answers everything with [error], on a clock that only the test moves. */
private class FailingQueueRig(
    private val db: ListenUpDatabase,
) {
    var now = 1_000L
    var error: TransportError = TransportError.Server5xx(statusCode = 503)
    val sent = mutableListOf<String>()
    val queue = newQueue()

    fun newQueue() =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { op ->
                sent += op.entityId
                AppResult.Failure(error)
            },
            nowMillis = { now },
            retrySchedule = RetrySchedule([2.seconds, 10.seconds]),
        )

    suspend fun edit(tagId: String) {
        val _ = queue.enqueue(OutboxChannels.Tags, tagId, OpKind.Update, "{}", ownerUserId = "u1")
    }

    suspend fun failures(): List<Int> =
        db
            .pendingOperationV2Dao()
            .observePending()
            .first()
            .map { it.failureCount }
}

private fun withFailingQueue(block: suspend (FailingQueueRig) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            block(FailingQueueRig(db))
        } finally {
            db.close()
        }
    }
