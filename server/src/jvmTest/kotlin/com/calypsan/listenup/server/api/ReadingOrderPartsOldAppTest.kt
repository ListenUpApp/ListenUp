@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.DomainDigest
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.testing.makeBookAccessible
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/** The lists an app made before parts asks for, and the ones it has never heard of. */
private val OLD_LISTS = [SyncDomains.READING_ORDERS.name, SyncDomains.READING_ORDER_BOOKS.name, SyncDomains.READING_ORDER_FOLLOWS.name]
private val NEW_LISTS = [SyncDomains.READING_ORDER_PARTS.name, SyncDomains.READING_ORDER_PART_MARKS.name]

private fun entry(id: String) = ReadingOrderEntryId(id)

/** An order of whole books, one of them a guest, whose whole-book rows an old app has pulled. */
private suspend fun ReadingOrderDeps.wholeBooks(): ReadingOrderServiceImpl {
    dbs.sql.seedTestUser("jess")
    val svc = partedOrder()
    ["harbour", "guest", "tales"].forEach { makeBookAccessible(dbs.sql, dbs.driver, bookId = it, viewerId = "jess") }
    svc.add("e1", "harbour")
    svc.add("e2", "guest")
    svc.add("e3", "beacon")
    return svc
}

private suspend fun ReadingOrderServiceImpl.addThreeParts() {
    svcParts.forEach { [id, chapter] -> add(id, stories(chapter)) }
}

private val svcParts = ["p1" to 1, "p2" to 2, "p3" to 5]

/** An app that doesn't know parts never receives one, and what it does to an order leaves them right. */
class ReadingOrderPartsOldAppTest :
    FunSpec({
        for ([user, role] in ["simon" to UserRole.ADMIN, "jess" to UserRole.MEMBER]) {
            test("parts and marks leave the old list of whole books exactly as it was, page and check value, for $role") {
                withSqlDatabase {
                    sql.seedTestLibraryAndFolder()
                    val deps = makeReadingOrderDeps(this)
                    runTest {
                        val svc = deps.wholeBooks()
                        val device = deps.syncAs(user, role)
                        val list = SyncDomains.READING_ORDER_BOOKS.name

                        suspend fun check() =
                            device
                                .digest(list, Long.MAX_VALUE)
                                .shouldBeInstanceOf<AppResult.Success<DomainDigest>>()
                                .data

                        val rows = device.pullAll(list)
                        val check = check()
                        rows shouldHaveSize if (role == UserRole.ADMIN) 3 else 2

                        svc.addThreeParts()
                        svc.changeReadingOrderPart(PARTED, entry("p1"), stories(1, 2)).shouldBeInstanceOf<AppResult.Success<Unit>>()
                        deps.serviceAs(user, role).markReadingOrderPart(entry("p2"), finishedAt = 5, countsFrom = null)
                        svc.removeReadingOrderEntry(PARTED, entry("p3")).shouldBeInstanceOf<AppResult.Success<Unit>>()

                        device.pullAll(list) shouldBe rows
                        check() shouldBe check
                        for (old in OLD_LISTS) {
                            device.pullAll(old).filter { row -> svcParts.any { [id, _] -> "\"$id\"" in row } }.shouldBeEmpty()
                        }
                        // The same device, once updated, starts the new lists from the beginning and gets it all.
                        deps.partsSeenBy(user, role) shouldContainExactlyInAnyOrder ["p1", "p2"]
                        device.pullAll(SyncDomains.READING_ORDER_PART_MARKS.name) shouldHaveSize 1
                    }
                }
            }
        }

        test("no live event about a part or a mark goes out under a name an old app listens to") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val svc = deps.wholeBooks()
                    svc.addThreeParts()
                    svc.changeReadingOrderPart(PARTED, entry("p1"), stories(1, 2))
                    svc.markReadingOrderPart(entry("p2"), finishedAt = 5, countsFrom = null)
                    svc.reorderReadingOrder(PARTED, ["p2", "e1", "p1"].map(::entry))
                    svc.changeReadingOrderPart(PARTED, entry("p2"), stories(6))
                    svc.removeReadingOrderEntry(PARTED, entry("p1"))
                    svc.restoreReadingOrderPart(PARTED, entry("p1"))
                    deps.scanStories(deps.hierarchy.seriesRepo.resolveOrCreate("Lantern Coast"), storiesAfterAPreface())
                    svc.deleteReadingOrder(PARTED).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    val aboutParts =
                        deps.hierarchy.bus
                            .subscribe()
                            .replayCache
                            .filter { event -> svcParts.any { [id, _] -> event.event.id == id || event.event.id.endsWith(":$id") } }
                    aboutParts.map { it.repo.domainName }.distinct().sorted() shouldContainExactly NEW_LISTS.sorted()
                }
            }
        }

        test("an old app's rearrangement names only whole books, and each part stays behind its neighbour") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val svc = deps.wholeBooks()
                    svc.addThreeParts()
                    svc.reorderReadingOrder(PARTED, ["e1", "p1", "e2", "p2", "p3", "e3"].map(::entry))

                    svc.reorderReadingOrder(PARTED, ["e3", "e2", "e1"].map(::entry)).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    deps.sequence() shouldContainExactly ["e3", "e2", "p2", "p3", "e1", "p1"]
                }
            }
        }

        test("an old app removing a whole book leaves its parts; deleting the order removes both kinds") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val svc = deps.wholeBooks()
                    svc.add("e4", "tales")
                    svc.addThreeParts()
                    svc.removeReadingOrderEntry(PARTED, entry("e4")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.sequence() shouldContainExactly ["e1", "e2", "e3", "p1", "p2", "p3"]

                    svc.deleteReadingOrder(PARTED).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.sequence().shouldBeEmpty()
                    deps.partsSeenBy("simon", UserRole.ADMIN).shouldBeEmpty()
                }
            }
        }

        test("losing the book takes its parts from the list") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val svc = deps.wholeBooks()
                    svc.addThreeParts()
                    deps.partsSeenBy("jess") shouldHaveSize 3
                    deps.partsSeenBy("kim").shouldBeEmpty()
                    deps.hierarchy.bookRepo.softDelete(BookId("tales"))
                    deps.partsSeenBy("jess").shouldBeEmpty()
                }
            }
        }
    })
