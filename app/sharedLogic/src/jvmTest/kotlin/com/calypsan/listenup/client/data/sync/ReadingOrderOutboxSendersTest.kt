package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.api.dto.ReadingOrderPartMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.testing.partMarkSender
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/** Each queued reading-order mutation reaches its one [ReadingOrderService] method (#962). */
class ReadingOrderOutboxSendersTest :
    FunSpec({
        test("an order's create, rename and delete dispatch under the op's order id") {
            runTest {
                val service = RecordingReadingOrderService()
                val senders = sendersFor(service)
                senders.send(OutboxChannels.ReadingOrders, "ro", ReadingOrderMutation.Create("cosmere", "URO"))
                senders.send(OutboxChannels.ReadingOrders, "ro", ReadingOrderMutation.Rename("URO 2"))
                senders.send(OutboxChannels.ReadingOrders, "ro", ReadingOrderMutation.Delete)
                service.calls shouldContainExactly ["create ro cosmere URO", "rename ro URO 2", "delete ro"]
            }
        }

        test("a queued delete of an order the server no longer has drains as success; other failures surface") {
            runTest {
                val service = RecordingReadingOrderService(deleteResult = AppResult.Failure(ReadingOrderError.NotFound()))
                sendersFor(service)
                    .send(OutboxChannels.ReadingOrders, "ro", ReadingOrderMutation.Delete)
                    .shouldBeInstanceOf<AppResult.Success<Unit>>()
                val forbidden = RecordingReadingOrderService(deleteResult = AppResult.Failure(ReadingOrderError.Forbidden()))
                sendersFor(forbidden)
                    .send(OutboxChannels.ReadingOrders, "ro", ReadingOrderMutation.Delete)
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<ReadingOrderError.Forbidden>()
            }
        }

        test("entry add, remove and reorder dispatch by entry id") {
            runTest {
                val service = RecordingReadingOrderService()
                val senders = sendersFor(service)
                senders.send(OutboxChannels.ReadingOrderBooks, "e1", ReadingOrderBookMutation.Add("e1", "ro", "b1"))
                senders.send(OutboxChannels.ReadingOrderBooks, "e1", ReadingOrderBookMutation.Remove("e1", "ro"))
                senders.send(OutboxChannels.ReadingOrderBooks, "ro", ReadingOrderBookMutation.Reorder("ro", ["e2", "e1"]))
                service.calls shouldContainExactly ["add ro b1 e1", "remove ro e1", "reorder ro [e2, e1]"]
            }
        }

        test("a queued choice rebuilds the sealed choice; clear dispatches clearReadingOrderChoice") {
            runTest {
                val service = RecordingReadingOrderService()
                val senders = sendersFor(service)
                senders.send(
                    OutboxChannels.ReadingOrderFollows,
                    "u1:mistborn",
                    ReadingOrderFollowMutation.Choose("mistborn", ReadingOrderChoiceKind.ORDER, "ro"),
                )
                senders.send(
                    OutboxChannels.ReadingOrderFollows,
                    "u1:mistborn",
                    ReadingOrderFollowMutation.Choose("mistborn", ReadingOrderChoiceKind.PUBLICATION),
                )
                senders.send(OutboxChannels.ReadingOrderFollows, "u1:mistborn", ReadingOrderFollowMutation.Clear("mistborn"))
                service.calls shouldContainExactly
                    [
                        "choose mistborn ${ReadingOrderChoice.UserMade(ReadingOrderId("ro"))}",
                        "choose mistborn ${ReadingOrderChoice.PublicationOrder}",
                        "clear mistborn",
                    ]
            }
        }

        test("a part's add, change, remove and put-back, and a mark on it, each reach their own method") {
            runTest {
                val service = RecordingReadingOrderService()
                val senders = sendersFor(service)
                val part = rigPart("e1")
                senders.send(OutboxChannels.ReadingOrderParts, "e1", ReadingOrderPartMutation.Add("e1", "ro", part))
                senders.send(OutboxChannels.ReadingOrderParts, "e1", ReadingOrderPartMutation.Change("e1", "ro", part))
                senders.send(OutboxChannels.ReadingOrderParts, "e1", ReadingOrderPartMutation.Remove("e1", "ro"))
                senders.send(OutboxChannels.ReadingOrderParts, "e1", ReadingOrderPartMutation.Restore("e1", "ro"))
                senders.send(
                    OutboxChannels.ReadingOrderPartMarks,
                    "u1:e1",
                    ReadingOrderPartMarkMutation("e1", finishedAt = 5, countsFrom = null),
                )
                service.calls shouldContainExactly
                    [
                        "add part ro e1 $part",
                        "change part ro e1 $part",
                        "remove ro e1",
                        "restore part ro e1",
                        "mark part e1 5 always",
                    ]
            }
        }

        test("the bindings cover exactly the five reading-order channels") {
            sendersFor(RecordingReadingOrderService()).keys.map { it.name } shouldContainExactly
                [
                    "reading_orders",
                    "reading_order_books",
                    "reading_order_follows",
                    "reading_order_parts",
                    "reading_order_part_marks",
                ]
        }
    })

private fun sendersFor(service: ReadingOrderService): Map<OutboxChannel<*>, PendingOperationSender> =
    RpcChannel.forTest(service).let { channel ->
        // Nothing is stored here, so a mark is sent without asking the server for its own first: see PartMarkSenderTest.
        val marks =
            partMarkSender(
                readingOrders = channel,
                syncStream = RpcChannel.forTest(FakeSyncStreamService()),
                db = createInMemoryTestDatabase(),
            )
        readingOrderOutboxBindings(channel = channel, marks = marks).toMap()
    }

private suspend fun <T : Any> Map<OutboxChannel<*>, PendingOperationSender>.send(
    channel: OutboxChannel<T>,
    entityId: String,
    mutation: T,
): AppResult<Unit> =
    getValue(channel).send(
        PendingOperation(
            clientOpId = "op",
            domainName = channel.name,
            entityId = entityId,
            opType = "Update",
            payload = contractJson.encodeToString(channel.serializer, mutation),
            enqueuedAt = 0,
            failureCount = 0,
            ownerUserId = "u1",
        ),
    )

/** A fake service that records each call as a line and answers Success (or [deleteResult] for delete). */
private class RecordingReadingOrderService(
    private val deleteResult: AppResult<Unit> = AppResult.Success(Unit),
) : ReadingOrderService {
    val calls = mutableListOf<String>()

    override suspend fun createReadingOrder(
        id: ReadingOrderId,
        seriesId: SeriesId,
        name: String,
    ): AppResult<Unit> = record("create $id $seriesId $name")

    override suspend fun renameReadingOrder(
        id: ReadingOrderId,
        name: String,
    ): AppResult<Unit> = record("rename $id $name")

    override suspend fun deleteReadingOrder(id: ReadingOrderId): AppResult<Unit> {
        calls += "delete $id"
        return deleteResult
    }

    override suspend fun addBookToReadingOrder(
        id: ReadingOrderId,
        bookId: BookId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> = record("add $id ${bookId.value} $entryId")

    override suspend fun addReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> = record("add part $id $entryId $part")

    override suspend fun changeReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> = record("change part $id $entryId $part")

    override suspend fun restoreReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> = record("restore part $id $entryId")

    override suspend fun markReadingOrderPart(
        entryId: ReadingOrderEntryId,
        finishedAt: Long?,
        countsFrom: Long?,
    ): AppResult<Unit> = record("mark part $entryId ${finishedAt ?: "never"} ${countsFrom ?: "always"}")

    override suspend fun removeReadingOrderEntry(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> = record("remove $id $entryId")

    override suspend fun reorderReadingOrder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> = record("reorder $id $orderedEntryIds")

    override suspend fun chooseReadingOrder(
        seriesId: SeriesId,
        choice: ReadingOrderChoice,
    ): AppResult<Unit> = record("choose $seriesId $choice")

    override suspend fun clearReadingOrderChoice(seriesId: SeriesId): AppResult<Unit> = record("clear $seriesId")

    override suspend fun followerCount(id: ReadingOrderId): AppResult<Int> = AppResult.Success(0)

    private fun record(line: String): AppResult<Unit> {
        calls += line
        return AppResult.Success(Unit)
    }
}
