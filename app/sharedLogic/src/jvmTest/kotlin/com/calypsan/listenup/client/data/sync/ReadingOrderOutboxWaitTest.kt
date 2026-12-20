package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.data.local.db.PendingHealEntity
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity
import com.calypsan.listenup.client.data.sync.domains.CreateDependency
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder

/**
 * An order made offline and the books and follow queued behind it (#962). The server refuses a book for an
 * order it has never heard of, and a refused op is a lost edit, so those ops wait for the order's own create
 * and share its fate if the server refuses it.
 */
class ReadingOrderOutboxWaitTest :
    FunSpec({
        test("a book isn't sent while its order's create is failing with a server error") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                val outcome = rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro"]
                // Only the create failed: a held book is no failure, and stays queued with its budget whole.
                outcome.retryableFailures shouldBe 1
                outcome.parkedFailures shouldBe 0
                outcome.terminalFailures shouldBe 0
                outcome.remainingDispatchable shouldBe 2
                rig.queued().map { it.failureCount } shouldContainExactly [1, 0]

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro", "create ro", "add e1"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a book isn't sent when the connection returns just after its order's create was parked") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.NetworkUnavailable())
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro"]
                rig.deadLetters().shouldBeEmpty()

                rig.queue.drain()
                rig.queued().shouldBeEmpty()
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("once the create succeeds, the order's books and follow go in the same wave") {
            withOrderRig { rig ->
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("e2", "ro")
                rig.follow("ro")

                rig.queue.drain().sent shouldBe 4

                rig.server.calls shouldContainExactly ["create ro", "add e1", "add e2", "choose ro"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("removing, reordering and following all wait for the create") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                rig.enqueue(OutboxChannels.ReadingOrderBooks, "e1", OpKind.Delete, ReadingOrderBookMutation.Remove("e1", "ro"))
                rig.reorder("ro", ["e2", "e1"])
                rig.follow("ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro"]
                rig.queued().size shouldBe 4
            }
        }

        test("a book queued under an earlier clock than its order waits, then goes in the next wave") {
            withOrderRig { rig ->
                rig.now = 2_000
                rig.makeOrder("ro")
                rig.now = 1_000
                rig.addBook("e1", "ro")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro"]
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add e1"]
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("books stay in order when the create they wait for goes between them") {
            withOrderRig { rig ->
                // One instant can stamp the order and its first book alike, and the tie can put the book first.
                rig.now = 1_000
                rig.addBook("e1", "ro")
                rig.makeOrder("ro")
                rig.addBook("e2", "ro")

                rig.queue.drain().heldBack shouldBe 0
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add e1", "add e2"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a failing create holds back only its own order's ops") {
            withOrderRig { rig ->
                rig.server.orders += "other"
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("x1", "other")
                rig.enqueue(
                    OutboxChannels.ReadingOrderFollows,
                    COSMERE_FOLLOW_ID,
                    OpKind.Upsert,
                    ReadingOrderFollowMutation.Choose("cosmere", ReadingOrderChoiceKind.PUBLICATION),
                )

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add x1", "choose PUBLICATION"]
            }
        }

        test("a queued rename or delete of an order holds nothing back") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Update, ReadingOrderMutation.Rename("New name"))
                rig.server.renameFailure = TransportError.Server5xx(statusCode = 503)
                rig.addBook("e1", "ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["rename ro", "add e1"]
            }
        }

        test("an op whose payload can't be read is sent rather than held, so the sender can judge it") {
            withOrderRig { rig ->
                rig.queue.enqueue(OutboxChannels.ReadingOrderBooks, "e1", OpKind.Create, "not json", RIG_USER)

                rig.queue.drain().retryableFailures shouldBe 1
            }
        }

        test("a refused create takes the order, its books and its follow with it, leaving one dead letter") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                rig.server.follow = publicationFollow(revision = 3)
                rig.db.readingOrderDao().upsert(unsentOrder("ro"))
                rig.db.readingOrderBookDao().upsert(unsentEntry("e1", "ro"))
                rig.db.readingOrderBookDao().upsert(unsentEntry("e2", "ro"))
                rig.db.readingOrderFollowDao().upsert(followOfOrder("ro", revision = 3))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("e2", "ro")
                rig.reorder("ro", ["e2", "e1"])
                rig.follow("ro")
                rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Update, ReadingOrderMutation.Rename("Better name"))

                val outcome = rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro"]
                outcome.terminalFailures shouldBe 1
                outcome.remainingDispatchable shouldBe 0
                rig.deadLetters().map { it.domainName to it.opType } shouldContainExactly
                    [OutboxChannels.ReadingOrders.name to OpKind.Create.wire]
                rig.queue.pendingHeals().mapTo(mutableSetOf()) { it.entity } shouldBe
                    setOf(
                        SentEntityRef("reading_orders", "ro"),
                        SentEntityRef("reading_order_books", "e1"),
                        SentEntityRef("reading_order_books", "e2"),
                        SentEntityRef("reading_order_books", "ro"),
                        SentEntityRef("reading_order_follows", COSMERE_FOLLOW_ID),
                    )

                rig.reconciler.healOwed()

                rig.db
                    .readingOrderDao()
                    .findById("ro")
                    .shouldBeNull()
                rig.db
                    .readingOrderBookDao()
                    .observeLive()
                    .first()
                    .shouldBeEmpty()
                rig.db
                    .readingOrderFollowDao()
                    .findById(COSMERE_FOLLOW_ID)
                    .shouldNotBeNull()
                    .choice shouldBe "PUBLICATION"
                rig.queue.pendingHeals().shouldBeEmpty()
            }
        }

        test("a refused create withdraws nothing of another order") {
            withOrderRig { rig ->
                rig.server.orders += "other"
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("x1", "other")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add x1"]
            }
        }

        test("another user's create for the same order holds nothing back") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.db.pendingOperationV2Dao().insert(strandedOp("stranded", OutboxChannels.ReadingOrders.name, "ro", "{}"))
                rig.addBook("e1", "ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add e1"]
            }
        }

        test("a refused create leaves another user's ops exactly as they were") {
            withOrderRig { rig ->
                val payload =
                    contractJson.encodeToString(
                        ReadingOrderBookMutation.serializer(),
                        ReadingOrderBookMutation.Add("e9", "ro", "b9"),
                    )
                val stranded = strandedOp("stranded", OutboxChannels.ReadingOrderBooks.name, "e9", payload)
                rig.db.pendingOperationV2Dao().insert(stranded)
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                rig.makeOrder("ro")

                rig.queue.drain()

                rig.row("stranded") shouldBe stranded
            }
        }

        test("the end of a wave looks a create up once, however many books wait for it") {
            var lookups = 0
            withOrderRig(
                wrapDao = { dao ->
                    object : PendingOperationV2Dao by dao {
                        override suspend fun opsInSlot(
                            domainName: String,
                            entityId: String,
                            opType: String,
                        ): List<PendingOperationV2Entity> {
                            lookups++
                            return dao.opsInSlot(domainName, entityId, opType)
                        }
                    }
                },
            ) { rig ->
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                for (id in ["e1", "e2", "e3"]) rig.addBook(id, "ro")

                rig.queue.drain().heldBack shouldBe 3

                // One as the first book's turn comes, and one when the wave is over.
                lookups shouldBe 2
            }
        }

        test("every op behind a held one is counted as waiting") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.enqueue(OutboxChannels.ReadingOrderBooks, "e1", OpKind.Delete, ReadingOrderBookMutation.Remove("e1", "ro"))

                rig.queue.drain().heldBack shouldBe 2
            }
        }

        test("another user's op on the same entry isn't counted as waiting") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.db
                    .pendingOperationV2Dao()
                    .insert(strandedOp("stranded", OutboxChannels.ReadingOrderBooks.name, "e1", "{}"))

                rig.queue.drain().heldBack shouldBe 1
            }
        }

        test("a payload its serializer rejects with a plain IllegalArgumentException waits for nothing") {
            val rejecting =
                object : KSerializer<String> by String.serializer() {
                    override fun deserialize(decoder: Decoder): String = throw IllegalArgumentException("blank id")
                }
            val channel =
                OutboxChannel(
                    name = "rejecting",
                    serializer = rejecting,
                    ops = setOf(OpKind.Create),
                    idempotent = true,
                    waitsForCreate = CreateDependency(OutboxChannels.ReadingOrders) { it },
                )

            channel.awaitedCreateId("\"ro\"").shouldBeNull()
        }

        test("the refusal and the withdrawal commit together or not at all") {
            withOrderRig(wrapDao = ::RefusingEntryHeals) { rig ->
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                shouldThrow<IllegalStateException> { rig.queue.drain() }

                rig.deadLetters().shouldBeEmpty()
                rig.queued().map { it.entityId } shouldContainExactly ["ro", "e1"]
                rig.queue.pendingHeals().shouldBeEmpty()
            }
        }

        test("a create whose reply was lost keeps its books waiting, then sends them") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.OutcomeUnknown(), landed = true)
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro"]
                rig.queued().size shouldBe 2

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro", "create ro", "add e1"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a dead-lettered create that landed anyway still gets its books") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.ContractMismatch(detail = "unreadable reply"), landed = true)
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add e1"]
                rig.deadLetters().map { it.entityId } shouldContainExactly ["ro"]
            }
        }

        test("retrying a create that ran out of attempts holds its remaining books again") {
            withOrderRig { rig ->
                repeat(MAX_RETRYABLE_ATTEMPTS + 2) {
                    rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                }
                rig.makeOrder("ro")
                repeat(MAX_RETRYABLE_ATTEMPTS + 1) { rig.queue.drain() }
                rig.queue.retryOp(rig.deadLetters().single().clientOpId)
                rig.addBook("e1", "ro")
                rig.server.calls.clear()

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro"]
                rig.queued().size shouldBe 2
            }
        }

        test("a book isn't added while an earlier removal from its order is still queued") {
            withOrderRig { rig ->
                rig.server.orders += setOf("ro", "other")
                rig.server.entryFailures["remove e1"] = TransportError.Server5xx(statusCode = 503)
                rig.removeBook("e1", "ro")
                rig.addBook("e2", "ro")
                rig.addBook("x1", "other")

                val outcome = rig.queue.drain()

                // Only its own order is held up, and a held add is no reason to start another wave.
                rig.server.calls shouldContainExactly ["remove e1", "add x1"]
                outcome.remainingDispatchable shouldBe outcome.retryableFailures + outcome.heldBack
                rig.queued().map { it.failureCount } shouldContainExactly [1, 0]

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["remove e1", "add x1", "remove e1", "add e2"]
                rig.queued().shouldBeEmpty()
            }
        }

        for ([name, failure] in [
            "meets a server error" to TransportError.Server5xx(statusCode = 503),
            "can't reach the server" to TransportError.NetworkUnavailable(),
        ]) {
            test("books added behind one that $name wait for it, so they keep their order") {
                withOrderRig { rig ->
                    rig.server.orders += "ro"
                    rig.server.entryFailures["add e1"] = failure
                    for (id in ["e1", "e2", "e3"]) rig.addBook(id, "ro")

                    rig.queue.drain().heldBack shouldBe 2
                    rig.server.calls shouldContainExactly ["add e1"]

                    rig.queue.drain()
                    rig.server.calls shouldContainExactly ["add e1", "add e1", "add e2", "add e3"]
                    rig.queued().shouldBeEmpty()
                }
            }
        }

        test("a book isn't added before an earlier rearrangement, which would carry it along") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["reorder ro"] = TransportError.Server5xx(statusCode = 503)
                rig.reorder("ro", ["e2", "e1"])
                rig.addBook("e3", "ro")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["reorder ro"]

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["reorder ro", "reorder ro", "add e3"]
            }
        }

        test("another user's removal from the same order doesn't hold a book back") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                val removal =
                    contractJson.encodeToString(
                        ReadingOrderBookMutation.serializer(),
                        ReadingOrderBookMutation.Remove("e0", "ro"),
                    )
                rig.db
                    .pendingOperationV2Dao()
                    .insert(
                        strandedOp("stranded", OutboxChannels.ReadingOrderBooks.name, "e0", removal)
                            .copy(opType = OpKind.Delete.wire),
                    )
                rig.addBook("e1", "ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add e1"]
            }
        }

        test("what came before is read twice in a wave, however many removals fail and books wait") {
            var payloadsRead = 0
            withOrderRig(
                wrapDao = { dao ->
                    object : PendingOperationV2Dao by dao {
                        override suspend fun queuedPayloadsBefore(
                            domainName: String,
                            opType: String,
                            before: Long,
                            ownerUserId: String?,
                            maxAttempts: Int,
                        ): List<String> =
                            dao
                                .queuedPayloadsBefore(domainName, opType, before, ownerUserId, maxAttempts)
                                .also { payloadsRead += it.size }
                    }
                },
            ) { rig ->
                rig.server.orders += "ro"
                for (id in 1..10) {
                    rig.server.entryFailures["remove old$id"] = TransportError.Server5xx(statusCode = 503)
                    rig.removeBook("old$id", "ro")
                }
                for (id in 1..10) rig.addBook("new$id", "ro")

                rig.queue.drain().heldBack shouldBe 10

                // All ten removals as the first book's turn comes, and again when the wave is over.
                payloadsRead shouldBe 20
            }
        }

        test("a removal the server refuses holds nothing back") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["remove e1"] = ReadingOrderError.NotFound()
                rig.removeBook("e1", "ro")
                rig.addBook("e2", "ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["remove e1", "add e2"]
            }
        }

        test("a removal queued after a book was added doesn't hold the add") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add e1"] = TransportError.Server5xx(statusCode = 503)
                rig.addBook("e1", "ro")
                rig.removeBook("e1", "ro")

                rig.queue.drain()
                rig.queue.drain()
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add e1", "add e1", "remove e1"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a rearrangement waits for the books added before it, so it can place them") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add e1"] = TransportError.Server5xx(statusCode = 503)
                rig.addBook("e1", "ro")
                rig.reorder("ro", ["e1", "e0"])

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["add e1"]

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["add e1", "add e1", "reorder ro"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a removal waits for an earlier rearrangement, so what travels with the removed entry has moved first") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["reorder ro"] = TransportError.Server5xx(statusCode = 503)
                rig.reorder("ro", ["b", "a"])
                rig.removeBook("a", "ro")

                rig.queue.drain().heldBack shouldBe 1
                rig.server.calls shouldContainExactly ["reorder ro"]

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["reorder ro", "reorder ro", "remove a"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a removal doesn't wait for a later rearrangement") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["remove a"] = TransportError.Server5xx(statusCode = 503)
                rig.removeBook("a", "ro")
                rig.reorder("ro", ["c", "b"])

                rig.queue.drain().heldBack shouldBe 0
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["remove a", "reorder ro", "remove a"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("adds, rearrangements and removals that each fail once all go, each in its turn") {
            withOrderRig { rig ->
                val calls = ["add a", "reorder ro", "remove b", "add c", "remove a"]
                rig.server.orders += "ro"
                for (call in calls) rig.server.entryFailures[call] = TransportError.Server5xx(statusCode = 503)
                rig.addBook("a", "ro")
                rig.reorder("ro", ["b", "a"])
                rig.removeBook("b", "ro")
                rig.addBook("c", "ro")
                rig.removeBook("a", "ro")

                repeat(calls.size + 1) { rig.queue.drain() }

                rig.queued().shouldBeEmpty()
                rig.deadLetters().shouldBeEmpty()
                rig.server.calls.filterNot { it == "remove a" } shouldContainExactly
                    calls.dropLast(1).flatMap { call -> [call, call] }
            }
        }

        test("dismissing a queued book that others wait for wakes the outbox, so they go") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add e1"] = TransportError.Server5xx(statusCode = 503)
                val first = rig.addBook("e1", "ro")
                rig.addBook("e2", "ro")
                rig.queue.drain().heldBack shouldBe 1
                val signal = rig.queue.observeEnqueueSignal().value

                rig.queue.dismissOp(first)

                rig.queue.observeEnqueueSignal().value shouldBe signal + 1
                rig.queue.drain()
                rig.server.calls shouldContainExactly ["add e1", "add e2"]
            }
        }

        test("an order made, filled and deleted offline drains clean") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.NetworkUnavailable())
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Delete, ReadingOrderMutation.Delete)

                repeat(3) { rig.queue.drain() }

                rig.server.calls shouldContainExactly ["create ro", "create ro", "add e1", "delete ro"]
                rig.queued().shouldBeEmpty()
                rig.deadLetters().shouldBeEmpty()
            }
        }
    })

/** An op of a user who has signed out, committed after the sweep that should have removed it. */
private fun strandedOp(
    id: String,
    domainName: String,
    entityId: String,
    payload: String,
) = PendingOperationV2Entity(
    clientOpId = id,
    domainName = domainName,
    entityId = entityId,
    opType = OpKind.Create.wire,
    payload = payload,
    enqueuedAt = 1,
    lastAttemptAt = null,
    failureCount = 0,
    lastError = null,
    ownerUserId = "someone-else",
)

/** A disk that fails while the withdrawn book's heal is being stored. */
private class RefusingEntryHeals(
    private val delegate: PendingOperationV2Dao,
) : PendingOperationV2Dao by delegate {
    override suspend fun requestHeal(heal: PendingHealEntity) {
        check(heal.domainName != OutboxChannels.ReadingOrderBooks.name) { "disk full" }
        delegate.requestHeal(heal)
    }
}
