package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.PublicProfileEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.PendingOperationSender
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** Reading orders over real Room: the library-wide snapshot, and the reader's offline-first choice. */
class ReadingOrderRepositoryTest :
    FunSpec({
        test("the snapshot holds the live orders with their live entries first to last, and the live choices") {
            withRepository { db, repository ->
                db.readingOrderDao().upsert(order("ultimate"))
                db.readingOrderDao().upsert(order("gone", deletedAt = 5))
                db.readingOrderBookDao().upsert(entry("e-b", book = "well", position = 4))
                db.readingOrderBookDao().upsert(entry("e-c", book = "hero", position = 4))
                db.readingOrderBookDao().upsert(entry("e-d", book = "elantris", position = 1))
                db.readingOrderBookDao().upsert(entry("e-a", book = "removed", position = 2, deletedAt = 5))
                db.readingOrderFollowDao().upsert(follow("cosmere", "ORDER", "ultimate"))
                db.readingOrderFollowDao().upsert(follow("mistborn", "PUBLICATION", deletedAt = 5))

                repository.observeReadingOrders().first() shouldBe
                    ReadingOrders(
                        orders =
                            [
                                ReadingOrder(
                                    id = ReadingOrderId("ultimate"),
                                    seriesId = COSMERE,
                                    name = "Ultimate Read Order",
                                    createdBy = "simon",
                                    makerName = null,
                                    lastChangedAt = 1,
                                    entries =
                                        [
                                            ReadingOrderEntry(ReadingOrderEntryId("e-d"), BookId("elantris")),
                                            ReadingOrderEntry(ReadingOrderEntryId("e-b"), BookId("well")),
                                            ReadingOrderEntry(ReadingOrderEntryId("e-c"), BookId("hero")),
                                        ],
                                ),
                            ],
                        choices = mapOf(COSMERE to ULTIMATE),
                    )
            }
        }

        test("the maker's name fills in when their profile arrives, and a listening total changes nothing") {
            withRepository { db, repository ->
                db.readingOrderDao().upsert(order("ultimate"))
                repository.observeReadingOrders().test {
                    awaitItem()
                        .orders
                        .single()
                        .makerName
                        .shouldBeNull()

                    db.publicProfileDao().upsert(profile("Simon"))
                    awaitItem().orders.single().makerName shouldBe "Simon"

                    db.publicProfileDao().upsert(profile("Simon", totalSeconds = 60))
                    db.publicProfileDao().upsert(profile("Simon H", totalSeconds = 120))
                    awaitItem().orders.single().makerName shouldBe "Simon H"
                }
            }
        }

        test("an order last changed when its own row says, whatever this device did to its entries") {
            withRepository { db, repository ->
                suspend fun lastChangedAt() =
                    repository
                        .observeReadingOrders()
                        .first()
                        .orders
                        .single()
                        .lastChangedAt

                db.readingOrderDao().upsert(order("ultimate").copy(updatedAt = 10))
                db.readingOrderBookDao().upsert(entry("e-a", book = "well", position = 0).copy(createdAt = 20))
                db.readingOrderBookDao().upsert(entry("e-b", book = "hero", position = 1).copy(createdAt = 20))
                lastChangedAt() shouldBe 10

                // What losing access to a book does to its entry here. Nobody changed the order.
                db.readingOrderBookDao().tombstoneByIds(["e-b"], now = 30)
                lastChangedAt() shouldBe 10

                db.readingOrderDao().upsert(order("ultimate").copy(updatedAt = 40))
                lastChangedAt() shouldBe 40
            }
        }

        test("a kind a newer server added reads as Series order") {
            withRepository { db, repository ->
                db.readingOrderFollowDao().upsert(follow("cosmere", "CHRONOLOGICAL"))

                repository.observeReadingOrders().first().choices shouldBe
                    mapOf(COSMERE to ReadingOrderChoice.SeriesOrder)
            }
        }

        test("where the reader is with a book: a deleted position is none, and an undated finish is when it was last played") {
            withRepository { db, repository ->
                val finished =
                    PlaybackPositionEntity(BookId("well"), positionMs = 0, playbackSpeed = 1f, isFinished = true, updatedAt = 99)
                val positions =
                    [
                        finished.copy(lastPlayedAt = 10),
                        finished.copy(bookId = BookId("elantris")),
                        finished.copy(bookId = BookId("hero"), deletedAt = 5),
                    ]
                for (position in positions) HeldBookFixture.seedBook(db, position.bookId.value)
                db.playbackPositionDao().saveAll(positions)

                repository.observeReadingStates(positions.mapTo(mutableSetOf()) { it.bookId }).first() shouldBe
                    mapOf(BookId("well") to BookReadingState.Finished(10), BookId("elantris") to BookReadingState.Finished(99))
            }
        }

        test("choosing takes effect at once and queues one op under the id the server computes") {
            withRepository { db, repository ->
                repository.choose(COSMERE, ULTIMATE).shouldBeInstanceOf<AppResult.Success<Unit>>()

                repository.observeReadingOrders().first().choices shouldBe mapOf(COSMERE to ULTIMATE)
                val op = db.pendingOperationV2Dao().nextDispatchable().single()
                op.domainName shouldBe OutboxChannels.ReadingOrderFollows.name
                op.entityId shouldBe "me:cosmere"
                op.payload.decoded() shouldBe
                    ReadingOrderFollowMutation.Choose("cosmere", ReadingOrderChoiceKind.ORDER, "ultimate")
            }
        }

        test("two choices and a clear leave one queued op, the clear, and the series inherits") {
            withRepository { db, repository ->
                repository.choose(COSMERE, ULTIMATE).shouldBeInstanceOf<AppResult.Success<Unit>>()
                repository
                    .choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                    .shouldBeInstanceOf<AppResult.Success<Unit>>()
                repository.choose(COSMERE, null).shouldBeInstanceOf<AppResult.Success<Unit>>()

                repository.observeReadingOrders().first().choices shouldBe emptyMap()
                db
                    .pendingOperationV2Dao()
                    .nextDispatchable()
                    .single()
                    .payload
                    .decoded() shouldBe ReadingOrderFollowMutation.Clear("cosmere")
            }
        }

        test("choosing again after a clear revives the row, keeping its revision and when it was first made") {
            withRepository { db, repository ->
                db.readingOrderFollowDao().upsert(follow("cosmere", "PUBLICATION", revision = 7, createdAt = 100))

                repository.choose(COSMERE, null).shouldBeInstanceOf<AppResult.Success<Unit>>()
                val cleared =
                    db
                        .readingOrderFollowDao()
                        .findById("me:cosmere")
                        .shouldNotBeNull()
                cleared.deletedAt.shouldNotBeNull()
                cleared.revision shouldBe 7

                repository.choose(COSMERE, ULTIMATE).shouldBeInstanceOf<AppResult.Success<Unit>>()
                val revived =
                    db
                        .readingOrderFollowDao()
                        .findById("me:cosmere")
                        .shouldNotBeNull()
                revived.deletedAt.shouldBeNull()
                revived.readingOrderId shouldBe "ultimate"
                revived.revision shouldBe 7
                revived.createdAt shouldBe 100
            }
        }

        test("choosing with nobody signed in fails, and writes nothing") {
            withRepository(userId = null) { db, repository ->
                repository.choose(COSMERE, ULTIMATE).shouldBeInstanceOf<AppResult.Failure>()

                repository.observeReadingOrders().first() shouldBe ReadingOrders()
                db.pendingOperationV2Dao().nextDispatchable().shouldBeEmpty()
            }
        }
    })

private val COSMERE = SeriesId("cosmere")
private val ULTIMATE = ReadingOrderChoice.UserMade(ReadingOrderId("ultimate"))

private fun String.decoded(): ReadingOrderFollowMutation = contractJson.decodeFromString(this)

private fun withRepository(
    userId: String? = "me",
    block: suspend (ListenUpDatabase, ReadingOrderRepositoryImpl) -> Unit,
) = runTest {
    val db = createInMemoryTestDatabase()
    try {
        val authSession = FakeAuthSession(userId = userId)
        val queue = PendingOperationQueue(db.pendingOperationV2Dao(), PendingOperationSender { AppResult.Success(Unit) })
        block(
            db,
            ReadingOrderRepositoryImpl(
                orderDao = db.readingOrderDao(),
                entryDao = db.readingOrderBookDao(),
                followDao = db.readingOrderFollowDao(),
                publicProfileDao = db.publicProfileDao(),
                playbackPositionDao = db.playbackPositionDao(),
                offlineEditor = OfflineEditor(queue, RoomTransactionRunner(db), authSession),
                authSession = authSession,
                collectionBookDao = db.collectionBookDao(),
                channel = RpcChannel.forTest(mock<ReadingOrderService>()),
                appScope = this,
            ),
        )
    } finally {
        db.close()
    }
}

private fun order(
    id: String,
    deletedAt: Long? = null,
) = ReadingOrderEntity(
    id = id,
    seriesId = "cosmere",
    name = "Ultimate Read Order",
    createdBy = "simon",
    revision = 1,
    createdAt = 1,
    updatedAt = 1,
    deletedAt = deletedAt,
)

private fun entry(
    id: String,
    book: String,
    position: Int,
    deletedAt: Long? = null,
) = ReadingOrderBookEntity(
    readingOrderId = "ultimate",
    bookId = book,
    syncId = id,
    position = position,
    createdAt = 1,
    deletedAt = deletedAt,
)

private fun follow(
    seriesId: String,
    choice: String,
    readingOrderId: String? = null,
    revision: Long = 1,
    createdAt: Long = 1,
    deletedAt: Long? = null,
) = ReadingOrderFollowEntity(
    id = "me:$seriesId",
    seriesId = seriesId,
    choice = choice,
    readingOrderId = readingOrderId,
    revision = revision,
    createdAt = createdAt,
    updatedAt = 1,
    deletedAt = deletedAt,
)

private fun profile(
    displayName: String,
    totalSeconds: Long = 0,
) = PublicProfileEntity(
    id = "simon",
    displayName = displayName,
    avatarType = "auto",
    totalSecondsAllTime = totalSeconds,
    totalSecondsLast7Days = 0,
    totalSecondsLast30Days = 0,
    totalSecondsLast365Days = 0,
    booksFinished = 0,
    currentStreakDays = 0,
    longestStreakDays = 0,
)
