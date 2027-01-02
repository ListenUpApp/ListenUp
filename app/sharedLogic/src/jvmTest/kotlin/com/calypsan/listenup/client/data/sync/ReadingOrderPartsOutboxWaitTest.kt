package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.ReadingOrderPartMutation
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds

private val UNAVAILABLE = TransportError.Server5xx(statusCode = 503)

/**
 * Whole books and parts of books of one reading order are queued on two channels, and share one sequence on the
 * server (#1728). So they wait for each other as entries on one channel do, and a mark waits for its part.
 */
class ReadingOrderPartsOutboxWaitTest :
    FunSpec({
        test("a book and parts added together go out in the order they were added, though one is held up") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = UNAVAILABLE
                rig.addBook("e1", "ro")
                rig.addPart("p1", "ro")
                rig.addPart("p2", "ro")
                rig.addBook("e2", "ro")

                rig.queue.drain().heldBack shouldBe 2
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add e1", "add part p1", "add part p1", "add part p2", "add e2"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a part waits for the book added before it") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add e1"] = UNAVAILABLE
                rig.addBook("e1", "ro")
                rig.addPart("p1", "ro")

                rig.queue.drain()
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add e1", "add e1", "add part p1"]
            }
        }

        test("a reorder waits for the parts put in or put back before it") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = UNAVAILABLE
                rig.addPart("p1", "ro")
                rig.reorder("ro", ["p1", "e1"])

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["add part p1"]
                rig.queue.drain()

                rig.server.entryFailures["restore part p2"] = UNAVAILABLE
                rig.restorePart("p2", "ro")
                rig.reorder("ro", ["p2", "p1", "e1"])
                rig.queue.drain()
                rig.queue.drain()

                rig.server.calls shouldContainExactly
                    ["add part p1", "add part p1", "reorder ro", "restore part p2", "restore part p2", "reorder ro"]
            }
        }

        test("taking a part out, adding one and putting one back wait for an earlier reorder") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["reorder ro"] = UNAVAILABLE
                rig.reorder("ro", ["p1", "e1"])
                rig.removePart("p1", "ro")
                rig.addPart("p2", "ro")
                rig.restorePart("p3", "ro")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["reorder ro"]
                rig.queue.drain()

                rig.server.calls shouldContainExactly
                    ["reorder ro", "reorder ro", "remove part p1", "add part p2", "restore part p3"]
            }
        }

        test("entries on both channels queued in one instant keep the order they were queued in") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = UNAVAILABLE
                rig.addAtOnce(OutboxChannels.ReadingOrderParts, "p1", ReadingOrderPartMutation.Add("p1", "ro", rigPart("p1")))
                rig.addAtOnce(OutboxChannels.ReadingOrderBooks, "e1", ReadingOrderBookMutation.Add("e1", "ro", "book-e1"))
                rig.addAtOnce(OutboxChannels.ReadingOrderParts, "p2", ReadingOrderPartMutation.Add("p2", "ro", rigPart("p2")))

                rig.queue.drain()
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add part p1", "add part p1", "add e1", "add part p2"]
            }
        }

        test("a failing part holds back only its own order's entries") {
            withOrderRig { rig ->
                rig.server.orders += listOf("ro", "other")
                rig.server.entryFailures["add part p1"] = UNAVAILABLE
                rig.addPart("p1", "ro")
                rig.addBook("e1", "ro")
                rig.addBook("x1", "other")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add part p1", "add x1"]
            }
        }

        test("a refused part lets the entries behind it go") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = ReadingOrderError.InvalidInput()
                rig.addPart("p1", "ro")
                rig.addBook("e1", "ro")
                rig.reorder("ro", ["e1", "p1"])

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add part p1", "add e1", "reorder ro"]
                rig.deadLetters().map { it.entityId } shouldContainExactly ["p1"]
            }
        }

        test("a mark waits for its part's add, and for the part to be put back") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = UNAVAILABLE
                rig.addPart("p1", "ro")
                rig.markPart("p1")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["add part p1"]
                rig.queue.drain()
                rig.server.calls shouldContainExactly ["add part p1", "add part p1", "mark p1"]

                rig.server.calls.clear()
                rig.removePart("p1", "ro")
                rig.restorePart("p1", "ro")
                rig.markPart("p1")
                repeat(3) { rig.queue.drain() }

                rig.server.calls shouldContainExactly ["remove part p1", "restore part p1", "mark p1"]
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("a mark waits for nothing queued about its part later") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.parts += "p1"
                rig.server.entryFailures["remove part p1"] = UNAVAILABLE
                rig.markPart("p1")
                rig.removePart("p1", "ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["mark p1", "remove part p1"]
            }
        }

        test("a refused part takes the mark made on it with it, leaving one dead letter and nothing on this device") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = ReadingOrderError.InvalidInput()
                rig.db.readingOrderPartDao().upsert(unsentPart("p1", "ro"))
                rig.db.readingOrderPartMarkDao().upsert(unsentMark("p1"))
                rig.addPart("p1", "ro")
                rig.markPart("p1")

                rig.wave()
                rig.reconciler.healOwed()

                rig.server.calls shouldContainExactly ["add part p1"]
                rig.deadLetters().map { it.entityId } shouldContainExactly ["p1"]
                rig.db
                    .readingOrderPartDao()
                    .findById("p1")
                    .shouldBeNull()
                rig.db
                    .readingOrderPartMarkDao()
                    .findById("$RIG_USER:p1")
                    .shouldBeNull()
            }
        }

        test("a refused order takes its parts and the marks on them with it, and Retry sends them all") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                rig.db.readingOrderDao().upsert(unsentOrder("ro"))
                rig.db.readingOrderPartDao().upsert(unsentPart("p1", "ro"))
                rig.db.readingOrderPartMarkDao().upsert(unsentMark("p1"))
                val create = rig.makeOrder("ro")
                rig.addPart("p1", "ro")
                rig.markPart("p1")

                rig.wave()
                rig.reconciler.healOwed()

                rig.server.calls shouldContainExactly ["create ro"]
                rig.deadLetters().map { it.entityId } shouldContainExactly ["ro"]
                rig.db
                    .readingOrderPartDao()
                    .findById("p1")
                    .shouldBeNull()
                rig.db
                    .readingOrderPartMarkDao()
                    .findById("$RIG_USER:p1")
                    .shouldBeNull()

                rig.queue.retryOp(create)
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "create ro", "add part p1", "mark p1"]
            }
        }

        test("a refused reorder or order delete re-reads the parts it moved or took, by the order") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["reorder ro"] = ReadingOrderError.NotFound()
                rig.reorder("ro", ["p1", "e1"])
                rig.queue.drain()

                rig.queue.pendingHeals().mapTo(mutableSetOf()) { it.entity } shouldBe
                    setOf(SentEntityRef("reading_order_books", "ro"), SentEntityRef("reading_order_parts", "ro"))
                rig.queue.pendingHeals().forEach { rig.queue.settleHeal(it) }

                rig.server.deleteFailure = ReadingOrderError.InvalidInput()
                rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Delete, ReadingOrderMutation.Delete)
                rig.queue.drain()

                rig.queue
                    .pendingHeals()
                    .map { it.entity }
                    .filter { it.domainName == "reading_order_parts" } shouldBe
                    [SentEntityRef("reading_order_parts", "ro")]
            }
        }

        test("a refused order delete re-reads the marks on its parts") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.deleteFailure = ReadingOrderError.InvalidInput()
                rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Delete, ReadingOrderMutation.Delete)

                rig.queue.drain()

                rig.queue
                    .pendingHeals()
                    .map { it.entity }
                    .filter { it.domainName == "reading_order_part_marks" } shouldBe
                    [SentEntityRef("reading_order_part_marks", "ro")]
            }
        }

        // ── A book split into parts ─────────────────────────────────────────────

        test("a split book goes only once the server has every part, however long one takes") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = UNAVAILABLE
                rig.splitBook()

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["add part p1"]
                rig.queue.drain()

                rig.server.calls shouldContainExactly
                    ["add part p1", "add part p1", "add part p2", "remove e1", "reorder ro"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a new order, its stories and a mark wait out a failure for as long as the app does, and then all go") {
            withOrderRig(retrySchedule = RetrySchedule()) { rig ->
                rig.server.createFailures += CreateFailure(UNAVAILABLE)
                rig.server.entryFailures["add part p1"] = UNAVAILABLE
                rig.makeOrder("ro")
                rig.addPart("p1", "ro")
                rig.addPart("p2", "ro")
                rig.markPart("p2")

                rig.queue.drain()
                // Something else wakes the queue long before the order is due again.
                rig.now += 1.seconds.inWholeMilliseconds
                rig.queue.drain().waiting shouldBe 1
                rig.server.calls shouldContainExactly ["create ro"]

                rig.now += 2.seconds.inWholeMilliseconds
                rig.queue.drain()
                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro", "create ro", "add part p1"]

                rig.now += 2.seconds.inWholeMilliseconds
                rig.queue.drain()
                rig.server.calls.drop(3) shouldContainExactly ["add part p1", "add part p2", "mark p2"]
                rig.queued().shouldBeEmpty()
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("a split book stays when a part is refused; the reorder still goes") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p2"] = ReadingOrderError.InvalidInput()
                rig.splitBook()

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add part p1", "add part p2", "reorder ro"]
                rig.queued().shouldBeEmpty()
                rig.deadLetters().map { it.entityId } shouldContainExactly ["p2"]
                rig.queue.pendingHeals().map { it.entity } shouldContain SentEntityRef("reading_order_books", "e1")
            }
        }

        test("a split book stays, too, when nobody knows whether a part arrived") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = TransportError.DataMalformed(detail = "cut short")
                rig.splitBook()

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add part p1", "add part p2", "reorder ro"]
                rig.deadLetters().map { it.entityId } shouldContainExactly ["p1"]
            }
        }

        test("with two parts refused, the split book goes once Retry has delivered both") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = ReadingOrderError.InvalidInput()
                rig.server.entryFailures["add part p2"] = ReadingOrderError.InvalidInput()
                rig.splitBook()
                rig.queue.drain()
                val [first, second] = rig.deadLetters().map { it.clientOpId }
                rig.server.calls.clear()

                rig.queue.retryOp(first)
                repeat(2) { rig.queue.drain() }
                rig.server.calls shouldContainExactly ["add part p1"]
                rig.deadLetters().map { it.clientOpId } shouldContainExactly [second]

                rig.queue.retryOp(second)
                repeat(2) { rig.queue.drain() }
                rig.server.calls shouldContainExactly ["add part p1", "add part p2", "remove e1"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("letting go of one refused part keeps the split book for good") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = ReadingOrderError.InvalidInput()
                rig.server.entryFailures["add part p2"] = ReadingOrderError.InvalidInput()
                val removal = rig.splitBook()
                rig.queue.drain()
                val [first, second] = rig.deadLetters().map { it.clientOpId }

                rig.queue.dismissOp(second)
                rig.queue.retryOp(first)
                repeat(2) { rig.queue.drain() }

                rig.server.calls
                    .filter { "remove" in it }
                    .shouldBeEmpty()
                rig.row(removal).shouldBeNull()
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("a refused part too old to keep lets go of the split book's removal, even if Retry delivers the other") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.server.entryFailures["add part p1"] = ReadingOrderError.InvalidInput()
                rig.server.entryFailures["add part p2"] = ReadingOrderError.InvalidInput()
                val removal = rig.splitBook()
                rig.queue.drain()
                val first = rig.deadLetters().first { it.entityId == "p1" }.clientOpId

                rig.now += DEAD_LETTER_RETENTION_MILLIS / 2
                rig.server.entryFailures["add part p1"] = ReadingOrderError.InvalidInput()
                rig.queue.retryOp(first)
                rig.queue.drain()
                rig.now += DEAD_LETTER_RETENTION_MILLIS * 3 / 4
                rig.queue.drain()
                rig.deadLetters().map { it.entityId } shouldContainExactly ["p1"]

                rig.queue.retryOp(first)
                repeat(2) { rig.queue.drain() }

                rig.server.calls.last() shouldBe "add part p1"
                rig.server.calls
                    .filter { "remove" in it }
                    .shouldBeEmpty()
                rig.row(removal).shouldBeNull()
            }
        }

        test("letting go of a part before it was sent keeps the split book too") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                rig.splitBook()
                val add = rig.queued().first { it.entityId == "p2" }

                rig.queue.dismissOp(add.clientOpId)
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["add part p1", "reorder ro"]
                rig.queue.pendingHeals().map { it.entity } shouldContain SentEntityRef("reading_order_books", "e1")
            }
        }

        test("a dismissed reorder still in the queue owes the parts a heal too") {
            withOrderRig { rig ->
                val op = rig.reorder("ro", ["p1", "e1"])

                rig.queue.dismissOp(op)

                rig.queue.pendingHeals().mapTo(mutableSetOf()) { it.entity } shouldBe
                    setOf(SentEntityRef("reading_order_books", "ro"), SentEntityRef("reading_order_parts", "ro"))
            }
        }
    })

private fun unsentMark(entryId: String) =
    ReadingOrderPartMarkEntity(id = "$RIG_USER:$entryId", entryId = entryId, finishedAt = 5, createdAt = 1, updatedAt = 1)

/** Splits the book `e1` of the order `ro` into the parts `p1` and `p2`. Returns the removal. */
private suspend fun OrderRig.splitBook(): String {
    addPart("p1", "ro")
    addPart("p2", "ro")
    val removal = removeBook("e1", "ro", replacedBy = ["p1", "p2"])
    reorder("ro", ["p1", "p2"])
    return removal
}

/** Queues an add the way one edit does: every op of it at the same instant, stamped in sequence. */
private suspend fun <T : Any> OrderRig.addAtOnce(
    channel: OutboxChannel<T>,
    entryId: String,
    add: T,
) {
    now = 5_000
    queue.enqueue(
        channel = channel,
        entityId = entryId,
        op = OpKind.Create,
        payload = contractJson.encodeToString(channel.serializer, add),
        ownerUserId = RIG_USER,
        inSequence = true,
    )
}
