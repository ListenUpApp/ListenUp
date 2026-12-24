package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.MutableClock
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

private const val USER = "u1"
private const val BOOK = "book-1"
private const val NOW = 1_730_000_000_000L

/** One write of a place, naming only what these tests are about. */
private suspend fun PlaybackPositionRepository.play(
    at: Long,
    entryId: String? = null,
    countsFrom: Long? = null,
    questionAt: Long? = null,
): PlaybackPositionSyncPayload {
    val _ =
        recordPosition(
            userId = USER,
            bookId = BOOK,
            positionMs = at - NOW + 100_000L,
            lastPlayedAt = at,
            finished = false,
            playbackSpeed = 1.0f,
            currentChapterId = null,
            readingOrderEntryId = entryId,
            listeningCountsFrom = countsFrom,
            partsQuestionAt = questionAt,
        )
    return getPosition(USER, BOOK).shouldNotBeNull()
}

/** The part a place belongs to goes with the place; what the reader said about the book's parts only ever moves on. */
class PlaybackPositionPartsTest :
    FunSpec({
        fun positions(block: suspend PlaybackPositionRepository.() -> Unit) =
            withSqlDatabase {
                val clock = MutableClock(Instant.fromEpochMilliseconds(NOW))
                runTest { PlaybackPositionRepository(sql, ChangeBus(), SyncRegistry(), clock = clock).block() }
            }

        test("the part is stored with each accepted place, and an app that names none clears it") {
            positions {
                play(NOW - 9_000, entryId = "p1").readingOrderEntryId shouldBe "p1"
                play(NOW - 8_000, entryId = "p2").readingOrderEntryId shouldBe "p2"
                play(NOW - 8_500, entryId = "p1").readingOrderEntryId shouldBe "p2"
                play(NOW - 7_000).readingOrderEntryId shouldBe null
            }
        }

        test("a write from an old app keeps the start of counting and the answer") {
            positions {
                play(NOW - 9_000, entryId = "p1", countsFrom = 50, questionAt = 60)
                val after = play(NOW - 8_000)
                [after.readingOrderEntryId, after.listeningCountsFrom, after.partsQuestionAt] shouldBe [null, 50L, 60L]
            }
        }

        test("both times land with a write that loses to a newer place, which stays, part and all") {
            positions {
                val place = play(NOW - 5_000, entryId = "p1")
                val after = play(NOW - 9_000, countsFrom = 50, questionAt = 60)
                [after.listeningCountsFrom, after.partsQuestionAt] shouldBe [50L, 60L]
                after.readingOrderEntryId shouldBe "p1"
                after.positionMs shouldBe place.positionMs
                after.lastPlayedAt shouldBe place.lastPlayedAt
                after.revision shouldBeGreaterThan place.revision
            }
        }

        test("an earlier time never lowers a later one, one doesn't touch the other, and repeating writes nothing") {
            positions {
                play(NOW - 9_000, countsFrom = 50, questionAt = 60)
                val after = play(NOW - 8_000, countsFrom = 40, questionAt = 70)
                [after.listeningCountsFrom, after.partsQuestionAt] shouldBe [50L, 70L]
                play(NOW - 9_000, countsFrom = 45, questionAt = 70) shouldBe after
            }
        }

        test("times far in the future are held to the server's clock") {
            positions {
                val after = play(NOW, countsFrom = NOW * 2, questionAt = NOW * 2)
                after.listeningCountsFrom shouldBe NOW + SKEW_TOLERANCE_MS
                after.partsQuestionAt shouldBe NOW + SKEW_TOLERANCE_MS
            }
        }
    })
