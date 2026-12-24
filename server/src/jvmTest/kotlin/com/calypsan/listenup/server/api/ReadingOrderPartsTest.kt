@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.MergeReceipt
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.testing.makeBookAccessible
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldFailWith
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.domain.readingorder.ReadingOrderPartName
import com.calypsan.listenup.server.testing.SqlTestDatabases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

/** Orders raced at once by the concurrency test, and adds of each kind against every one of them. */
private const val ORDERS = 10
private const val ADDS = 4

private fun entry(id: String) = ReadingOrderEntryId(id)

private fun ordered(block: suspend SqlTestDatabases.(ReadingOrderDeps, ReadingOrderServiceImpl) -> Unit) =
    withSqlDatabase {
        sql.seedTestLibraryAndFolder()
        val deps = makeReadingOrderDeps(this)
        runTest { block(deps, deps.partedOrder()) }
    }

private fun AppResult<Unit>.shouldSucceed() = shouldBeInstanceOf<AppResult.Success<Unit>>()

/** Parts of books as entries of a reading order: added, changed, moved, removed and put back beside whole books. */
class ReadingOrderPartsTest :
    FunSpec({
        test("a part joins at the end, with its trimmed name and the end the server works out") {
            ordered { deps, svc ->
                svc.add("e1", "harbour")
                svc.add("p1", stories(2, 4, name = "  Glass Harbour "))
                svc.add("e2", "beacon")

                deps.sequence() shouldContainExactly ["e1", "p1", "e2"]
                val part = deps.parts.liveParts("ro").single()
                part.name shouldBe "Glass Harbour"
                part.bookId shouldBe "tales"
                part.first shouldBe storyChapter(2)
                part.last shouldBe storyChapter(4)
                part.endMs shouldBe 40 * MINUTE
                part.chaptersLost shouldBe false
                part.position shouldBe 1
            }
        }

        test("parts may overlap, repeat and stand beside their whole book") {
            ordered { deps, svc ->
                svc.add("p1", stories(2, 4))
                svc.add("p2", stories(3, 5))
                svc.add("p3", stories(2, 4))
                svc.add("e1", "tales")
                deps.sequence() shouldContainExactly ["p1", "p2", "p3", "e1"]
            }
        }

        test("replaying an add changes nothing, whether the part is still there, changed by a rescan, or removed") {
            ordered { deps, svc ->
                svc.add("p1", stories(2))
                val before = deps.parts.findAny(entry("p1"))
                svc.add("p1", stories(2))
                deps.parts.findAny(entry("p1")) shouldBe before

                deps.scanStories(deps.hierarchy.seriesRepo.resolveOrCreate("Lantern Coast"), storiesAfterAPreface())
                svc.add("p1", stories(2))

                svc.removeReadingOrderEntry(PARTED, entry("p1")).shouldSucceed()
                svc.add("p1", stories(2))
                deps.sequence().shouldBeEmpty()
            }
        }

        test("an id another entry has is refused, in either table and in another order") {
            ordered { deps, svc ->
                svc.add("e1", "harbour")
                svc.add("p1", stories(2))
                svc.addReadingOrderPart(PARTED, entry("e1"), stories(3)).shouldFailWith<ReadingOrderError.InvalidInput>()
                svc.addBookToReadingOrder(PARTED, BookId("beacon"), entry("p1")).shouldFailWith<ReadingOrderError.InvalidInput>()
                svc.addBookToReadingOrder(PARTED, BookId("tales"), entry("p1")).shouldFailWith<ReadingOrderError.InvalidInput>()

                val other = ReadingOrderId("other")
                svc.createReadingOrder(other, deps.hierarchy.seriesRepo.resolveOrCreate("Lantern Coast"), "Other").shouldSucceed()
                svc.addReadingOrderPart(other, entry("p1"), stories(2)).shouldFailWith<ReadingOrderError.InvalidInput>()
                deps.sequence() shouldContainExactly ["e1", "p1"]
            }
        }

        test("chapters the book doesn't have, or the last before the first, are refused") {
            ordered { deps, svc ->
                val good = stories(2, 4)
                for (bad in [
                    good.copy(last = good.last.copy(number = 5)),
                    good.copy(last = good.last.copy(title = "Glass Harbour 4")),
                    good.copy(first = good.first.copy(startMs = 1)),
                    stories(4, 2),
                    good.copy(name = " "),
                    good.copy(name = "x".repeat(ReadingOrderPartName.MAX_LENGTH + 1)),
                ]) {
                    svc.addReadingOrderPart(PARTED, entry("p1"), bad).shouldFailWith<ReadingOrderError.InvalidInput>()
                }
                deps.parts.findAny(entry("p1")).shouldBeNull()
            }
        }

        test("a part of a book the maker can't see is NotFound, and anyone but an editor is refused") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess", canMakeReadingOrders = true)
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedLanternCoast()
                    deps.scanStories(ids.coast)
                    val jess = deps.serviceAs("jess")
                    jess.createReadingOrder(PARTED, ids.coast, "Mine").shouldSucceed()
                    jess.addReadingOrderPart(PARTED, entry("p1"), stories(2)).shouldFailWith<ReadingOrderError.NotFound>()

                    makeBookAccessible(sql, driver, bookId = "tales", viewerId = "jess")
                    jess.add("p1", stories(2))
                    val kim = deps.serviceAs("kim")
                    kim.addReadingOrderPart(PARTED, entry("p2"), stories(2)).shouldFailWith<ReadingOrderError.Forbidden>()
                    kim.changeReadingOrderPart(PARTED, entry("p1"), stories(3)).shouldFailWith<ReadingOrderError.Forbidden>()
                    kim.restoreReadingOrderPart(PARTED, entry("p1")).shouldFailWith<ReadingOrderError.Forbidden>()
                }
            }
        }

        test("an add to an order deleted meanwhile is NotFound, and stores no part") {
            ordered { deps, _ ->
                val landing = LandsBeforeRead(sql, nth = 1) { landDelete("ro") }
                deps
                    .copy(serviceDb = landing)
                    .serviceAs("simon", UserRole.ADMIN)
                    .addReadingOrderPart(PARTED, entry("p1"), stories(2))
                    .shouldFailWith<ReadingOrderError.NotFound>()
                landing.hasLanded shouldBe true
                deps.parts.findAny(entry("p1")).shouldBeNull()
            }
        }

        test("books and parts added at once each get a place of their own") {
            ordered { deps, svc ->
                val coast = deps.hierarchy.seriesRepo.resolveOrCreate("Lantern Coast")
                val books = ["harbour", "beacon", "tides", "guest"]
                val orders = (0 until ORDERS).map { ReadingOrderId("raced-$it") }
                orders.forEach { svc.createReadingOrder(it, coast, it.value).shouldSucceed() }

                withContext(Dispatchers.IO) {
                    orders
                        .flatMap { order ->
                            (0 until ADDS).flatMap { n ->
                                [
                                    async { svc.addBookToReadingOrder(order, BookId(books[n]), entry("${order.value}-e$n")) },
                                    async { svc.addReadingOrderPart(order, entry("${order.value}-p$n"), stories(n + 1)) },
                                ]
                            }
                        }.awaitAll()
                }.forEach { it.shouldSucceed() }

                for (order in orders) {
                    val positions =
                        deps.members.liveMembers(order.value).map { it.position } +
                            deps.parts.liveParts(order.value).map { it.position }
                    positions.sorted() shouldContainExactly (0 until 2 * ADDS).toList()
                }
            }
        }

        test("a rearrangement moves entries of both kinds in one sequence, and writes only what moved") {
            ordered { deps, svc ->
                svc.add("e1", "harbour")
                svc.add("p1", stories(2))
                svc.add("e2", "beacon")
                svc.add("p2", stories(3))
                val still = deps.members.findAny(entry("e1"))
                svc.reorderReadingOrder(PARTED, ["e1", "p2", "e2", "p1"].map(::entry)).shouldSucceed()
                deps.sequence() shouldContainExactly ["e1", "p2", "e2", "p1"]
                deps.members.findAny(entry("e1")) shouldBe still
            }
        }

        test("a change gives the part other chapters and another name in its place, and moves the order's date") {
            ordered { deps, svc ->
                svc.add("p1", stories(2))
                svc.add("e1", "harbour")
                val order = deps.orders.findLive("ro").shouldNotBeNull()
                svc.changeReadingOrderPart(PARTED, entry("p1"), stories(2, 4, name = "Glass Harbour")).shouldSucceed()

                deps.sequence() shouldContainExactly ["p1", "e1"]
                deps.parts.findAny(entry("p1")).shouldNotBeNull().let { part ->
                    part.name shouldBe "Glass Harbour"
                    part.last shouldBe storyChapter(4)
                    part.endMs shouldBe 40 * MINUTE
                }
                val changed = deps.orders.findLive("ro").shouldNotBeNull()
                changed.revision shouldBeGreaterThan order.revision

                svc.changeReadingOrderPart(PARTED, entry("p1"), stories(2, 4, name = "Glass Harbour")).shouldSucceed()
                deps.orders.findLive("ro") shouldBe changed
            }
        }

        test("a change to another book, to chapters it doesn't have, or of a part that is gone is refused") {
            ordered { deps, svc ->
                svc.add("p1", stories(2))
                val before = deps.parts.findAny(entry("p1"))
                svc
                    .changeReadingOrderPart(PARTED, entry("p1"), stories(2).copy(bookId = BookId("harbour")))
                    .shouldFailWith<ReadingOrderError.InvalidInput>()
                svc
                    .changeReadingOrderPart(PARTED, entry("p1"), stories(4, 2))
                    .shouldFailWith<ReadingOrderError.InvalidInput>()
                deps.parts.findAny(entry("p1")) shouldBe before

                svc.removeReadingOrderEntry(PARTED, entry("p1")).shouldSucceed()
                svc.changeReadingOrderPart(PARTED, entry("p1"), stories(3)).shouldFailWith<ReadingOrderError.NotFound>()
                svc.changeReadingOrderPart(PARTED, entry("nope"), stories(3)).shouldFailWith<ReadingOrderError.NotFound>()
            }
        }

        test("a removed part comes back at the end under its own id, once, where its chapters are now") {
            ordered { deps, svc ->
                svc.add("p1", stories(2))
                svc.add("e1", "harbour")
                svc.removeReadingOrderEntry(PARTED, entry("p1")).shouldSucceed()
                deps.sequence() shouldContainExactly ["e1"]
                deps.scanStories(deps.hierarchy.seriesRepo.resolveOrCreate("Lantern Coast"), storiesAfterAPreface())

                svc.restoreReadingOrderPart(PARTED, entry("p1")).shouldSucceed()

                deps.sequence() shouldContainExactly ["e1", "p1"]
                val back = deps.parts.findAny(entry("p1")).shouldNotBeNull()
                back.first.number shouldBe 3
                back.endMs shouldBe 25 * MINUTE
                svc.restoreReadingOrderPart(PARTED, entry("p1")).shouldSucceed()
                deps.parts.findAny(entry("p1")) shouldBe back
                svc.restoreReadingOrderPart(PARTED, entry("e1")).shouldFailWith<ReadingOrderError.NotFound>()
            }
        }

        test("an order with guests and parts moves whole when its series is merged, and back when that is undone") {
            ordered { deps, svc ->
                svc.add("e1", "guest")
                svc.add("p1", stories(2))
                val coast = deps.hierarchy.seriesRepo.resolveOrCreate("Lantern Coast")
                val target = deps.hierarchy.seriesRepo.resolveOrCreate("The Lantern Coast")
                deps.hierarchy.service
                    .mergeSeries(coast, target)
                    .shouldSucceed()

                deps.orders
                    .findLive("ro")
                    .shouldNotBeNull()
                    .seriesId shouldBe target.value
                deps.sequence() shouldContainExactly ["e1", "p1"]
                svc.add("p2", stories(3))

                val receipt =
                    deps.hierarchy.service
                        .listMergeReceipts(target)
                        .shouldBeInstanceOf<AppResult.Success<List<MergeReceipt>>>()
                        .data
                        .single()
                deps.hierarchy.service
                    .undoSeriesMerge(receipt.id)
                    .shouldBeInstanceOf<AppResult.Success<*>>()
                deps.orders
                    .findLive("ro")
                    .shouldNotBeNull()
                    .seriesId shouldBe coast.value
                deps.sequence() shouldContainExactly ["e1", "p1", "p2"]
            }
        }

        test("a removed book's part waits, and is there again with the book") {
            ordered { deps, svc ->
                sql.seedTestUser("jess")
                makeBookAccessible(sql, driver, bookId = "tales", viewerId = "jess")
                svc.add("p1", stories(2))
                val stored = deps.parts.findAny(entry("p1"))
                deps.partsSeenBy("jess") shouldContainExactly ["p1"]

                deps.hierarchy.bookRepo
                    .softDelete(BookId("tales"))
                    .shouldBeInstanceOf<AppResult.Success<*>>()
                deps.parts.findAny(entry("p1")) shouldBe stored
                deps.partsSeenBy("jess").shouldBeEmpty()

                deps.hierarchy.bookRepo
                    .reviveById(BookId("tales"))
                    .shouldSucceed()
                deps.partsSeenBy("jess") shouldContainExactly ["p1"]
            }
        }
    })
