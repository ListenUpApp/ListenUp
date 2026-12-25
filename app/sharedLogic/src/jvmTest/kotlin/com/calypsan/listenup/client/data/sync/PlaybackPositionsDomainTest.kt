package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.domains.playbackPositionsDomain
import com.calypsan.listenup.client.data.sync.domains.toHandler
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

class PlaybackPositionsDomainTest :
    FunSpec({

        test("a Created event for a book with no local row inserts the position") {
            withHandler { handler, db ->
                handler
                    .onEvent(created(payload("pos-1", "book-1", positionMs = 10_000L)))
                    .shouldBeInstanceOf<AppResult.Success<Unit>>()
                val row = db.playbackPositionDao().get(BookId("book-1"))
                row shouldNotBe null
                row!!.positionMs shouldBe 10_000L
                row.revision shouldBe 1L
            }
        }

        test("an Updated event for a book with no local row inserts the position") {
            withHandler { handler, db ->
                handler
                    .onEvent(updated(payload("pos-1", "book-1", positionMs = 20_000L, revision = 3L)))
                    .shouldBeInstanceOf<AppResult.Success<Unit>>()
                val row = db.playbackPositionDao().get(BookId("book-1"))
                row shouldNotBe null
                row!!.positionMs shouldBe 20_000L
                row.revision shouldBe 3L
            }
        }

        test("event with older lastPlayedAt than local row is a no-op (lastPlayedAt-wins policy)") {
            withHandler { handler, db ->
                // Seed a local row with a fresh lastPlayedAt
                db.playbackPositionDao().save(
                    localRow(
                        bookId = "book-1",
                        positionMs = 99_000L,
                        lastPlayedAt = 2000L,
                        revision = 5L,
                    ),
                )

                // Apply an event whose lastPlayedAt is older — must be a no-op
                handler.onEvent(
                    updated(payload("pos-1", "book-1", positionMs = 1_000L, lastPlayedAt = 1000L, revision = 6L)),
                )

                val row = db.playbackPositionDao().get(BookId("book-1"))!!
                // Local positionMs unchanged — the stale server snapshot was rejected
                row.positionMs shouldBe 99_000L
            }
        }

        test("event with equal lastPlayedAt is also a no-op (stale echo guard)") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(
                        bookId = "book-1",
                        positionMs = 99_000L,
                        lastPlayedAt = 2000L,
                        revision = 5L,
                    ),
                )

                // lastPlayedAt equal — >= test makes this a no-op too (prevents echo flicker)
                handler.onEvent(
                    updated(payload("pos-1", "book-1", positionMs = 50_000L, lastPlayedAt = 2000L, revision = 6L)),
                )

                val row = db.playbackPositionDao().get(BookId("book-1"))!!
                row.positionMs shouldBe 99_000L
            }
        }

        test("event with newer lastPlayedAt than local row is applied") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(
                        bookId = "book-1",
                        positionMs = 10_000L,
                        lastPlayedAt = 1000L,
                        revision = 2L,
                    ),
                )

                handler.onEvent(
                    updated(payload("pos-1", "book-1", positionMs = 88_000L, lastPlayedAt = 5000L, revision = 7L)),
                )

                val row = db.playbackPositionDao().get(BookId("book-1"))!!
                row.positionMs shouldBe 88_000L
                row.lastPlayedAt shouldBe 5000L
                row.revision shouldBe 7L
            }
        }

        test("applied event preserves local-only columns from the existing row") {
            withHandler { handler, db ->
                // Seed a row with local-only columns set to non-default values. `hasCustomSpeed` is
                // deliberately NOT among them any more — it is a synced field, so an inbound payload
                // is authoritative for it. See the dedicated cross-device tests below.
                db.playbackPositionDao().save(
                    localRow(
                        bookId = "book-1",
                        positionMs = 1_000L,
                        lastPlayedAt = 100L,
                        revision = 1L,
                        syncedAt = 999L,
                        finishedAt = null,
                        startedAt = 500L,
                    ),
                )

                // Apply an event with a newer lastPlayedAt — sets position fields
                handler.onEvent(
                    updated(
                        payload(
                            "pos-1",
                            "book-1",
                            positionMs = 77_000L,
                            lastPlayedAt = 9000L,
                            revision = 10L,
                        ),
                    ),
                )

                val row = db.playbackPositionDao().get(BookId("book-1"))!!
                // Wire fields updated
                row.positionMs shouldBe 77_000L
                row.lastPlayedAt shouldBe 9000L
                row.revision shouldBe 10L
                // Local-only columns preserved
                row.syncedAt shouldBe 999L
                row.startedAt shouldBe 500L
            }
        }

        test("an inbound payload with a null measuredGainDb keeps the local measurement") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(bookId = "book-1", positionMs = 10_000L, lastPlayedAt = 1_000L, revision = 1L)
                        .copy(measuredGainDb = -3.5f),
                )

                handler.onEvent(
                    updated(payload("pos-1", "book-1", positionMs = 20_000L, lastPlayedAt = 2_000L, revision = 2L)),
                )

                db.playbackPositionDao().get(BookId("book-1"))!!.measuredGainDb shouldBe -3.5f
            }
        }

        test("an inbound payload with a measuredGainDb overwrites the local one") {
            // Anti-overfit: a real remote measurement must still win.
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(bookId = "book-1", positionMs = 10_000L, lastPlayedAt = 1_000L, revision = 1L)
                        .copy(measuredGainDb = -3.5f),
                )
                handler.onEvent(
                    updated(
                        payload("pos-1", "book-1", positionMs = 20_000L, lastPlayedAt = 2_000L, revision = 2L)
                            .copy(measuredGainDb = -8.0f),
                    ),
                )
                db.playbackPositionDao().get(BookId("book-1"))!!.measuredGainDb shouldBe -8.0f
            }
        }

        test("a first-sight payload carrying a finish date stores it") {
            withHandler { handler, db ->
                handler.onEvent(
                    updated(
                        payload("pos-1", "book-1", positionMs = 20_000L, lastPlayedAt = 2_000L, revision = 2L)
                            .copy(finished = true, finishedAt = 1_730_000_000_000L),
                    ),
                )

                val row = db.playbackPositionDao().get(BookId("book-1"))!!
                row.finishedAt shouldBe 1_730_000_000_000L
                row.isFinished shouldBe true
            }
        }

        test("a finished payload with no finish date does not erase a local one") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(bookId = "book-1", lastPlayedAt = 1_000L, finishedAt = 900L).copy(isFinished = true),
                )

                handler.onEvent(updated(payload("pos-1", "book-1", lastPlayedAt = 2_000L, finished = true)))

                db.playbackPositionDao().get(BookId("book-1"))!!.finishedAt shouldBe 900L
            }
        }

        test("an unfinished payload clears the finish date of the listen before it") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(bookId = "book-1", lastPlayedAt = 1_000L, finishedAt = 900L).copy(isFinished = true),
                )

                handler.onEvent(updated(payload("pos-1", "book-1", lastPlayedAt = 2_000L, finished = false)))

                db.playbackPositionDao().get(BookId("book-1"))!!.finishedAt shouldBe null
            }
        }

        test("a first-sight payload carrying hasCustomSpeed stores the flag and the speed") {
            withHandler { handler, db ->
                handler.onEvent(
                    updated(
                        payload(
                            "pos-1",
                            "book-1",
                            positionMs = 20_000L,
                            lastPlayedAt = 2_000L,
                            revision = 2L,
                            playbackSpeed = 1.5f,
                        ).copy(hasCustomSpeed = true),
                    ),
                )

                val row = db.playbackPositionDao().get(BookId("book-1"))!!
                row.hasCustomSpeed shouldBe true
                row.playbackSpeed shouldBe 1.5f
            }
        }

        test("onCatchUpItem with isTombstone soft-deletes the position") {
            withHandler { handler, db ->
                handler.onEvent(created(payload("pos-1", "book-1")))
                handler
                    .onCatchUpItem(
                        payload("pos-1", "book-1", deletedAt = 123L, revision = 9L),
                        isTombstone = true,
                    ).shouldBeInstanceOf<AppResult.Success<Unit>>()
                val row = db.playbackPositionDao().get(BookId("book-1")).shouldNotBeNull()
                row.deletedAt shouldBe 123L
            }
        }

        test("handler self-registers under domainName 'playback_positions'") {
            val registry = ClientSyncDomainRegistry()
            val db = createInMemoryTestDatabase()
            try {
                val handler = playbackPositionsDomain(db).toHandler(RoomTransactionRunner(db), registry)
                handler.domainName shouldBe "playback_positions"
                registry.lookup("playback_positions") shouldBe handler
            } finally {
                db.close()
            }
        }

        test("an equal-stamp payload carrying a newer dismissal raises it here and moves nothing else") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(bookId = "book-1", positionMs = 99_000L, lastPlayedAt = 2000L, revision = 5L),
                )

                handler.onEvent(
                    updated(
                        payload(
                            "pos-1",
                            "book-1",
                            positionMs = 1_000L,
                            lastPlayedAt = 2000L,
                            revision = 6L,
                            finishedCardDismissedAt = 3000L,
                        ),
                    ),
                )

                val row = db.playbackPositionDao().get(BookId("book-1"))!!
                row.positionMs shouldBe 99_000L
                row.finishedCardDismissedAt shouldBe 3000L
            }
        }

        test("a stale payload's older dismissal never lowers this device's") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(bookId = "book-1", lastPlayedAt = 2000L, finishedCardDismissedAt = 5000L),
                )

                handler.onEvent(
                    updated(payload("pos-1", "book-1", lastPlayedAt = 1000L, revision = 6L, finishedCardDismissedAt = 3000L)),
                )

                db.playbackPositionDao().get(BookId("book-1"))!!.finishedCardDismissedAt shouldBe 5000L
            }
        }

        test("a newer payload that says nothing about the card keeps this device's dismissal") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(bookId = "book-1", positionMs = 1_000L, lastPlayedAt = 1000L, finishedCardDismissedAt = 5000L),
                )

                handler.onEvent(updated(payload("pos-1", "book-1", positionMs = 7_000L, lastPlayedAt = 9000L, revision = 6L)))

                val row = db.playbackPositionDao().get(BookId("book-1"))!!
                row.positionMs shouldBe 7_000L
                row.finishedCardDismissedAt shouldBe 5000L
            }
        }

        test("the times about parts in reading orders only ever rise, from stale and from newer rows") {
            withHandler { handler, db ->
                db.playbackPositionDao().save(
                    localRow(bookId = "book-1", positionMs = 99_000L, lastPlayedAt = 2000L)
                        .copy(listeningCountsFrom = 500L),
                )

                handler.onEvent(
                    updated(
                        payload("pos-1", "book-1", lastPlayedAt = 1000L, revision = 6L)
                            .copy(listeningCountsFrom = 400L, partsQuestionAt = 700L),
                    ),
                )
                val afterStale = db.playbackPositionDao().get(BookId("book-1"))!!
                afterStale.positionMs shouldBe 99_000L
                afterStale.listeningCountsFrom shouldBe 500L
                afterStale.partsQuestionAt shouldBe 700L

                handler.onEvent(
                    updated(
                        payload("pos-1", "book-1", lastPlayedAt = 3000L, revision = 7L).copy(listeningCountsFrom = 900L),
                    ),
                )
                val afterNewer = db.playbackPositionDao().get(BookId("book-1"))!!
                afterNewer.listeningCountsFrom shouldBe 900L
                afterNewer.partsQuestionAt shouldBe 700L
            }
        }

        test("the part a place belongs to comes and goes with the place") {
            withHandler { handler, db ->
                suspend fun entryId() = db.playbackPositionDao().get(BookId("book-1"))!!.readingOrderEntryId

                handler.onEvent(
                    created(payload("pos-1", "book-1", lastPlayedAt = 1000L).copy(readingOrderEntryId = "story")),
                )
                entryId() shouldBe "story"

                handler.onEvent(updated(payload("pos-1", "book-1", lastPlayedAt = 900L, revision = 2L)))
                entryId() shouldBe "story"

                handler.onEvent(updated(payload("pos-1", "book-1", lastPlayedAt = 2000L, revision = 3L)))
                entryId() shouldBe null
            }
        }
    })

// ── Fixtures ─────────────────────────────────────────────────────────────────

private fun withHandler(block: suspend (SyncDomainHandler<PlaybackPositionSyncPayload>, ListenUpDatabase) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            block(playbackPositionsDomain(db).toHandler(RoomTransactionRunner(db), ClientSyncDomainRegistry()), db)
        } finally {
            db.close()
        }
    }

private fun created(p: PlaybackPositionSyncPayload) =
    SyncEvent.Created(
        id = p.id,
        revision = p.revision,
        occurredAt = p.updatedAt,
        clientOpId = null,
        payload = p,
    )

private fun updated(p: PlaybackPositionSyncPayload) =
    SyncEvent.Updated(
        id = p.id,
        revision = p.revision,
        occurredAt = p.updatedAt,
        clientOpId = null,
        payload = p,
    )

private fun payload(
    id: String,
    bookId: String,
    positionMs: Long = 0L,
    lastPlayedAt: Long = 100L,
    revision: Long = 1L,
    finished: Boolean = false,
    playbackSpeed: Float = 1.0f,
    currentChapterId: String? = null,
    deletedAt: Long? = null,
    finishedCardDismissedAt: Long? = null,
) = PlaybackPositionSyncPayload(
    id = id,
    bookId = bookId,
    positionMs = positionMs,
    lastPlayedAt = lastPlayedAt,
    finished = finished,
    playbackSpeed = playbackSpeed,
    currentChapterId = currentChapterId,
    finishedCardDismissedAt = finishedCardDismissedAt,
    revision = revision,
    updatedAt = 200L,
    createdAt = 50L,
    deletedAt = deletedAt,
)

private fun localRow(
    bookId: String,
    positionMs: Long = 0L,
    lastPlayedAt: Long? = null,
    revision: Long = 0L,
    hasCustomSpeed: Boolean = false,
    syncedAt: Long? = null,
    finishedAt: Long? = null,
    startedAt: Long? = null,
    finishedCardDismissedAt: Long? = null,
) = PlaybackPositionEntity(
    bookId = BookId(bookId),
    positionMs = positionMs,
    playbackSpeed = 1.0f,
    hasCustomSpeed = hasCustomSpeed,
    updatedAt = 100L,
    syncedAt = syncedAt,
    lastPlayedAt = lastPlayedAt,
    isFinished = false,
    finishedAt = finishedAt,
    startedAt = startedAt,
    revision = revision,
    deletedAt = null,
    finishedCardDismissedAt = finishedCardDismissedAt,
)
