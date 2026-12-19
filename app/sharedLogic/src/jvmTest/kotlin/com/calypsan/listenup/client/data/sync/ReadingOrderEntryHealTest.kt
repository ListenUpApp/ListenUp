package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderBookSyncPayload
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.testing.registerTestSyncDomains
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest

/**
 * How a reading order's entries converge after their outbox ops drain or are refused (#962). An entry op is
 * keyed by its entry id, so its re-read is by that id; one the server doesn't return was never stored, so its
 * unacknowledged optimistic entry is discarded. A reorder is keyed by the order, so its re-read takes every
 * entry of the order's books, putting the server's positions back.
 */
class ReadingOrderEntryHealTest :
    FunSpec({
        test("a duplicate add the server refuses dead-letters, and the heal removes its optimistic entry") {
            withRig(
                server = [serverRow("e1", "b1", position = 0, revision = 5)],
                sender = { AppResult.Failure(ReadingOrderError.AlreadyInOrder()) },
            ) { rig ->
                rig.db.readingOrderBookDao().upsert(local("e1", "b1", position = 0, revision = 5))
                rig.db.readingOrderBookDao().upsert(local("e2", "b1", position = 1, revision = 0))
                rig.enqueue("e2", OpKind.Create, ReadingOrderBookMutation.Add("e2", "ro", "b1"))

                rig.queue.drain()
                rig.reconciler.healOwed()

                rig.db
                    .readingOrderBookDao()
                    .liveForOrder("ro")
                    .map { it.syncId } shouldContainExactly ["e1"]
                rig.db.readingOrderBookDao().findById("e2") shouldBe null
                rig.queue.pendingHeals().shouldBeEmpty()
                rig.server.fetches shouldContainExactly [TargetedFetch.ByIds(["e2"])]
            }
        }

        test("a refused remove of an entry the server holds brings the entry back") {
            withRig(
                server = [serverRow("e1", "b1", position = 0, revision = 5)],
                sender = { AppResult.Failure(ReadingOrderError.Forbidden()) },
            ) { rig ->
                rig.db.readingOrderBookDao().upsert(local("e1", "b1", position = 0, revision = 5, deletedAt = 9))
                rig.enqueue("e1", OpKind.Delete, ReadingOrderBookMutation.Remove("e1", "ro"))

                rig.queue.drain()
                rig.reconciler.healOwed()

                rig.db
                    .readingOrderBookDao()
                    .findById("e1")
                    .shouldNotBeNull()
                    .deletedAt shouldBe null
            }
        }

        test("a heal never discards an unacknowledged entry the server does hold") {
            withRig(
                server = [serverRow("e1", "b1", position = 0, revision = 7)],
                sender = { AppResult.Failure(ReadingOrderError.Forbidden()) },
            ) { rig ->
                // The add's echo was held back while it was queued, so the entry still reads revision 0.
                rig.db.readingOrderBookDao().upsert(local("e1", "b1", position = 0, revision = 0, deletedAt = 9))
                rig.enqueue("e1", OpKind.Delete, ReadingOrderBookMutation.Remove("e1", "ro"))

                rig.queue.drain()
                rig.reconciler.healOwed()

                val entry =
                    rig.db
                        .readingOrderBookDao()
                        .findById("e1")
                        .shouldNotBeNull()
                entry.revision shouldBe 7
                entry.deletedAt shouldBe null
            }
        }

        test("a drained add re-reads its entry, so the held-back echo lands without waiting for a digest") {
            withRig(
                server = [serverRow("e1", "b1", position = 0, revision = 7)],
                sender = { AppResult.Success(Unit) },
            ) { rig ->
                rig.db.readingOrderBookDao().upsert(local("e1", "b1", position = 0, revision = 0))
                rig.enqueue("e1", OpKind.Create, ReadingOrderBookMutation.Add("e1", "ro", "b1"))

                val outcome = rig.queue.drain()
                rig.reconciler.reconcileSentEntities(outcome.sentEntities)

                rig.db
                    .readingOrderBookDao()
                    .findById("e1")
                    .shouldNotBeNull()
                    .revision shouldBe 7
                rig.server.fetches shouldContainExactly [TargetedFetch.ByIds(["e1"])]
            }
        }

        test("a refused reorder re-reads the order's entries, putting the server's positions back") {
            withRig(
                server =
                    [
                        serverRow("e1", "b1", position = 0, revision = 5),
                        serverRow("e2", "b2", position = 1, revision = 6),
                    ],
                sender = { AppResult.Failure(ReadingOrderError.Forbidden()) },
            ) { rig ->
                // The reorder was applied optimistically: e2 first.
                rig.db.readingOrderBookDao().upsert(local("e1", "b1", position = 1, revision = 5))
                rig.db.readingOrderBookDao().upsert(local("e2", "b2", position = 0, revision = 6))
                rig.enqueue("ro", OpKind.Update, ReadingOrderBookMutation.Reorder("ro", ["e2", "e1"]))

                rig.queue.drain()
                rig.reconciler.healOwed()

                rig.db
                    .readingOrderBookDao()
                    .liveForOrder("ro")
                    .map { it.syncId to it.position } shouldContainExactly
                    ["e1" to 0, "e2" to 1]
                rig.server.fetches shouldContainExactly [TargetedFetch.ByBookIds(["b1", "b2"])]
            }
        }
    })

private fun serverRow(
    id: String,
    bookId: String,
    position: Int,
    revision: Long,
) = ReadingOrderBookSyncPayload(id, "ro", bookId, position, revision, updatedAt = 1, createdAt = 1)

private fun local(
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

private class HealRig(
    val db: ListenUpDatabase,
    val queue: PendingOperationQueue,
    val reconciler: DrainReconciler,
    val server: FakeEntryServer,
) {
    suspend fun enqueue(
        key: String,
        op: OpKind,
        mutation: ReadingOrderBookMutation,
    ) {
        val _ =
            queue.enqueue(
                OutboxChannels.ReadingOrderBooks,
                key,
                op,
                contractJson.encodeToString(OutboxChannels.ReadingOrderBooks.serializer, mutation),
                ownerUserId = "u1",
                signal = false,
            )
    }
}

private fun withRig(
    server: List<ReadingOrderBookSyncPayload>,
    sender: PendingOperationSender,
    block: suspend (HealRig) -> Unit,
) = runTest {
    val db = createInMemoryTestDatabase()
    try {
        val registry = ClientSyncDomainRegistry()
        registerTestSyncDomains(db = db, registry = registry)
        val queue = PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = sender)
        queue.clearForUserChange("u1")
        val fake = FakeEntryServer(server)
        block(HealRig(db, queue, DrainReconciler(queue, registry, fake, Mutex()), fake))
    } finally {
        db.close()
    }
}

/**
 * The server's `reading_order_books` rows behind a targeted fetch: matching rows are applied through the
 * handler, as the real catch-up client does, and the live ones' ids come back.
 */
private class FakeEntryServer(
    private val rows: List<ReadingOrderBookSyncPayload>,
) : CatchUp {
    val fetches = mutableListOf<TargetedFetch>()

    override suspend fun <T : Any> fetchTransient(
        handler: SyncDomainHandler<T>,
        fetch: TargetedFetch,
    ): AppResult<Set<String>> {
        fetches += fetch
        val matching =
            rows.filter { row ->
                when (fetch) {
                    is TargetedFetch.ByIds -> row.id in fetch.ids
                    is TargetedFetch.ByBookIds -> row.bookId in fetch.bookIds
                    is TargetedFetch.ByCollectionIds -> false
                    is TargetedFetch.WholeDomain -> true
                }
            }
        matching.forEach { row ->
            @Suppress("UNCHECKED_CAST")
            val _ = handler.onCatchUpItem(row as T, isTombstone = row.deletedAt != null)
        }
        return AppResult.Success(matching.filter { it.deletedAt == null }.mapTo(mutableSetOf()) { it.id })
    }

    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}
