@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.api.sync.ChapterSource
import com.calypsan.listenup.api.sync.ReadingOrderPartSyncPayload
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/** An order whose one part, `p1`, is Glass Harbour: chapters 2 to 4 of `tales`. */
private class Rescans(
    val deps: ReadingOrderDeps,
    val coast: SeriesId,
) {
    suspend fun part(): ReadingOrderPartSyncPayload = deps.parts.findAny(ReadingOrderEntryId("p1")).shouldNotBeNull()

    suspend fun scan(chapters: List<BookChapterPayload>) = deps.scanStories(coast, chapters)
}

private fun rescans(block: suspend Rescans.() -> Unit) =
    withSqlDatabase {
        sql.seedTestLibraryAndFolder()
        val deps = makeReadingOrderDeps(this)
        runTest {
            deps.partedOrder().add("p1", stories(2, 4, name = "Glass Harbour"))
            Rescans(deps, deps.hierarchy.seriesRepo.resolveOrCreate("Lantern Coast")).block()
        }
    }

/** A part is found again in the very transaction that replaces its book's chapters. */
class ReadingOrderPartsRescanTest :
    FunSpec({
        test("a rescan that changes nothing writes nothing about the part") {
            rescans {
                val before = part()
                scan(chaptersNamed(STORIES))
                part() shouldBe before
            }
        }

        test("a renamed chapter gives its new name to the end, not to the part") {
            rescans {
                scan(chaptersNamed(STORIES.map { if (it == "Glass Harbour 1") "Prologue" else it }))
                part().let { part ->
                    part.first.title shouldBe "Prologue"
                    part.name shouldBe "Glass Harbour"
                    part.chaptersLost shouldBe false
                }
            }
        }

        test("an intro of twenty seconds moves the part along, tells every device once, and is no edit of the order") {
            rescans {
                val order = deps.orders.findLive("ro")
                val intro = BookChapterPayload(id = "", title = "Intro", duration = 20_000, startTime = 0)
                val bus = deps.hierarchy.bus
                val before = bus.subscribe().replayCache.size
                scan([intro] + chaptersNamed(STORIES, startMs = 20_000))

                part().let { part ->
                    part.first.number shouldBe 3
                    part.first.startMs shouldBe 10 * MINUTE + 20_000
                    part.last.number shouldBe 5
                    part.endMs shouldBe 40 * MINUTE + 20_000
                }
                deps.orders.findLive("ro") shouldBe order
                bus
                    .subscribe()
                    .replayCache
                    .drop(before)
                    .count { it.repo.domainName == "reading_order_parts" } shouldBe 1
            }
        }

        test("chapters that can't be found leave the part where it was, flagged once, until they are back") {
            rescans {
                val before = part()
                for (gone in [
                    chaptersNamed(["One", "Two", "Three"], startMs = 5 * MINUTE),
                    chaptersNamed(["Four", "Five", "Six"], startMs = 5 * MINUTE),
                    [],
                ]) {
                    scan(gone)
                    part().let { it shouldBe before.copy(chaptersLost = true, revision = it.revision, updatedAt = it.updatedAt) }
                }
                val flagged = part()
                scan([])
                part() shouldBe flagged

                scan(chaptersNamed(STORIES))
                part().let { it shouldBe before.copy(revision = it.revision, updatedAt = it.updatedAt) }
            }
        }

        test("chapters someone edited by hand survive a rescan, so the part does too") {
            rescans {
                val byHand =
                    bookInSeries("tales", coast, 9.0)
                        .copy(chapters = chaptersNamed(STORIES), totalDuration = 60 * MINUTE, chapterSource = ChapterSource.USER)
                deps.hierarchy.bookRepo
                    .upsert(byHand)
                    .shouldBeInstanceOf<AppResult.Success<*>>()
                val before = part()
                scan(chaptersNamed(["One"]))
                part() shouldBe before
            }
        }

        test("an edit of the chapters by hand finds the part again as a rescan does") {
            rescans {
                val edited =
                    bookInSeries("tales", coast, 9.0)
                        .copy(chapters = storiesAfterAPreface(), totalDuration = 65 * MINUTE, chapterSource = ChapterSource.USER)
                deps.hierarchy.bookRepo
                    .upsert(edited)
                    .shouldBeInstanceOf<AppResult.Success<*>>()
                part().first.number shouldBe 3
            }
        }

        test("chapters and part change together or not at all") {
            rescans {
                val before = part()
                val dbs = deps.dbs
                // Fails the scan after the chapters were replaced and the part was flagged.
                dbs.driver.execute(
                    null,
                    "CREATE TRIGGER scan_fails BEFORE DELETE ON book_audio_files BEGIN SELECT RAISE(ABORT, 'scan failed'); END",
                    0,
                )
                val lost = bookInSeries("tales", coast, 9.0).copy(chapters = [])
                shouldThrowAny { deps.hierarchy.bookRepo.upsert(lost) }

                part() shouldBe before
                dbs.sql.bookChaptersQueries
                    .selectByBookIds(["tales"])
                    .executeAsList()
                    .size shouldBe STORIES.size
                dbs.driver.execute(null, "DROP TRIGGER scan_fails", 0)
                deps.hierarchy.bookRepo
                    .upsert(lost)
                    .shouldBeInstanceOf<AppResult.Success<*>>()
                part().chaptersLost shouldBe true
            }
        }
    })
