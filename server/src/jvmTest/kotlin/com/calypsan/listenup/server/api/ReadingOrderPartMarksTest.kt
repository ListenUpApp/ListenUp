@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.DomainDigest
import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.sync.ReadingOrderPartMarkRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.MutableClock
import com.calypsan.listenup.server.testing.makeBookAccessible
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldFailWith
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

private const val NOW = 1_800_000_000_000L
private const val MARKS = "reading_order_part_marks"
private val P1 = ReadingOrderEntryId("p1")

/** `p1` is chapters 2 to 4 of `tales`; jess can see that book, kim can't, and neither may edit the order. */
private fun marking(block: suspend ReadingOrderDeps.(maker: ReadingOrderServiceImpl) -> Unit) =
    withSqlDatabase {
        sql.seedTestLibraryAndFolder()
        sql.seedTestUser("jess")
        sql.seedTestUser("kim")
        val deps = makeReadingOrderDeps(this).copy(clock = MutableClock(Instant.fromEpochMilliseconds(NOW)))
        runTest {
            val maker = deps.partedOrder()
            makeBookAccessible(sql, driver, bookId = "tales", viewerId = "jess")
            maker.add("p1", stories(2, 4))
            deps.block(maker)
        }
    }

private suspend fun ReadingOrderDeps.mark(
    user: String,
    finishedAt: Long? = null,
    countsFrom: Long? = null,
): AppResult<Unit> = serviceAs(user).markReadingOrderPart(P1, finishedAt, countsFrom)

private suspend fun ReadingOrderDeps.markOf(user: String): ReadingOrderPartMarkSyncPayload? = marks.findLive("$user:p1")

/** Both things a mark can say. */
private fun ReadingOrderPartMarkSyncPayload.said() = [finishedAt, countsFrom]

private fun AppResult<Unit>.shouldSucceed() = shouldBeInstanceOf<AppResult.Success<Unit>>()

/** What someone marks by hand on a part is theirs alone, and lasts as long as the part is the same story. */
class ReadingOrderPartMarksTest :
    FunSpec({
        test("anyone who can see the part marks it, for themselves only") {
            marking { maker ->
                mark("jess", finishedAt = 5, countsFrom = 6).shouldSucceed()
                maker.markReadingOrderPart(P1, finishedAt = 7, countsFrom = null).shouldSucceed()

                for ([user, role, finishedAt] in [Triple("jess", UserRole.MEMBER, 5L), Triple("simon", UserRole.ADMIN, 7L)]) {
                    val device = syncAs(user, role)
                    device.pullAll(MARKS).map { contractJson.decodeFromString<ReadingOrderPartMarkSyncPayload>(it) }.map {
                        Triple(it.id, it.entryId, it.finishedAt)
                    } shouldContainExactly [Triple("$user:p1", "p1", finishedAt)]
                    device
                        .digest(MARKS, Long.MAX_VALUE)
                        .shouldBeInstanceOf<AppResult.Success<DomainDigest>>()
                        .data.count shouldBe 1
                }
                hierarchy.bus
                    .subscribe()
                    .replayCache
                    .filter { it.repo.domainName == MARKS }
                    .map { it.event.id to it.userId } shouldContainExactly ["jess:p1" to "jess", "simon:p1" to "simon"]
            }
        }

        test("the last mark wins whole, undo sends the earlier one, and saying the same again writes nothing") {
            marking {
                mark("jess", finishedAt = 5, countsFrom = 6)
                mark("jess", finishedAt = 9)
                markOf("jess").shouldNotBeNull().said() shouldBe [9L, null]
                val stored = markOf("jess")
                mark("jess", finishedAt = 9).shouldSucceed()
                markOf("jess") shouldBe stored
                mark("jess").shouldSucceed()
                markOf("jess").shouldNotBeNull().said() shouldBe [null, null]
            }
        }

        test("times in the future become now") {
            marking {
                mark("jess", finishedAt = NOW + 1, countsFrom = NOW + 999_999).shouldSucceed()
                markOf("jess").shouldNotBeNull().said() shouldBe [NOW, NOW]
            }
        }

        test("a part that is gone, never was, or is of a book the caller can't see is NotFound") {
            marking { maker ->
                mark("kim", finishedAt = 5).shouldFailWith<ReadingOrderError.NotFound>()
                serviceAs("jess")
                    .markReadingOrderPart(ReadingOrderEntryId("nope"), 5, null)
                    .shouldFailWith<ReadingOrderError.NotFound>()
                maker.removeReadingOrderEntry(PARTED, P1)
                mark("jess", finishedAt = 5).shouldFailWith<ReadingOrderError.NotFound>()
                marks.findLive("kim:p1").shouldBeNull()
                markOf("jess").shouldBeNull()
            }
        }

        test("an order deleted just before the mark is stored refuses it") {
            marking {
                val landing = LandsBeforeRead(dbs.sql, nth = 1) { landDelete("ro") }
                val late =
                    copy(
                        marks = ReadingOrderPartMarkRepository(landing, hierarchy.bus, SyncRegistry()),
                    )
                late.mark("jess", finishedAt = 5).shouldFailWith<ReadingOrderError.NotFound>()
                landing.hasLanded shouldBe true
                markOf("jess").shouldBeNull()
            }
        }

        test("a rescan, and an edit that keeps some of the chapters, keep the marks; wholly other chapters clear everyone's") {
            marking { maker ->
                mark("jess", finishedAt = 5)
                maker.markReadingOrderPart(P1, 7, null)
                scanStories(hierarchy.seriesRepo.resolveOrCreate("Lantern Coast"), storiesAfterAPreface())
                markOf("jess").shouldNotBeNull()
                scanStories(hierarchy.seriesRepo.resolveOrCreate("Lantern Coast"))

                maker.changeReadingOrderPart(PARTED, P1, stories(4, 5)).shouldSucceed()
                markOf("jess").shouldNotBeNull()
                maker.changeReadingOrderPart(PARTED, P1, stories(4, 5, name = "Renamed")).shouldSucceed()
                markOf("jess").shouldNotBeNull()

                maker.changeReadingOrderPart(PARTED, P1, stories(1, 3)).shouldSucceed()
                markOf("jess").shouldBeNull()
                markOf("simon").shouldBeNull()
                mark("jess", finishedAt = 8).shouldSucceed()
                markOf("jess").shouldNotBeNull().finishedAt shouldBe 8
            }
        }

        test("choosing again for a part whose chapters were lost keeps the marks, and so does renaming it before that") {
            marking { maker ->
                mark("jess", finishedAt = 5)
                val elsewhere = chaptersNamed(["One", "Two"], startMs = 90 * MINUTE)
                scanStories(hierarchy.seriesRepo.resolveOrCreate("Lantern Coast"), elsewhere)
                maker.changeReadingOrderPart(PARTED, P1, stories(2, 4, name = "Glass Harbour")).shouldSucceed()
                parts.findAny(P1).shouldNotBeNull().let { part ->
                    part.name shouldBe "Glass Harbour"
                    part.chaptersLost shouldBe true
                }

                val one = ReadingOrderPartChapter(1, "One", 90 * MINUTE)
                maker.changeReadingOrderPart(PARTED, P1, stories(2).copy(first = one, last = one)).shouldSucceed()
                parts.findAny(P1).shouldNotBeNull().chaptersLost shouldBe false
                markOf("jess").shouldNotBeNull()
            }
        }

        test("a removed part's marks wait, and count again when it is put back") {
            marking { maker ->
                mark("jess", finishedAt = 5)
                val stored = markOf("jess")
                maker.removeReadingOrderEntry(PARTED, P1).shouldSucceed()
                markOf("jess") shouldBe stored
                maker.restoreReadingOrderPart(PARTED, P1).shouldSucceed()
                parts.liveParts("ro").map { it.id } shouldContainExactly ["p1"]
                markOf("jess") shouldBe stored
                mark("jess", finishedAt = 6).shouldSucceed()
            }
        }

        test("a part of a removed book can't be marked") {
            marking {
                hierarchy.bookRepo.softDelete(BookId("tales"))
                mark("jess", finishedAt = 5).shouldFailWith<ReadingOrderError.NotFound>()
                syncAs("jess").pullAll(MARKS).shouldBeEmpty()
            }
        }
    })
