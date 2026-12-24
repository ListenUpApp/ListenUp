@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.services.ImportPositionWrite
import com.calypsan.listenup.server.services.PlaybackPositionRepository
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
    ) = positions.recordPosition(
        userId = "jess",
        bookId = "tales",
        positionMs = 60 * MINUTE,
        lastPlayedAt = at,
        finished = finished,
        playbackSpeed = 1.0f,
        currentChapterId = null,
        finishedAt = finishedAt,
    )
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
