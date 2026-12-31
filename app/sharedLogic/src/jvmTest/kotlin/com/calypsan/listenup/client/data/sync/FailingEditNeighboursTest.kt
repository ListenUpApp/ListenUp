package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** What one edit that the server always answers with an error does to the edits around it, with the app's own waits. */
class FailingEditNeighboursTest :
    FunSpec({
        test("a book's failing edit holds back neither the listener's place in it nor its rating or tags") {
            withTroubledEdit { rig ->
                rig.queue("failing", OutboxChannels.Books, OpKind.Update)
                rig.outbox.drain()
                rig.taken.clear()

                rig.queue("place", OutboxChannels.Positions, OpKind.Upsert)
                rig.queue("rating", OutboxChannels.BookRatings, OpKind.Upsert)
                rig.queue("tag", OutboxChannels.BookTags, OpKind.Create)
                rig.outbox.drain()

                rig.taken shouldContainExactly ["place", "rating", "tag"]
            }
        }

        test("a book's failing edit holds back a later edit of the same book until it is given up, 36 minutes on") {
            withTroubledEdit { rig ->
                rig.queue("failing", OutboxChannels.Books, OpKind.Update)
                rig.queue("later", OutboxChannels.Books, OpKind.Update)

                val held = rig.drainUntilDone()

                held shouldBe 36.minutes + 12.seconds
                rig.taken shouldContainExactly ["later"]
                rig.givenUp() shouldContainExactly ["failing"]
            }
        }

        test("a failing place never holds back a newer one, which replaces it") {
            withTroubledEdit { rig ->
                rig.queue("failing", OutboxChannels.Positions, OpKind.Upsert)
                rig.outbox.drain()

                rig.queue("newer place", OutboxChannels.Positions, OpKind.Upsert, coalesce = true)
                rig.outbox.drain()

                rig.taken shouldContainExactly ["newer place"]
                rig.givenUp().shouldBeEmpty()
            }
        }

        test("a newer place takes a given-up one off the list, so nobody can send the old one over it") {
            withTroubledEdit { rig ->
                rig.queue("failing", OutboxChannels.Positions, OpKind.Upsert, coalesce = true)
                val _ = rig.drainUntilDone()
                rig.givenUp() shouldContainExactly ["failing"]

                rig.queue("newer place", OutboxChannels.Positions, OpKind.Upsert, coalesce = true)
                rig.outbox.drain()

                rig.taken shouldContainExactly ["newer place"]
                rig.givenUp().shouldBeEmpty()
            }
        }

        test("an edit that was given up stays in the list across restarts of the app, for thirty days") {
            withTroubledEdit { rig ->
                rig.queue("failing", OutboxChannels.Books, OpKind.Update)
                val _ = rig.drainUntilDone()

                rig.now += 29.days.inWholeMilliseconds
                rig.restart()
                rig.outbox.drain()
                rig.givenUp() shouldContainExactly ["failing"]

                rig.now += 2.days.inWholeMilliseconds
                rig.outbox.drain()
                rig.givenUp().shouldBeEmpty()
            }
        }
    })

/** The outbox of one book on a clock the test moves. The server takes every edit but the one called "failing". */
private class TroubledEditRig(
    private val db: ListenUpDatabase,
) {
    var now = 1_000L

    /** The edits the server took, by name. */
    val taken = mutableListOf<String>()
    var outbox = newOutbox()
        private set

    private fun newOutbox() =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { op ->
                if (op.payload == "failing") {
                    AppResult.Failure(TransportError.Server5xx(statusCode = 500))
                } else {
                    taken += op.payload
                    AppResult.Success(Unit)
                }
            },
            nowMillis = { now },
        )

    fun restart() {
        outbox = newOutbox()
    }

    suspend fun queue(
        name: String,
        channel: OutboxChannel<*>,
        op: OpKind,
        coalesce: Boolean = false,
    ) {
        // The outbox goes by age, so no two edits are made at the same moment.
        now++
        val _ = outbox.enqueue(channel, entityId = "b1", op = op, payload = name, ownerUserId = "u1", coalesce = coalesce)
    }

    /** Drains each time an op is due, as the engine does, until none is waiting. Returns how long that took. */
    suspend fun drainUntilDone(): Duration {
        var passed = Duration.ZERO
        while (true) {
            do {
                val outcome = outbox.drain()
            } while (outcome.madeProgress)
            val wait = outbox.observeNextRetry().first() ?: return passed
            passed += wait
            now += wait.inWholeMilliseconds
        }
    }

    suspend fun givenUp(): List<String> = outbox.observeFailedOperations().first().map { it.payload }
}

private fun withTroubledEdit(block: suspend (TroubledEditRig) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            block(TroubledEditRig(db))
        } finally {
            db.close()
        }
    }
