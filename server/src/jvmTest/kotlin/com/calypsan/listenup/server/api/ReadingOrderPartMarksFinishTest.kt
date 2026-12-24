@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.services.ImportPositionWrite
import com.calypsan.listenup.server.services.PlaybackPositionRepository
import com.calypsan.listenup.server.services.RelistenUndo
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.MutableClock
import com.calypsan.listenup.server.testing.makeBookAccessible
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

private const val NOW = 1_800_000_000_000L
private const val DAY = 86_400_000L
private const val MARKS = "reading_order_part_marks"

/** Jess can see `tales`, with the parts `p1` and `p2`, and `other`, with the part `o1`. */
private class Finishes(
    val deps: ReadingOrderDeps,
    val maker: ReadingOrderServiceImpl,
) {
    val positions =
        PlaybackPositionRepository(
            db = deps.dbs.sql,
            bus = deps.hierarchy.bus,
            registry = SyncRegistry(),
            clock = deps.clock,
            partMarks = deps.marks,
        )

    suspend fun mark(
        part: String,
        finishedAt: Long? = null,
        countsFrom: Long? = null,
        user: String = "jess",
    ) = deps
        .serviceAs(user)
        .markReadingOrderPart(ReadingOrderEntryId(part), finishedAt, countsFrom)
        .shouldBeInstanceOf<AppResult.Success<Unit>>()

    suspend fun markOn(
        part: String,
        user: String = "jess",
    ): ReadingOrderPartMarkSyncPayload = deps.marks.findLive("$user:$part").shouldNotBeNull()

    /** Jess's device saves a place in `tales` at the time [at]. */
    suspend fun save(
        at: Long,
        finished: Boolean,
        finishedAt: Long? = null,
        recordedAt: Long? = null,
        isUndo: Boolean = false,
    ) = positions.recordPositionDetailed(
        userId = "jess",
        bookId = "tales",
        positionMs = 60 * MINUTE,
        lastPlayedAt = at,
        finished = finished,
        playbackSpeed = 1.0f,
        currentChapterId = null,
        finishedAt = finishedAt,
        finishRecordedAt = recordedAt,
        undo = RelistenUndo(deviceLabel = "Jess's phone").takeIf { isUndo },
    )

    /** The time the finish on record was made, as the server keeps it. */
    fun finishRecordedAt(): Long? =
        deps.dbs.sql.playbackPositionsQueries
            .finishRecordedAt(user_id = "jess", book_id = "tales")
            .executeAsOneOrNull()
            ?.finish_recorded_at
}

private fun finishes(block: suspend Finishes.() -> Unit) =
    withSqlDatabase {
        sql.seedTestLibraryAndFolder()
        sql.seedTestUser("jess")
        sql.seedTestUser("kim")
        val deps = makeReadingOrderDeps(this).copy(clock = MutableClock(Instant.fromEpochMilliseconds(NOW)))
        runTest {
            val maker = deps.partedOrder()
            deps.scanStories(deps.hierarchy.seriesRepo.resolveOrCreate("Lantern Coast"), book = "other")
            for (user in ["jess", "kim"]) {
                for (book in ["tales", "other"]) makeBookAccessible(sql, driver, bookId = book, viewerId = user)
            }
            maker.add("p1", stories(2, 4))
            maker.add("p2", stories(5))
            maker.add("o1", stories(1).copy(bookId = BookId("other")))
            Finishes(deps, maker).block()
        }
    }

/** Finishing the whole book outdoes "not finished" on its parts, or they would stay open inside a finished book. */
class ReadingOrderPartMarksFinishTest :
    FunSpec({
        test("a finish by hand, dated before the marks, clears where counting starts and leaves what was marked finished") {
            finishes {
                mark("p1", countsFrom = NOW - 10)
                mark("p2", finishedAt = 5, countsFrom = NOW - 20)
                val before = markOn("p1")
                val bus = deps.hierarchy.bus
                val sentBefore = bus.subscribe().replayCache.size

                save(NOW, finished = true, finishedAt = NOW - DAY)

                val after = markOn("p1")
                [after.finishedAt, after.countsFrom] shouldBe [null, null]
                after.revision shouldBeGreaterThan before.revision
                markOn("p2").let { mark -> [mark.finishedAt, mark.countsFrom] shouldBe [5L, null] }
                bus
                    .subscribe()
                    .replayCache
                    .drop(sentBefore)
                    .filter { it.repo.domainName == MARKS }
                    .map { it.event.id to it.userId } shouldContainExactlyInAnyOrder
                    ["jess:p1" to "jess", "jess:p2" to "jess"]
            }
        }

        test("a finish by playing to the end clears it too") {
            finishes {
                mark("p1", countsFrom = NOW - 5_000)
                save(NOW - 4_000, finished = false)
                markOn("p1").countsFrom shouldBe NOW - 5_000
                save(NOW, finished = true, finishedAt = NOW)
                markOn("p1").countsFrom shouldBe null
            }
        }

        test("an imported finish that becomes the current one clears it, and one that loses doesn't") {
            finishes {
                fun imported(at: Long) =
                    ImportPositionWrite(
                        userId = "jess",
                        bookId = "tales",
                        positionMs = 60 * MINUTE,
                        lastPlayedAt = at,
                        finished = true,
                        playbackSpeed = 1.0f,
                        currentChapterId = null,
                        finishedAt = at,
                    )
                save(NOW - 5_000, finished = false)
                mark("p1", countsFrom = NOW - 9_000)
                positions.recordAllForImport([imported(NOW - 6_000)])
                markOn("p1").countsFrom shouldBe NOW - 9_000
                positions.recordAllForImport([imported(NOW - 1_000)])
                markOn("p1").countsFrom shouldBe null
                finishRecordedAt() shouldBe NOW - 1_000
            }
        }

        test("a finish that arrives late from an offline device clears older marks only") {
            finishes {
                save(NOW - 9_000, finished = false)
                mark("p1", countsFrom = NOW - 1_000)
                mark("p2", countsFrom = NOW - 7_000)
                val newer = markOn("p1")

                save(NOW - 5_000, finished = true, finishedAt = NOW - 5_000)

                markOn("p1") shouldBe newer
                markOn("p2").countsFrom shouldBe null
            }
        }

        test("a finish that loses to a newer place clears nothing") {
            finishes {
                mark("p1", countsFrom = NOW - 9_000)
                save(NOW - 1_000, finished = false)
                save(NOW - 5_000, finished = true, finishedAt = NOW - 5_000)
                markOn("p1").countsFrom shouldBe NOW - 9_000
            }
        }

        test("another listener's marks, and marks on another book's parts, are untouched") {
            finishes {
                mark("p1", countsFrom = NOW - 10, user = "kim")
                mark("o1", countsFrom = NOW - 10)
                val untouched = [markOn("p1", user = "kim"), markOn("o1")]
                save(NOW, finished = true, finishedAt = NOW)
                [markOn("p1", user = "kim"), markOn("o1")] shouldBe untouched
            }
        }

        test("other saves of a book that stays finished keep a newer mark, until it gets another finish date") {
            finishes {
                save(NOW - 9_000, finished = true, finishedAt = NOW - DAY)
                mark("p1", countsFrom = NOW - 5_000)
                val stored = markOn("p1")
                save(NOW - 4_000, finished = true, finishedAt = NOW - DAY)
                save(NOW - 3_000, finished = true)
                markOn("p1") shouldBe stored
                save(NOW, finished = true, finishedAt = NOW - 2 * DAY)
                markOn("p1").countsFrom shouldBe null
            }
        }

        test("a finish from an app that says only that the book is finished clears it") {
            finishes {
                mark("p1", countsFrom = NOW - 5_000)
                save(NOW - 1_000, finished = true)
                markOn("p1").countsFrom shouldBe null
                finishRecordedAt() shouldBe NOW - 1_000
            }
        }

        test("a mark that arrives after a finish made later, or at the same moment, no longer moves the start of counting") {
            finishes {
                save(NOW - 5_000, finished = true, finishedAt = NOW - DAY)
                mark("p1", finishedAt = 5, countsFrom = NOW - 6_000)
                markOn("p1").let { mark -> [mark.finishedAt, mark.countsFrom] shouldBe [5L, null] }
                mark("p2", countsFrom = NOW - 5_000)
                markOn("p2").countsFrom shouldBe null
                mark("p2", countsFrom = NOW - 4_999)
                markOn("p2").countsFrom shouldBe NOW - 4_999
            }
        }

        test("on equal times the finish wins, whichever comes first") {
            finishes {
                mark("p1", countsFrom = NOW - 5_000)
                save(NOW - 5_000, finished = true, finishedAt = NOW - DAY)
                markOn("p1").countsFrom shouldBe null
                mark("p1", countsFrom = NOW - 5_000)
                markOn("p1").countsFrom shouldBe null
            }
        }

        test("a late mark is answered even when nothing of it is left to store") {
            finishes {
                save(NOW - 5_000, finished = true)
                mark("p1")
                mark("p1", countsFrom = NOW - 6_000)
                val first = markOn("p1")
                mark("p1", countsFrom = NOW - 6_000)
                markOn("p1").revision shouldBeGreaterThan first.revision
            }
        }

        test("a save that replaced a queued finish keeps the time the finish was made, so a mark in between stands") {
            finishes {
                mark("p1", countsFrom = NOW - 3_000)
                mark("p2", countsFrom = NOW - 6_000)
                save(NOW - 1_000, finished = true, finishedAt = NOW - DAY, recordedAt = NOW - 5_000)
                markOn("p1").countsFrom shouldBe NOW - 3_000
                markOn("p2").countsFrom shouldBe null
                finishRecordedAt() shouldBe NOW - 5_000
            }
        }

        test("a fast clock can't make a finish, or a mark, later than now") {
            finishes {
                save(NOW + 1_000, finished = true, recordedAt = NOW + DAY)
                finishRecordedAt() shouldBe NOW
                (deps.clock as MutableClock).instant += 10.milliseconds
                mark("p1", countsFrom = NOW + DAY)
                markOn("p1").countsFrom shouldBe NOW + 10
            }
        }

        test("without its own time, a finish from a fast clock is made now as well") {
            finishes {
                save(NOW + 1_000, finished = true)
                finishRecordedAt() shouldBe NOW
            }
        }

        // A phone more than five minutes fast: only then is what it sends again stored a second time.
        for (hasOwnTime in [true, false]) {
            for (retryAfter in [2.minutes, 10.minutes]) {
                val app = if (hasOwnTime) "an app that says when it was made" else "an older app"
                test("a finish from a fast clock, sent again $retryAfter later by $app, is still the same finish") {
                    finishes {
                        val clock = deps.clock as MutableClock
                        val ahead = NOW + 6 * MINUTE

                        suspend fun send() = save(ahead, finished = true, finishedAt = ahead, recordedAt = ahead.takeIf { hasOwnTime })
                        send()
                        finishRecordedAt() shouldBe NOW
                        clock.instant += 1.minutes
                        mark("p1", countsFrom = NOW + MINUTE)
                        val stored = markOn("p1")

                        clock.instant += retryAfter
                        send()

                        markOn("p1") shouldBe stored
                        finishRecordedAt() shouldBe NOW
                    }
                }
            }
        }

        test("a finished book's save from a fast clock is no new finish, and a true one afterwards still is") {
            finishes {
                val clock = deps.clock as MutableClock
                save(NOW - 9_000, finished = true, recordedAt = NOW - 9_000)
                mark("p1", countsFrom = NOW - 5_000)
                save(NOW + 1_000, finished = true, recordedAt = NOW + 1_000)
                markOn("p1").countsFrom shouldBe NOW - 5_000
                finishRecordedAt() shouldBe NOW - 9_000

                clock.instant += 1.minutes
                save(NOW + 30_000, finished = true, finishedAt = NOW + 30_000, recordedAt = NOW + 30_000)
                markOn("p1").countsFrom shouldBe null
                finishRecordedAt() shouldBe NOW + 30_000
            }
        }

        test("a second save of a finished book leaves the recorded time, and a finish after a re-listen moves it") {
            finishes {
                save(NOW - 9_000, finished = true, finishedAt = NOW - DAY, recordedAt = NOW - 9_000)
                save(NOW - 8_000, finished = true, finishedAt = NOW - DAY)
                save(NOW - 7_000, finished = true)
                save(NOW - 6_000, finished = true, finishedAt = NOW - DAY, recordedAt = NOW - 9_000)
                finishRecordedAt() shouldBe NOW - 9_000

                save(NOW - 5_000, finished = false)
                finishRecordedAt() shouldBe null
                save(NOW - 4_000, finished = true, finishedAt = NOW - 4_000)
                finishRecordedAt() shouldBe NOW - 4_000
            }
        }

        test("a re-listen that happened offline, and only shows as another finish, moves it too") {
            finishes {
                save(NOW - 9_000, finished = true, finishedAt = NOW - 9_000)
                save(NOW - 5_000, finished = true, finishedAt = NOW - 5_000)
                finishRecordedAt() shouldBe NOW - 5_000
                save(NOW - 1_000, finished = true, finishedAt = NOW - 5_000, recordedAt = NOW - 2_000)
                finishRecordedAt() shouldBe NOW - 2_000
            }
        }

        test("starting a finished book again takes its finish time away and leaves the marks as the finish left them") {
            finishes {
                mark("p1", finishedAt = 5, countsFrom = NOW - 9_000)
                save(NOW - 8_000, finished = true, finishedAt = NOW - DAY)
                val cleared = markOn("p1")
                cleared.countsFrom shouldBe null

                save(NOW - 7_000, finished = false)

                finishRecordedAt() shouldBe null
                positions
                    .getPosition("jess", "tales")
                    .shouldNotBeNull()
                    .finishedAt shouldBe null
                markOn("p1") shouldBe cleared
            }
        }

        test("after a restart the old finish decides nothing: a mark stands, however old, until the next finish") {
            finishes {
                save(NOW - 8_000, finished = true)
                save(NOW - 7_000, finished = false)
                mark("p1", countsFrom = NOW - 9_000)
                mark("p2", countsFrom = NOW - 1_000)
                markOn("p1").countsFrom shouldBe NOW - 9_000

                save(NOW - 6_000, finished = false)
                markOn("p1").countsFrom shouldBe NOW - 9_000
                save(NOW - 5_000, finished = true)
                markOn("p1").countsFrom shouldBe null
                markOn("p2").countsFrom shouldBe NOW - 1_000
            }
        }

        test("an undo that puts the old finish back leaves the marks made since, and a real finish then clears them") {
            finishes {
                save(NOW - 9_000, finished = true, finishedAt = NOW - DAY)
                mark("p1", countsFrom = NOW - 7_000)
                val marked = markOn("p1")
                save(NOW - 6_000, finished = false)

                save(NOW - 5_000, finished = true, finishedAt = NOW - DAY, isUndo = true)
                markOn("p1") shouldBe marked
                save(NOW - 4_000, finished = true, finishedAt = NOW - DAY)
                markOn("p1") shouldBe marked

                save(NOW - 1_000, finished = true, finishedAt = NOW - 1_000)
                markOn("p1").countsFrom shouldBe null
            }
        }

        test("an undo that is the first the server hears of a finish clears older marks, as that finish would have") {
            finishes {
                save(NOW - 9_000, finished = false)
                mark("p1", countsFrom = NOW - 7_000)

                save(NOW - 5_000, finished = true, finishedAt = NOW - 6_000, isUndo = true)

                markOn("p1").countsFrom shouldBe null
                finishRecordedAt() shouldBe NOW - 5_000
            }
        }

        test("an app that doesn't say when it was made, marking the book finished before its undo was sent, clears too") {
            finishes {
                save(NOW - 9_000, finished = true, finishedAt = NOW - DAY)
                mark("p1", countsFrom = NOW - 7_000)
                save(NOW - 6_000, finished = false)

                save(NOW - 1_000, finished = true, finishedAt = NOW - 1_000, isUndo = true)

                markOn("p1").countsFrom shouldBe null
            }
        }

        test("a book marked finished before its undo was sent is finished now, though the undo's flag came along") {
            finishes {
                save(NOW - 9_000, finished = true, finishedAt = NOW - DAY)
                mark("p1", countsFrom = NOW - 7_000)
                save(NOW - 6_000, finished = false)

                save(NOW - 1_000, finished = true, finishedAt = NOW, recordedAt = NOW - 1_000, isUndo = true)

                markOn("p1").countsFrom shouldBe null
                finishRecordedAt() shouldBe NOW - 1_000
            }
        }

        test("an unfinished place that arrives too late takes nothing back") {
            finishes {
                save(NOW - 5_000, finished = true)
                save(NOW - 6_000, finished = false)
                finishRecordedAt() shouldBe NOW - 5_000
                mark("p1", countsFrom = NOW - 6_000)
                markOn("p1").countsFrom shouldBe null
            }
        }

        test("answering the question about the parts leaves the recorded time alone") {
            finishes {
                save(NOW - 5_000, finished = true)
                positions.recordPosition(
                    userId = "jess",
                    bookId = "tales",
                    positionMs = 0,
                    lastPlayedAt = NOW - 6_000,
                    finished = false,
                    playbackSpeed = 1.0f,
                    currentChapterId = null,
                    partsQuestionAt = NOW,
                )
                positions
                    .getPosition("jess", "tales")
                    .shouldNotBeNull()
                    .partsQuestionAt shouldBe NOW
                finishRecordedAt() shouldBe NOW - 5_000
            }
        }

        test("a part taken out of its order isn't left open for when it is put back") {
            finishes {
                mark("p1", countsFrom = NOW - 10)
                maker.removeReadingOrderEntry(PARTED, ReadingOrderEntryId("p1"))
                save(NOW, finished = true, finishedAt = NOW)
                markOn("p1").countsFrom shouldBe null
            }
        }

        test("the finish and the marks are stored together or not at all") {
            finishes {
                mark("p1", countsFrom = NOW - 10)
                deps.dbs.driver.execute(
                    null,
                    "CREATE TRIGGER marks_fail BEFORE UPDATE ON reading_order_part_marks BEGIN SELECT RAISE(ABORT, 'no'); END",
                    0,
                )
                shouldThrowAny { save(NOW, finished = true, finishedAt = NOW) }
                positions.getPosition("jess", "tales") shouldBe null
            }
        }
    })
