package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.testing.registerTestSyncDomains
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest

/**
 * An add the server refuses must not leave its optimistic entry behind (#962). The server stores entries under
 * the client-minted id, so a refused add's entry exists only on this device and no re-read can remove it: the
 * op dead-letters, and the heal deletes the entry the server never acknowledged.
 */
class ReadingOrderEntryHealTest :
    FunSpec({
        test("a duplicate add the server refuses dead-letters, and the heal removes its optimistic entry") {
            withHealRig(sender = { AppResult.Failure(ReadingOrderError.AlreadyInOrder()) }) { db, queue, reconciler, fetches ->
                // The server's own entry for b1, and this device's optimistic second entry for the same book.
                db.readingOrderBookDao().upsert(entity(syncId = "e1", bookId = "b1", position = 0, revision = 5))
                db.readingOrderBookDao().upsert(entity(syncId = "e2", bookId = "b1", position = 1, revision = 0))
                queue.enqueue(
                    OutboxChannels.ReadingOrderBooks,
                    "e2",
                    OpKind.Create,
                    contractJson.encodeToString(
                        OutboxChannels.ReadingOrderBooks.serializer,
                        ReadingOrderBookMutation.Add(entryId = "e2", readingOrderId = "ro", bookId = "b1"),
                    ),
                    ownerUserId = "u1",
                    signal = false,
                )

                queue.drain()
                reconciler.healOwed()

                db.readingOrderBookDao().liveForOrder("ro").map { it.syncId } shouldContainExactly ["e1"]
                db.readingOrderBookDao().findById("e2") shouldBe null
                queue.pendingHeals().shouldBeEmpty()
                fetches.shouldBeEmpty()
            }
        }

        test("the heal never removes an entry the server acknowledged") {
            withHealRig(sender = { AppResult.Failure(ReadingOrderError.Forbidden()) }) { db, queue, reconciler, _ ->
                db.readingOrderBookDao().upsert(entity(syncId = "e1", bookId = "b1", position = 0, revision = 5, deletedAt = 9))
                queue.enqueue(
                    OutboxChannels.ReadingOrderBooks,
                    "e1",
                    OpKind.Delete,
                    contractJson.encodeToString(
                        OutboxChannels.ReadingOrderBooks.serializer,
                        ReadingOrderBookMutation.Remove(entryId = "e1", readingOrderId = "ro"),
                    ),
                    ownerUserId = "u1",
                    signal = false,
                )

                queue.drain()
                reconciler.healOwed()

                db.readingOrderBookDao().findById("e1") shouldNotBe null
            }
        }
    })

private fun entity(
    syncId: String,
    bookId: String,
    position: Int,
    revision: Long,
    deletedAt: Long? = null,
) = ReadingOrderBookEntity(
    readingOrderId = "ro",
    bookId = bookId,
    syncId = syncId,
    position = position,
    revision = revision,
    createdAt = 1,
    deletedAt = deletedAt,
)

private fun withHealRig(
    sender: PendingOperationSender,
    block: suspend (ListenUpDatabase, PendingOperationQueue, DrainReconciler, List<TargetedFetch>) -> Unit,
) = runTest {
    val db = createInMemoryTestDatabase()
    try {
        val registry = ClientSyncDomainRegistry()
        registerTestSyncDomains(db = db, registry = registry)
        val queue = PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = sender)
        queue.clearForUserChange("u1")
        val catchUp = RecordingFetchCatchUp()
        block(db, queue, DrainReconciler(queue, registry, catchUp, Mutex()), catchUp.fetches)
    } finally {
        db.close()
    }
}

/** Records every targeted fetch; every other pull is a no-op. */
private class RecordingFetchCatchUp : CatchUp {
    val fetches = mutableListOf<TargetedFetch>()

    override suspend fun <T : Any> fetchTransient(
        handler: SyncDomainHandler<T>,
        fetch: TargetedFetch,
    ): AppResult<Set<String>> {
        fetches += fetch
        return AppResult.Success(emptySet())
    }

    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}
