@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import kotlin.time.Instant
import kotlin.time.Clock
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.longs.shouldBeGreaterThan
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.sync.ReadingOrderRepository
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.server.testing.makeBookAccessible
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldFailWith
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

private val RO = ReadingOrderId("ro")

private fun entry(id: String) = ReadingOrderEntryId(id)

/** Subtree-only entries keyed by their own id: idempotent add and remove, the duplicate rule, the tolerant reorder (#962). */
class ReadingOrderMembershipTest :
    FunSpec({
        test("add appends books from the order's subtree, each under the entry id the client minted") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    svc.addBookToReadingOrder(RO, BookId("elantris"), entry("e2")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.bookIdsOf("ro") shouldContainExactly ["tfe", "elantris"]
                    deps.members.liveMembers("ro").map { it.id } shouldContainExactly ["e1", "e2"]
                }
            }
        }

        test("replaying an add with an entry id the order already holds is Success and changes nothing") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("woa"), entry("e2"))
                    val before = deps.members.liveMembers("ro")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.members.liveMembers("ro") shouldBe before
                }
            }
        }

        test("a book already in the order under another entry is AlreadyInOrder, and nothing is written") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e2")).shouldFailWith<ReadingOrderError.AlreadyInOrder>()
                    deps.members.liveMembers("ro").map { it.id } shouldContainExactly ["e1"]
                    deps.members.findAny(entry("e2")) shouldBe null
                }
            }
        }

        test("two concurrent adds of the same book under different entries leave exactly one entry") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    val orders = (0 until CONCURRENT_ROUNDS).map { ReadingOrderId("ro-$it") }
                    orders.forEach { svc.createReadingOrder(it, ids.cosmere, it.value) }
                    val outcomes =
                        withContext(Dispatchers.IO) {
                            orders
                                .flatMap { order ->
                                    (0 until CONCURRENT_ADDS).map { n ->
                                        async { svc.addBookToReadingOrder(order, BookId("tfe"), entry("${order.value}-e$n")) }
                                    }
                                }.awaitAll()
                        }
                    outcomes.count { it is AppResult.Success } shouldBe CONCURRENT_ROUNDS
                    outcomes.filterIsInstance<AppResult.Failure>().forEach {
                        it.error.shouldBeInstanceOf<ReadingOrderError.AlreadyInOrder>()
                    }
                    orders.forEach { deps.members.liveMembers(it.value) shouldHaveSize 1 }
                }
            }
        }

        test("a book outside the subtree is BookOutsideSeries; a missing book is NotFound") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("cog"), entry("e1")).shouldFailWith<ReadingOrderError.BookOutsideSeries>()
                    svc.addBookToReadingOrder(RO, BookId("ghost"), entry("e2")).shouldFailWith<ReadingOrderError.NotFound>()
                }
            }
        }

        test("an order on Mistborn can't take Cosmere's own book") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.mistborn, "Mistborn with novellas")
                    svc
                        .addBookToReadingOrder(RO, BookId("elantris"), entry("e1"))
                        .shouldFailWith<ReadingOrderError.BookOutsideSeries>()
                    svc.addBookToReadingOrder(RO, BookId("woa"), entry("e2")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                }
            }
        }

        test("a maker can't add a book they can't see — NotFound, never revealing it") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess", canMakeReadingOrders = true)
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    makeBookAccessible(sql, driver, bookId = "tfe", viewerId = "jess")
                    val jess = deps.serviceAs("jess")
                    jess.createReadingOrder(RO, ids.mistborn, "Mine").shouldBeInstanceOf<AppResult.Success<Unit>>()
                    jess.addBookToReadingOrder(RO, BookId("tfe"), entry("e1")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    jess.addBookToReadingOrder(RO, BookId("woa"), entry("e2")).shouldFailWith<ReadingOrderError.NotFound>()
                }
            }
        }

        test("remove takes an entry out by its id; removing it again, or an unknown entry, is Success") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("woa"), entry("e2"))
                    svc.removeReadingOrderEntry(RO, entry("e1")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    svc.removeReadingOrderEntry(RO, entry("e1")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    svc.removeReadingOrderEntry(RO, entry("ghost")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.members.liveMembers("ro").map { it.id } shouldContainExactly ["e2"]
                }
            }
        }

        test("concurrent removes of one entry are all Success and tombstone it exactly once") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    val orders = (0 until CONCURRENT_ROUNDS).map { ReadingOrderId("ro-$it") }
                    orders.forEach { order ->
                        svc.createReadingOrder(order, ids.cosmere, order.value)
                        svc.addBookToReadingOrder(order, BookId("tfe"), entry("${order.value}-e"))
                    }
                    val outcomes =
                        withContext(Dispatchers.IO) {
                            orders
                                .flatMap { order ->
                                    (0 until CONCURRENT_ADDS).map {
                                        async { svc.removeReadingOrderEntry(order, entry("${order.value}-e")) }
                                    }
                                }.awaitAll()
                        }
                    outcomes.forEach { it.shouldBeInstanceOf<AppResult.Success<Unit>>() }
                    val deletions =
                        deps.hierarchy.bus
                            .subscribe()
                            .replayCache
                            .map { it.event }
                            .filterIsInstance<SyncEvent.Deleted>()
                            .map { it.id }
                    orders.forEach { order -> deletions.count { it == "${order.value}-e" } shouldBe 1 }
                }
            }
        }

        test("an add replaying an entry id that names another book or order is InvalidInput, and changes nothing") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    val other = ReadingOrderId("other")
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.createReadingOrder(other, ids.cosmere, "Other")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("woa"), entry("e1")).shouldFailWith<ReadingOrderError.InvalidInput>()
                    svc.addBookToReadingOrder(other, BookId("tfe"), entry("e1")).shouldFailWith<ReadingOrderError.InvalidInput>()
                    deps.members.liveMembers("ro").map { it.id to it.bookId } shouldContainExactly ["e1" to "tfe"]
                    deps.members.liveMembers("other") shouldBe []
                }
            }
        }

        test("remove leaves alone an entry that belongs to another order") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    val other = ReadingOrderId("other")
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.createReadingOrder(other, ids.cosmere, "Other")
                    svc.addBookToReadingOrder(other, BookId("tfe"), entry("theirs"))
                    svc.removeReadingOrderEntry(RO, entry("theirs")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.members.liveMembers("other").map { it.id } shouldContainExactly ["theirs"]
                }
            }
        }

        test("replaying an add after its entry was removed is Success and does not bring the entry back") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.removeReadingOrderEntry(RO, entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.bookIdsOf("ro") shouldBe []
                    deps.members.findAny(entry("e1"))!!.deletedAt shouldNotBe null
                }
            }
        }

        test("re-adding a removed book makes a new entry at the end, and the old one stays removed") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("woa"), entry("e2"))
                    svc.removeReadingOrderEntry(RO, entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e9")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.members.liveMembers("ro").map { it.id } shouldContainExactly ["e2", "e9"]
                    deps.members.findAny(entry("e1"))!!.deletedAt shouldNotBe null
                }
            }
        }

        test("reorder puts listed entries first in the given order, keeps unlisted entries after, ignores strangers") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    ["tfe", "woa", "elantris"].forEachIndexed { i, b -> svc.addBookToReadingOrder(RO, BookId(b), entry("e$i")) }
                    svc
                        .reorderReadingOrder(RO, ["e2", "ghost", "e0", "e2"].map(::entry))
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.bookIdsOf("ro") shouldContainExactly ["elantris", "tfe", "woa"]
                }
            }
        }

        test("a reorder composed before another device added a book still applies, keeping the new entry") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("woa"), entry("e2"))
                    // Another device adds elantris; this device's queued reorder only knew e1 and e2.
                    svc.addBookToReadingOrder(RO, BookId("elantris"), entry("e3"))
                    svc.reorderReadingOrder(RO, [entry("e2"), entry("e1")]).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.bookIdsOf("ro") shouldContainExactly ["woa", "tfe", "elantris"]
                }
            }
        }

        test("a reorder naming a removed entry ignores it") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("woa"), entry("e2"))
                    svc.removeReadingOrderEntry(RO, entry("e1"))
                    svc.reorderReadingOrder(RO, [entry("e1"), entry("e2")]).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.members.liveMembers("ro").map { it.id } shouldContainExactly ["e2"]
                    deps.members.findAny(entry("e1"))!!.deletedAt shouldNotBe null
                }
            }
        }

        test("a reorder naming only some entries moves them first and renumbers the rest after, in their old order") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    ["tfe", "woa", "elantris"].forEachIndexed { i, b -> svc.addBookToReadingOrder(RO, BookId(b), entry("e$i")) }
                    svc.reorderReadingOrder(RO, [entry("e2")]).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.bookIdsOf("ro") shouldContainExactly ["elantris", "tfe", "woa"]
                    deps.members.liveMembers("ro").map { it.position } shouldContainExactly [0, 1, 2]
                }
            }
        }

        test("reorder rewrites only rows whose position changed") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    ["tfe", "woa", "elantris"].forEachIndexed { i, b -> svc.addBookToReadingOrder(RO, BookId(b), entry("e$i")) }
                    val before = deps.members.liveMembers("ro").associate { it.id to it.revision }
                    svc.reorderReadingOrder(RO, ["e0", "e2", "e1"].map(::entry))
                    val after = deps.members.liveMembers("ro").associate { it.id to it.revision }
                    after["e0"] shouldBe before["e0"]
                    after["e1"] shouldNotBe before["e1"]
                    after["e2"] shouldNotBe before["e2"]
                }
            }
        }

        test("a reorder moves the order itself too, published once and after its entries; one that moves nothing doesn't") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val fixed = makeReadingOrderDeps(this)
                val clock = SteppingClock()
                val deps =
                    fixed.copy(orders = ReadingOrderRepository(sql, fixed.hierarchy.bus, SyncRegistry(), clock))
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    ["tfe", "woa", "elantris"].forEachIndexed { i, b -> svc.addBookToReadingOrder(RO, BookId(b), entry("e$i")) }
                    val before = deps.orders.findLive("ro").shouldNotBeNull()
                    val bus = deps.hierarchy.bus
                    val published = bus.subscribe().replayCache.size

                    svc.reorderReadingOrder(RO, ["e0", "e1"].map(::entry)).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.orders.findLive("ro") shouldBe before
                    bus.subscribe().replayCache.size shouldBe published

                    svc.reorderReadingOrder(RO, [entry("e1")]).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    val after = deps.orders.findLive("ro").shouldNotBeNull()
                    after.updatedAt shouldBeGreaterThan before.updatedAt
                    after.revision shouldBeGreaterThan deps.members.liveMembers("ro").maxOf { it.revision }
                    after shouldBe before.copy(revision = after.revision, updatedAt = after.updatedAt)
                    bus
                        .subscribe()
                        .replayCache
                        .drop(published)
                        .map { it.event.id } shouldContainExactly ["e1", "e0", "ro"]
                }
            }
        }

        test("a reorder over 5000 ids is InvalidInput and changes nothing") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(RO, ids.cosmere, "URO")
                    svc.addBookToReadingOrder(RO, BookId("tfe"), entry("e1"))
                    svc.addBookToReadingOrder(RO, BookId("woa"), entry("e2"))
                    svc
                        .reorderReadingOrder(RO, List(5_001) { entry("x$it") })
                        .shouldFailWith<ReadingOrderError.InvalidInput>()
                    svc.reorderReadingOrder(RO, List(5_000) { entry("x$it") }).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.bookIdsOf("ro") shouldContainExactly ["tfe", "woa"]
                }
            }
        }

        test("tolerantOrder handles an empty request, repeats and all strangers") {
            tolerantOrder(["a", "b"], []) shouldContainExactly ["a", "b"]
            tolerantOrder(["a", "b", "c"], ["c", "c", "a"]) shouldContainExactly ["c", "a", "b"]
            tolerantOrder(["a", "b"], ["x", "y"]) shouldContainExactly ["a", "b"]
            tolerantOrder([], ["x"]) shouldContainExactly []
        }
    })

/** A clock that is a second later each time it is asked. */
private class SteppingClock : Clock {
    private var seconds = 1_000L

    override fun now(): Instant = Instant.fromEpochSeconds(seconds++)
}

/** Orders raced at once in the concurrency test; each takes [CONCURRENT_ADDS] adds of one book. */
private const val CONCURRENT_ROUNDS = 20

/** Adds of the same book raced against one order. */
private const val CONCURRENT_ADDS = 4
