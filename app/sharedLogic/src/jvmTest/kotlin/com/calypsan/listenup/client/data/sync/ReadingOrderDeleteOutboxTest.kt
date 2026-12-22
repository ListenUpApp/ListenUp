package com.calypsan.listenup.client.data.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.repository.ReadingOrderRepositoryImpl
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first

private val COSMERE = SeriesId("cosmere")

/** Deleting an order when the server has said no: to its create beforehand, or to the delete itself. */
class ReadingOrderDeleteOutboxTest :
    FunSpec({
        test("deleting an order the server refused to make takes everything set aside with it") {
            withOrderRig { rig ->
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                val repository = rig.readingOrders()
                val id = repository.makeFollowedOrder()
                repository.rename(id, "Better name").value()
                rig.wave()
                rig.deadLetters().size shouldBe 1
                rig.everyOp().size shouldBe 5

                repository.delete(id).value()

                rig.everyOp().shouldBeEmpty()
                repeat(2) { rig.wave() }
                rig.server.calls shouldContainExactly ["create ${id.value}"]
            }
        }

        test("an order whose create landed before the app died is deleted on the server too") {
            withOrderRig { rig ->
                val repository = rig.readingOrders()
                val id = repository.create(COSMERE, "Mine").value()
                // The server took it, but the app was killed before the reply, so the op looks never sent.
                rig.server.orders += id.value

                repository.delete(id).value()
                rig.wave()

                rig.server.calls shouldContainExactly ["delete ${id.value}"]
                rig.server.orders.shouldBeEmpty()
                rig.everyOp().shouldBeEmpty()
            }
        }

        test("a delete the server refuses gives back the order, its books and the follow, in one heal") {
            withOrderRig { rig ->
                val repository = rig.readingOrders()
                val id = repository.makeFollowedOrder()
                repeat(2) { rig.wave() }
                rig.everyOp().shouldBeEmpty()

                rig.server.deleteFailure = ReadingOrderError.Forbidden()
                repository.delete(id).value()
                repository
                    .observeReadingOrders()
                    .first()
                    .orders
                    .shouldBeEmpty()
                rig.wave()
                rig.reconciler.healOwed()

                val snapshot = repository.observeReadingOrders().first()
                val order = snapshot.orders.single()
                order.id shouldBe id
                order.entries.map { it.bookId.value } shouldContainExactlyInAnyOrder ["b1", "b2"]
                snapshot.choices shouldBe mapOf(COSMERE to ReadingOrderChoice.UserMade(id))
                rig.deadLetters().size shouldBe 1
            }
        }
    })

private fun OrderRig.readingOrders(): ReadingOrderRepository {
    val authSession = FakeAuthSession(userId = RIG_USER)
    return ReadingOrderRepositoryImpl(
        orderDao = db.readingOrderDao(),
        entryDao = db.readingOrderBookDao(),
        followDao = db.readingOrderFollowDao(),
        publicProfileDao = db.publicProfileDao(),
        playbackPositionDao = db.playbackPositionDao(),
        offlineEditor = OfflineEditor(queue, RoomTransactionRunner(db), authSession),
        authSession = authSession,
        collectionBookDao = db.collectionBookDao(),
        channel = RpcChannel.forTest(mock<ReadingOrderService>()),
        appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )
}

/** Every reading-order op in the table, whatever its state: queued, refused or set aside. */
private suspend fun OrderRig.everyOp() =
    [OutboxChannels.ReadingOrders, OutboxChannels.ReadingOrderBooks, OutboxChannels.ReadingOrderFollows]
        .flatMap { db.pendingOperationV2Dao().queuedOpsIn(it.name, RIG_USER, maxAttempts = Int.MAX_VALUE) }

/** Makes an order on the Cosmere with two books in it, and follows it. */
private suspend fun ReadingOrderRepository.makeFollowedOrder(): ReadingOrderId {
    val id = create(COSMERE, "Mine").value()
    addBooks(id, [BookId("b1"), BookId("b2")]).value() shouldBe 2
    choose(COSMERE, ReadingOrderChoice.UserMade(id)).value()
    return id
}

private fun <T> AppResult<T>.value(): T = shouldBeInstanceOf<AppResult.Success<T>>().data
