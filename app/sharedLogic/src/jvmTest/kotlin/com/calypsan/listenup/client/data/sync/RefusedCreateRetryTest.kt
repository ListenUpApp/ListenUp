package com.calypsan.listenup.client.data.sync

import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.data.repository.PendingOperationRepositoryImpl
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first

private const val DAY_MILLIS = 24L * 60 * 60 * 1000

/**
 * What becomes of the books, rename and follow queued behind an order the server refuses (#962). They can't be
 * sent without it and are no failures of their own, but they are the reader's work: Retry has to bring back the
 * order as it was made, and only letting go of the create lets go of them.
 */
class RefusedCreateRetryTest :
    FunSpec({
        test("retrying a refused create delivers the order with its books, its follow and its rename") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                rig.db.readingOrderDao().upsert(unsentOrder("ro"))
                rig.db.readingOrderBookDao().upsert(unsentEntry("e1", "ro"))
                rig.db.readingOrderBookDao().upsert(unsentEntry("e2", "ro"))
                rig.db.readingOrderFollowDao().upsert(followOfOrder("ro", revision = 0))
                rig.makeFilledOrder("ro")
                rig.wave()
                rig.reconciler.healOwed()
                rig.server.calls.clear()

                rig.queue.retryOp(rig.deadLetters().single().clientOpId)
                repeat(2) { rig.wave() }

                rig.server.calls shouldContainExactly ["create ro", "add e1", "add e2", "choose ro", "rename ro"]
                rig.queued().shouldBeEmpty()
                rig.deadLetters().shouldBeEmpty()
                // The heal took the rows away with the refusal, so the device has to get them back too.
                rig.db
                    .readingOrderDao()
                    .findById("ro")
                    .shouldNotBeNull()
                rig.db
                    .readingOrderBookDao()
                    .liveForOrder("ro")
                    .map { it.syncId } shouldContainExactly ["e1", "e2"]
                rig.db
                    .readingOrderFollowDao()
                    .findById(COSMERE_FOLLOW_ID)
                    .shouldNotBeNull()
                    .readingOrderId shouldBe "ro"
            }
        }

        test("retrying before the heal has run keeps the order on the device") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                rig.db.readingOrderDao().upsert(unsentOrder("ro"))
                rig.db.readingOrderBookDao().upsert(unsentEntry("e1", "ro"))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.wave()

                rig.queue.retryOp(rig.deadLetters().single().clientOpId)
                rig.reconciler.healOwed()

                rig.db
                    .readingOrderDao()
                    .findById("ro")
                    .shouldNotBeNull()
                rig.db
                    .readingOrderBookDao()
                    .findById("e1")
                    .shouldNotBeNull()
                rig.queue.hasQueuedOpFor(OutboxChannels.ReadingOrderBooks.name, "e1") shouldBe true
            }
        }

        test("a create refused twice still delivers everything when it finally succeeds") {
            withOrderRig { rig ->
                repeat(2) { rig.server.refuseNextCreate() }
                rig.makeFilledOrder("ro")
                rig.wave()
                rig.queue.retryOp(rig.deadLetters().single().clientOpId)
                rig.wave()

                rig.server.calls shouldContainExactly ["create ro", "create ro"]
                rig.queued().shouldBeEmpty()

                rig.queue.retryOp(rig.deadLetters().single().clientOpId)
                repeat(2) { rig.wave() }

                rig.server.calls.drop(2) shouldContainExactly
                    ["create ro", "add e1", "add e2", "choose ro", "rename ro"]
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("ops set aside with a refused create show up nowhere: one notice, nothing queued") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                val ops = rig.makeFilledOrder("ro")
                rig.wave()

                val dao = rig.db.pendingOperationV2Dao()
                ops.forEach { rig.row(it).shouldNotBeNull() }
                rig.deadLetters().map { it.clientOpId } shouldContainExactly [ops.first()]
                rig.queue.observeDeadLetterCount().first() shouldBe 1
                dao.countDeadLetters() shouldBe 1
                rig.queue.observeQueueDepth().first() shouldBe 0
                rig.queued().shouldBeEmpty()
                dao.countDispatchable() shouldBe 0
                dao.nextDispatchable().shouldBeEmpty()
                rig.queue.hasQueuedOpFor(OutboxChannels.ReadingOrderBooks.name, "e1") shouldBe false
                rig.queue.hasQueuedOpIn(OutboxChannels.ReadingOrderBooks.name) shouldBe false
            }
        }

        test("dismissing a refused create leaves nothing behind") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                val ops = rig.makeFilledOrder("ro")
                rig.wave()
                ops.drop(1).forEach { rig.row(it).shouldNotBeNull() }

                rig.queue.dismissOp(ops.first())

                ops.forEach { rig.row(it).shouldBeNull() }
            }
        }

        test("a create dismissed while its retry is being refused takes its books with it, and they are healed") {
            withOrderRig { rig ->
                repeat(2) { rig.server.refuseNextCreate() }
                val ops = rig.makeFilledOrder("ro")
                rig.wave()
                rig.reconciler.healOwed()
                rig.queue.pendingHeals().shouldBeEmpty()
                rig.queue.retryOp(ops.first())
                rig.whileSending = { rig.queue.dismissOp(it.clientOpId) }

                rig.wave()

                rig.server.calls shouldContainExactly ["create ro", "create ro"]
                ops.forEach { rig.row(it).shouldBeNull() }
                rig.queue.pendingHeals().map { it.entity } shouldContainExactlyInAnyOrder
                    [
                        SentEntityRef(OutboxChannels.ReadingOrders.name, "ro"),
                        SentEntityRef(OutboxChannels.ReadingOrderBooks.name, "e1"),
                        SentEntityRef(OutboxChannels.ReadingOrderBooks.name, "e2"),
                        SentEntityRef(OutboxChannels.ReadingOrderFollows.name, COSMERE_FOLLOW_ID),
                    ]
            }
        }

        test("a create dismissed after Retry, before it is sent again, takes what waits for it along") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                val ops = rig.makeFilledOrder("ro")
                rig.wave()
                rig.reconciler.healOwed()
                rig.queue.retryOp(ops.first())

                rig.queue.dismissOp(ops.first())

                ops.forEach { rig.row(it).shouldBeNull() }
                rig.queue.pendingHeals().map { it.entity.entityId } shouldContainExactlyInAnyOrder
                    ["ro", "e1", "e2", COSMERE_FOLLOW_ID]
                rig.wave()
                rig.server.calls shouldContainExactly ["create ro"]
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("a create dismissed while its retry meets a server error takes what waits for it along") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                val ops = rig.makeFilledOrder("ro")
                rig.wave()
                rig.queue.retryOp(ops.first())
                rig.whileSending = { rig.queue.dismissOp(it.clientOpId) }

                rig.wave()
                rig.wave()

                rig.server.calls shouldContainExactly ["create ro", "create ro"]
                ops.forEach { rig.row(it).shouldBeNull() }
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("dismissing the notice about a create that landed after all leaves the books added since") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.ContractMismatch(detail = "unreadable reply"), landed = true)
                rig.makeOrder("ro")
                rig.wave()
                val book = rig.addBook("e1", "ro")

                rig.queue.dismissOp(rig.deadLetters().single().clientOpId)

                rig.row(book).shouldNotBeNull()
                rig.wave()
                rig.server.calls shouldContainExactly ["create ro", "add e1"]
            }
        }

        test("clean-up drops what was set aside with a create that is already gone") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                val ops = rig.makeFilledOrder("ro")
                rig.wave()
                rig.db.pendingOperationV2Dao().delete(ops.first())
                ops.drop(1).forEach { rig.row(it).shouldNotBeNull() }

                rig.wave()

                ops.forEach { rig.row(it).shouldBeNull() }
            }
        }

        test("a rename refused for its name may still have landed before: only a create proves otherwise") {
            withOrderRig { rig ->
                rig.server.orders += "ro"
                val rename =
                    rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Update, ReadingOrderMutation.Rename("Better name"))
                rig.server.renameFailure = TransportError.OutcomeUnknown()
                rig.wave()
                rig.server.renameFailure = ReadingOrderError.NameAlreadyExists()
                rig.wave()

                rig.deadLetters().map { it.clientOpId } shouldContainExactly [rename]
                rig.row(rename).shouldNotBeNull().mayHaveLanded shouldBe true
            }
        }

        test("clean-up keeps what was set aside as long as its create, and drops them together") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                val ops = rig.makeFilledOrder("ro")
                // Queued offline for longer than the retention period, so by their own age they are already due.
                rig.now = 40 * DAY_MILLIS
                rig.wave()

                rig.now = 69 * DAY_MILLIS
                rig.wave()
                ops.forEach { rig.row(it).shouldNotBeNull() }

                rig.now = 71 * DAY_MILLIS
                rig.wave()
                ops.forEach { rig.row(it).shouldBeNull() }
            }
        }

        test("Retry All brings back every refused order with its own books") {
            withOrderRig { rig ->
                repeat(2) { rig.server.refuseNextCreate() }
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.makeOrder("other")
                rig.addBook("x1", "other")
                rig.wave()
                rig.server.calls.clear()

                val repository = PendingOperationRepositoryImpl(rig.queue)
                val failed = repository.observeFailedOperations().first()
                failed.size shouldBe 2
                failed.forEach { repository.retry(it.id) }
                rig.wave()

                rig.server.calls shouldContainExactly ["create ro", "add e1", "create other", "add x1"]
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("retrying one refused order leaves another's ops set aside") {
            withOrderRig { rig ->
                repeat(2) { rig.server.refuseNextCreate() }
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.makeOrder("other")
                val othersBook = rig.addBook("x1", "other")
                rig.wave()
                rig.server.calls.clear()

                rig.queue.retryOp(rig.deadLetters().single { it.entityId == "ro" }.clientOpId)
                rig.wave()

                rig.server.calls shouldContainExactly ["create ro", "add e1"]
                rig.row(othersBook).shouldNotBeNull()
                rig.deadLetters().map { it.entityId } shouldContainExactly ["other"]
            }
        }

        test("a newer choice replaces one set aside, so Retry doesn't bring the old one back over it") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.follow("ro")
                rig.wave()
                rig.enqueue(
                    OutboxChannels.ReadingOrderFollows,
                    COSMERE_FOLLOW_ID,
                    OpKind.Upsert,
                    ReadingOrderFollowMutation.Choose("cosmere", ReadingOrderChoiceKind.PUBLICATION),
                    coalesce = true,
                )
                rig.wave()
                rig.server.calls.clear()

                rig.queue.retryOp(rig.deadLetters().single().clientOpId)
                rig.wave()

                rig.server.calls shouldContainExactly ["create ro", "add e1"]
            }
        }

        test("taking back a refused create takes what was set aside with it") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                val ops = rig.makeFilledOrder("ro")
                rig.wave()
                ops.drop(1).forEach { rig.row(it).shouldNotBeNull() }

                rig.queue.cancelUnsent(OutboxChannels.ReadingOrders, "ro", OpKind.Create) {} shouldBe
                    UnsentCancel.DeadLettered

                ops.forEach { rig.row(it).shouldBeNull() }
            }
        }

        test("taking back an op that was set aside reports it as never sent, and Retry leaves it out") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("e2", "ro")
                rig.wave()
                rig.server.calls.clear()

                rig.queue.cancelUnsent(OutboxChannels.ReadingOrderBooks, "e1", OpKind.Create) {} shouldBe
                    UnsentCancel.Cancelled
                rig.queue.retryOp(rig.deadLetters().single().clientOpId)
                rig.wave()

                rig.server.calls shouldContainExactly ["create ro", "add e2"]
            }
        }

        test("signing in as someone else clears what was set aside") {
            withOrderRig { rig ->
                rig.server.refuseNextCreate()
                val ops = rig.makeFilledOrder("ro")
                rig.wave()
                ops.forEach { rig.row(it).shouldNotBeNull() }

                rig.queue.clearForUserChange("someone-else")

                ops.forEach { rig.row(it).shouldBeNull() }
            }
        }

        for (error in [ReadingOrderError.NameAlreadyExists(), ReadingOrderError.InvalidName()]) {
            test("a create that met a server error and is then refused with ${error.code} gives one notice") {
                withOrderRig { rig ->
                    rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                    rig.server.createFailures += CreateFailure(error)
                    rig.makeOrder("ro")
                    rig.addBook("e1", "ro")

                    repeat(2) { rig.wave() }

                    rig.server.calls shouldContainExactly ["create ro", "create ro"]
                    rig.deadLetters().map { it.entityId } shouldContainExactly ["ro"]
                }
            }
        }

        for (error in [AuthError.PermissionDenied(), ReadingOrderError.Forbidden(), ReadingOrderError.NotFound()]) {
            test("a create that may have landed and is then refused with ${error.code} still sends its books") {
                withOrderRig { rig ->
                    rig.server.createFailures += CreateFailure(TransportError.OutcomeUnknown(), landed = true)
                    rig.server.createFailures += CreateFailure(error)
                    rig.makeOrder("ro")
                    rig.addBook("e1", "ro")

                    repeat(2) { rig.wave() }

                    rig.server.calls shouldContainExactly ["create ro", "create ro", "add e1"]
                }
            }
        }
    })

private fun OrderServer.refuseNextCreate() {
    createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
}

/** Queues an order, two books, a follow of it and a rename, and returns their ids with the create's first. */
private suspend fun OrderRig.makeFilledOrder(id: String): List<String> =
    [
        makeOrder(id),
        addBook("e1", id),
        addBook("e2", id),
        follow(id),
        enqueue(OutboxChannels.ReadingOrders, id, OpKind.Update, ReadingOrderMutation.Rename("Better name")),
    ]
