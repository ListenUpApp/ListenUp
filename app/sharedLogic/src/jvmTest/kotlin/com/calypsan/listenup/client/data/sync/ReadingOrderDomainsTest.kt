package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderBookSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderFollowSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderSyncPayload
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.domains.AccessDeltaPolicy
import com.calypsan.listenup.client.data.sync.domains.readingOrderBooksDomain
import com.calypsan.listenup.client.data.sync.domains.readingOrderFollowsDomain
import com.calypsan.listenup.client.data.sync.domains.readingOrdersDomain
import com.calypsan.listenup.client.data.sync.domains.toHandler
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/** The three reading-order mirrors (#962): orders, their entries, and the user's follows. */
class ReadingOrderDomainsTest :
    FunSpec({
        test("an order upsert mirrors into Room, and a tombstone soft-deletes it") {
            withDb { db ->
                val handler = readingOrdersDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onEvent(created("ro", order("ro", revision = 1))).shouldBeInstanceOf<AppResult.Success<Unit>>()
                db.readingOrderDao().findById("ro")!!.let { order ->
                    order.name shouldBe "Ultimate Read Order"
                    order.seriesId shouldBe "cosmere"
                    order.createdBy shouldBe "simon"
                }
                handler.onEvent(SyncEvent.Deleted(id = "ro", revision = 2, occurredAt = 900))
                db.readingOrderDao().findById("ro")!!.deletedAt shouldBe 900L
                db.readingOrderDao().digestRows(Long.MAX_VALUE).shouldBeEmpty()
            }
        }

        test("the echo of an optimistic add carries its entry id, so it replaces the row in place") {
            withDb { db ->
                db.readingOrderBookDao().upsert(
                    ReadingOrderBookEntity(readingOrderId = "ro", bookId = "b1", syncId = "e1", position = 0, createdAt = 1),
                )
                val handler = readingOrderBooksDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onEvent(created("e1", member("e1", "ro", "b1", position = 3, revision = 5)))
                db.readingOrderBookDao().liveForOrder("ro").let { rows ->
                    rows.size shouldBe 1
                    rows.single().syncId shouldBe "e1"
                    rows.single().position shouldBe 3
                    rows.single().revision shouldBe 5
                }
            }
        }

        test("two entries for the same book in one order are two rows") {
            withDb { db ->
                val handler = readingOrderBooksDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onCatchUpItem(member("e1", "ro", "b1", position = 0, revision = 1), isTombstone = false)
                handler.onCatchUpItem(member("e2", "ro", "b1", position = 1, revision = 2), isTombstone = false)
                db.readingOrderBookDao().liveForOrder("ro").map { it.syncId } shouldContainExactly ["e1", "e2"]
            }
        }

        test("a junction tombstone from catch-up applies by entry id even though the pair is blanked") {
            withDb { db ->
                val handler = readingOrderBooksDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onCatchUpItem(member("m1", "ro", "b1", position = 0, revision = 1), isTombstone = false)
                handler.onCatchUpItem(
                    member("m1", readingOrderId = "", bookId = "", position = 0, revision = 2, deletedAt = 700),
                    isTombstone = true,
                )
                db.readingOrderBookDao().findById("m1")!!.let { row ->
                    row.deletedAt shouldBe 700L
                    row.readingOrderId shouldBe "ro"
                }
                db.readingOrderBookDao().liveForOrder("ro").shouldBeEmpty()
            }
        }

        test("an optimistic entry the server hasn't acknowledged stays out of the digest") {
            withDb { db ->
                db.readingOrderBookDao().upsert(
                    ReadingOrderBookEntity(readingOrderId = "ro", bookId = "b1", syncId = "e1", position = 0, createdAt = 1),
                )
                db.readingOrderBookDao().upsert(
                    ReadingOrderBookEntity(
                        readingOrderId = "ro",
                        bookId = "b2",
                        syncId = "e2",
                        position = 1,
                        revision = 4,
                        createdAt = 1,
                    ),
                )
                db.readingOrderBookDao().digestRows(Long.MAX_VALUE).map { it.id } shouldContainExactly ["e2"]
            }
        }

        test("an optimistic order the server hasn't acknowledged stays out of the digest") {
            withDb { db ->
                db.readingOrderDao().upsert(localOrder("made-offline", revision = 0))
                db.readingOrderDao().upsert(localOrder("synced", revision = 4))
                db.readingOrderDao().digestRows(Long.MAX_VALUE).map { it.id } shouldContainExactly ["synced"]
            }
        }

        test("discarding an unacknowledged order takes its unacknowledged entries and follow, and nothing else") {
            withDb { db ->
                val handler = readingOrdersDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                db.readingOrderDao().upsert(localOrder("ro", revision = 0))
                db.readingOrderDao().upsert(localOrder("other", revision = 0))
                db.readingOrderBookDao().upsert(localEntry("e1", "ro"))
                db.readingOrderBookDao().upsert(localEntry("x1", "other"))
                db.readingOrderFollowDao().upsert(localFollow("u1:cosmere", "ro"))
                db.readingOrderFollowDao().upsert(localFollow("u1:mistborn", "other"))

                handler.discardUnacknowledged("ro")

                db.readingOrderDao().findById("ro") shouldBe null
                db.readingOrderBookDao().findById("e1") shouldBe null
                db.readingOrderFollowDao().findById("u1:cosmere") shouldBe null
                db.readingOrderDao().findById("other")!!.id shouldBe "other"
                db.readingOrderBookDao().findById("x1")!!.syncId shouldBe "x1"
                db.readingOrderFollowDao().findById("u1:mistborn")!!.readingOrderId shouldBe "other"
            }
        }

        test("an order the server acknowledged is never discarded, nor is a book still on its way to it") {
            withDb { db ->
                val handler = readingOrdersDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                db.readingOrderDao().upsert(localOrder("ro", revision = 4))
                db.readingOrderBookDao().upsert(localEntry("e1", "ro"))

                handler.discardUnacknowledged("ro")

                db.readingOrderDao().findById("ro")!!.revision shouldBe 4
                db.readingOrderBookDao().findById("e1")!!.syncId shouldBe "e1"
            }
        }

        test("members read back first to last by position") {
            withDb { db ->
                val handler = readingOrderBooksDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onCatchUpItem(member("m1", "ro", "b1", position = 2, revision = 1), isTombstone = false)
                handler.onCatchUpItem(member("m2", "ro", "b2", position = 0, revision = 2), isTombstone = false)
                handler.onCatchUpItem(member("m3", "ro", "b3", position = 1, revision = 3), isTombstone = false)
                db.readingOrderBookDao().liveForOrder("ro").map { it.bookId } shouldContainExactly ["b2", "b3", "b1"]
            }
        }

        test("the books gate prunes memberships whose book left the viewer's scope") {
            withDb { db ->
                val domain = readingOrderBooksDomain(db)
                val handler = domain.toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onCatchUpItem(member("m1", "ro", "b1", position = 0, revision = 1), isTombstone = false)
                handler.onCatchUpItem(member("m2", "ro", "b2", position = 1, revision = 2), isTombstone = false)
                val gate = domain.accessGate!!
                val targeted = gate.delta.shouldBeInstanceOf<AccessDeltaPolicy.Targeted>()
                targeted.candidatesFor(["b1"]) shouldBe setOf("m1")
                gate.tombstoneByIds(["m1"], 1_000)
                gate.liveIds() shouldContainExactly ["m2"]
            }
        }

        test("a follow upsert and its tombstone mirror for the signed-in user") {
            withDb { db ->
                val handler = readingOrderFollowsDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry())
                handler.onEvent(created("u1:mistborn", follow(ReadingOrderChoiceKind.ORDER, "ro", revision = 1)))
                db.readingOrderFollowDao().findById("u1:mistborn")!!.let { follow ->
                    follow.choice shouldBe "ORDER"
                    follow.readingOrderId shouldBe "ro"
                    follow.seriesId shouldBe "mistborn"
                }
                handler.onEvent(SyncEvent.Deleted(id = "u1:mistborn", revision = 2, occurredAt = 800))
                db.readingOrderFollowDao().findById("u1:mistborn")!!.deletedAt shouldBe 800L
            }
        }
    })

private fun withDb(block: suspend (ListenUpDatabase) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

private fun localOrder(
    id: String,
    revision: Long,
) = ReadingOrderEntity(
    id = id,
    seriesId = "cosmere",
    name = "Mine",
    createdBy = "u1",
    revision = revision,
    createdAt = 1,
    updatedAt = 1,
)

private fun localEntry(
    id: String,
    orderId: String,
) = ReadingOrderBookEntity(readingOrderId = orderId, bookId = "b1", syncId = id, position = 0, createdAt = 1)

private fun localFollow(
    id: String,
    orderId: String,
) = ReadingOrderFollowEntity(
    id = id,
    seriesId = id.substringAfter(':'),
    choice = "ORDER",
    readingOrderId = orderId,
    createdAt = 1,
    updatedAt = 1,
)

private fun order(
    id: String,
    revision: Long,
) = ReadingOrderSyncPayload(id, "cosmere", "Ultimate Read Order", "simon", revision, updatedAt = 10, createdAt = 10)

private fun member(
    id: String,
    readingOrderId: String,
    bookId: String,
    position: Int,
    revision: Long,
    deletedAt: Long? = null,
) = ReadingOrderBookSyncPayload(id, readingOrderId, bookId, position, revision, updatedAt = 10, createdAt = 10, deletedAt = deletedAt)

private fun follow(
    kind: ReadingOrderChoiceKind,
    orderId: String?,
    revision: Long,
) = ReadingOrderFollowSyncPayload("u1:mistborn", "mistborn", kind, orderId, revision, updatedAt = 10, createdAt = 10)

private fun <T : Any> created(
    id: String,
    payload: T,
) = SyncEvent.Created(id = id, revision = 1, occurredAt = 10, clientOpId = null, payload = payload)
