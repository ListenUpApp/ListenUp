package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.api.sync.SyncPage
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.sync.testing.partMarkSender
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

private const val STORY = "u1:story"

/** A mark on a part doesn't replace what the reader said later on another device, however late it is sent. */
class PartMarkSenderTest :
    FunSpec({
        test("a mark the server has heard nothing newer about is sent") {
            markSpec {
                saysHere(at = 100, finishedAt = 100)
                send() shouldBe AppResult.Success(Unit)
                server.told shouldContainExactly [Said(finishedAt = 100)]
            }
        }

        [
            "marked as not finished, after it was heard" to Said(countsFrom = 200),
            "marked as not finished, with nothing heard" to Said(),
        ].forEach { [what, theirs] ->
            test("a finish made offline leaves the part as it was $what on another device since") {
                markSpec {
                    saysHere(at = 100, finishedAt = 100)
                    server.stands(theirs, storedAt = 200)

                    send() shouldBe AppResult.Success(Unit)
                    server.told.shouldBeEmpty()
                }
            }
        }

        test("a mark made after another device's replaces it") {
            markSpec {
                saysHere(at = 300, finishedAt = null, countsFrom = 300)
                server.stands(Said(finishedAt = 200), storedAt = 200)

                send() shouldBe AppResult.Success(Unit)
                server.told shouldContainExactly [Said(countsFrom = 300)]
            }
        }

        test("a part finished on two devices keeps the first day") {
            markSpec {
                saysHere(at = 300, finishedAt = 300)
                server.stands(Said(finishedAt = 200), storedAt = 200)

                send() shouldBe AppResult.Success(Unit)
                server.told.shouldBeEmpty()
            }
        }

        test("an undo right after its mark is sent, though the server's clock is ahead") {
            markSpec {
                saysHere(at = 100, finishedAt = 100)
                send() shouldBe AppResult.Success(Unit)
                server.stands(Said(finishedAt = 100), storedAt = 9_000)

                saysHere(at = 110, finishedAt = null)
                send() shouldBe AppResult.Success(Unit)
                server.told shouldContainExactly [Said(finishedAt = 100), Said()]
            }
        }

        test("what the server changed itself, when it heard that the book was finished, is nothing the reader said") {
            markSpec {
                db.playbackPositionDao().save(
                    PlaybackPositionEntity(
                        bookId = BookId("book-story"),
                        positionMs = 1_000,
                        playbackSpeed = 1f,
                        updatedAt = 90,
                        isFinished = true,
                    ),
                )
                saysHere(at = 100, finishedAt = null, countsFrom = 100)
                server.stands(Said(), storedAt = 200)

                send() shouldBe AppResult.Success(Unit)
                server.told shouldContainExactly [Said(countsFrom = 100)]
            }
        }

        test("a finish made offline before another device's is sent, for the first day counts") {
            markSpec {
                saysHere(at = 100, finishedAt = 100)
                server.stands(Said(finishedAt = 200), storedAt = 200)

                send() shouldBe AppResult.Success(Unit)
                server.told shouldContainExactly [Said(finishedAt = 100)]
            }
        }

        test("two devices that finished a part tell the server once each, and then agree") {
            markSpec {
                server.now = 1_000
                saysHere(at = 100, finishedAt = 100)
                val _ = send()
                val phone = checkNotNull(db.readingOrderPartMarkDao().findById(STORY))

                saysHere(at = 200, finishedAt = 200)
                anotherAppStarts()
                val _ = send()
                server.told shouldContainExactly [Said(finishedAt = 100)]

                db.readingOrderPartMarkDao().upsert(phone)
                anotherAppStarts()
                val _ = send()
                server.told shouldContainExactly [Said(finishedAt = 100)]
            }
        }

        context("a finish the server gave a time of its own, for its clock is behind") {
            test("is taken back by an undo sent right after it") {
                markSpec {
                    server.now = 95
                    server.storesAfterMs = 20
                    saysHere(at = 100, finishedAt = 100)
                    val _ = send()

                    saysHere(at = 0, finishedAt = null)
                    val _ = send()
                    server.told shouldContainExactly [Said(finishedAt = 100), Said()]
                }
            }

            test("is known again when its answer was lost, and sent once more") {
                markSpec {
                    server.now = 95
                    server.losesAnswer = true
                    saysHere(at = 100, finishedAt = 100)
                    send().shouldBeInstanceOf<AppResult.Failure>()

                    saysHere(at = 0, finishedAt = null)
                    send() shouldBe AppResult.Success(Unit)
                    server.told shouldContainExactly [Said(finishedAt = 100), Said()]
                }
            }

            test("is left to another device that has marked the part since, by an undo that comes later") {
                markSpec {
                    server.now = 95
                    saysHere(at = 100, finishedAt = 100)
                    val _ = send()
                    server.stands(Said(finishedAt = 98), storedAt = 98)

                    saysHere(at = 0, finishedAt = null)
                    val _ = send()
                    server.told shouldContainExactly [Said(finishedAt = 100)]
                }
            }
        }

        test("an undo brings back the finish of another device that the undone one had replaced") {
            markSpec {
                server.now = 1_000
                server.stands(Said(finishedAt = 200), storedAt = 200)
                saysHere(at = 100, finishedAt = 100)
                val _ = send()

                saysHere(at = 0, finishedAt = null)
                val _ = send()
                server.told shouldContainExactly [Said(finishedAt = 100), Said(finishedAt = 200)]
            }
        }

        test("an undo made while the finish was being sent does so too") {
            markSpec {
                server.now = 1_000
                server.stands(Said(finishedAt = 200), storedAt = 200)
                saysHere(at = 0, finishedAt = null)
                send(Said(finishedAt = 100)) shouldBe AppResult.Success(Unit)

                val _ = send()
                server.told shouldContainExactly [Said(finishedAt = 100), Said(finishedAt = 200)]
            }
        }

        test("a finish that replaced another device's is gone once the reader says so themselves") {
            markSpec {
                server.now = 1_000
                server.stands(Said(finishedAt = 200), storedAt = 200)
                saysHere(at = 100, finishedAt = 100)
                val _ = send()

                saysHere(at = 300, finishedAt = null)
                val _ = send()
                server.told shouldContainExactly [Said(finishedAt = 100), Said()]
            }
        }

        test("another device's mark is found behind a page of others") {
            markSpec {
                saysHere(at = 100, finishedAt = 100)
                server.isPaged = true
                server.stands(Said(), storedAt = 200)

                send() shouldBe AppResult.Success(Unit)
                server.told.shouldBeEmpty()
            }
        }

        test("a server that can't say what it has is told nothing yet") {
            markSpec {
                saysHere(at = 100, finishedAt = 100)
                server.isSilent = true

                send().shouldBeInstanceOf<AppResult.Failure>()
                server.told.shouldBeEmpty()
            }
        }
    })

private fun markSpec(block: suspend MarkRig.() -> Unit) =
    runTest {
        val rig = MarkRig(createInMemoryTestDatabase())
        try {
            rig.db.readingOrderPartDao().upsert(unsentPart("story", "order", revision = 1))
            rig.block()
        } finally {
            rig.db.close()
        }
    }

/** What the reader said about the part. */
private data class Said(
    val finishedAt: Long? = null,
    val countsFrom: Long? = null,
)

private class MarkRig(
    val db: ListenUpDatabase,
) {
    val server = MarkServer()
    private var sender = newSender()

    private fun newSender() =
        partMarkSender(
            readingOrders = RpcChannel.forTest(server.readingOrders),
            syncStream = RpcChannel.forTest(server),
            db = db,
        )

    /** What was sent so far is another device's from here on, or this one's from before it started again. */
    fun anotherAppStarts() {
        sender = newSender()
    }

    /** The reader said this on this device, which has not heard from the server about the mark before. */
    suspend fun saysHere(
        at: Long,
        finishedAt: Long?,
        countsFrom: Long? = null,
    ) = db.readingOrderPartMarkDao().upsert(
        ReadingOrderPartMarkEntity(
            id = STORY,
            entryId = "story",
            finishedAt = finishedAt,
            countsFrom = countsFrom,
            createdAt = at,
            updatedAt = at,
        ),
    )

    suspend fun send(): AppResult<Unit> {
        val mark = checkNotNull(db.readingOrderPartMarkDao().findById(STORY))
        return send(Said(mark.finishedAt, mark.countsFrom))
    }

    /** Sends what was queued, whatever this device says by now. */
    suspend fun send(queued: Said): AppResult<Unit> =
        sender.send(STORY, ReadingOrderPartMarkMutation("story", queued.finishedAt, queued.countsFrom))
}

/** A server with one mark at most on the part, and one on another part. */
private class MarkServer : FakeSyncStreamService() {
    val told = mutableListOf<Said>()
    private var mark: ReadingOrderPartMarkSyncPayload? = null
    private var revision = 8L

    /** What time the server makes it, once it is to keep what it is told. */
    var now: Long? = null

    /** How much later than that it stores a mark. */
    var storesAfterMs = 0L
    var losesAnswer = false
    var isPaged = false
    var isSilent = false

    val readingOrders: ReadingOrderService =
        mock(MockMode.autoUnit) {
            everySuspend { markReadingOrderPart(any(), any(), any()) } calls
                { [_: ReadingOrderEntryId, finishedAt: Long?, countsFrom: Long?] ->
                    told += Said(finishedAt, countsFrom)
                    keep(finishedAt, countsFrom)
                    if (losesAnswer) {
                        losesAnswer = false
                        AppResult.Failure(TransportError.NetworkUnavailable())
                    } else {
                        AppResult.Success(Unit)
                    }
                }
        }

    fun stands(
        said: Said,
        storedAt: Long,
    ) {
        mark = payload(STORY, said, storedAt, revision = ++revision)
    }

    /** As the server does: no mark is later than its own clock. */
    private fun keep(
        finishedAt: Long?,
        countsFrom: Long?,
    ) {
        val limit = now ?: return
        stands(Said(finishedAt?.coerceAtMost(limit), countsFrom?.coerceAtMost(limit)), storedAt = limit + storesAfterMs)
    }

    override suspend fun pullDomain(
        domain: String,
        since: Long,
        limit: Int,
    ): AppResult<SyncPage> {
        if (isSilent) return AppResult.Failure(TransportError.NetworkUnavailable())
        val rows = listOfNotNull(payload("u1:other", Said(finishedAt = 5), storedAt = 5, revision = 7), mark)
        val left = rows.filter { it.revision > since }
        val page = if (isPaged) left.take(1) else left
        return AppResult.Success(
            syncPageOf(
                domain = domain,
                serializer = SyncDomains.READING_ORDER_PART_MARKS.serializer,
                items = page,
                nextCursor = page.lastOrNull()?.revision,
                hasMore = page.size < left.size,
            ),
        )
    }

    private fun payload(
        id: String,
        said: Said,
        storedAt: Long,
        revision: Long,
    ) = ReadingOrderPartMarkSyncPayload(
        id = id,
        entryId = id.substringAfter(':'),
        finishedAt = said.finishedAt,
        countsFrom = said.countsFrom,
        revision = revision,
        updatedAt = storedAt,
        createdAt = 1,
    )
}
