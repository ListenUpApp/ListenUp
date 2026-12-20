@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.sync.ReadingOrderRepository
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.server.db.UserRoleColumn
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldFailWith
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

/** Making, renaming and deleting reading orders (#962), and their dormancy on a dead series. */
class ReadingOrderServiceTest :
    FunSpec({
        test("an admin makes an order on a series; replaying the same id is Success and changes nothing") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc
                        .createReadingOrder(ReadingOrderId("ro"), ids.cosmere, " Ultimate Read Order ")
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    val revision = deps.orders.findLive("ro")!!.revision
                    svc
                        .createReadingOrder(ReadingOrderId("ro"), ids.cosmere, "Something else")
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.orders.findLive("ro")!!.let { order ->
                        order.name shouldBe "Ultimate Read Order"
                        order.createdBy shouldBe "simon"
                        order.seriesId shouldBe ids.cosmere.value
                        order.revision shouldBe revision
                    }
                }
            }
        }

        test("names: blank and 81 chars are InvalidName; a case and space twin on one series exists already; another series may reuse it") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    svc.createReadingOrder(ReadingOrderId("a"), ids.cosmere, " ").shouldFailWith<ReadingOrderError.InvalidName>()
                    svc
                        .createReadingOrder(ReadingOrderId("a"), ids.cosmere, "x".repeat(81))
                        .shouldFailWith<ReadingOrderError.InvalidName>()
                    svc.createReadingOrder(ReadingOrderId("a"), ids.cosmere, "URO").shouldBeInstanceOf<AppResult.Success<Unit>>()
                    svc
                        .createReadingOrder(ReadingOrderId("b"), ids.cosmere, " uro ")
                        .shouldFailWith<ReadingOrderError.NameAlreadyExists>()
                    svc.createReadingOrder(ReadingOrderId("c"), ids.mistborn, "URO").shouldBeInstanceOf<AppResult.Success<Unit>>()
                    svc.renameReadingOrder(ReadingOrderId("c"), "uro").shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.orders.findLive("c")!!.name shouldBe "uro"
                    svc.createReadingOrder(ReadingOrderId("d"), ids.cosmere, "Other").shouldBeInstanceOf<AppResult.Success<Unit>>()
                    svc.renameReadingOrder(ReadingOrderId("d"), "URO ").shouldFailWith<ReadingOrderError.NameAlreadyExists>()
                    svc.renameReadingOrder(ReadingOrderId("d"), "").shouldFailWith<ReadingOrderError.InvalidName>()
                }
            }
        }

        test("a missing or deleted series is NotFound; someone else's id is Forbidden; my own deleted id is NotFound") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess", canMakeReadingOrders = true)
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val simon = deps.serviceAs("simon", UserRole.ADMIN)
                    simon.createReadingOrder(ReadingOrderId("x"), SeriesId("nope"), "A").shouldFailWith<ReadingOrderError.NotFound>()
                    deps.hierarchy.service
                        .deleteSeries(ids.discworld)
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.createReadingOrder(ReadingOrderId("x"), ids.discworld, "A").shouldFailWith<ReadingOrderError.NotFound>()

                    simon.createReadingOrder(ReadingOrderId("a"), ids.cosmere, "URO").shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps
                        .serviceAs("jess")
                        .createReadingOrder(ReadingOrderId("a"), ids.cosmere, "Mine")
                        .shouldFailWith<ReadingOrderError.Forbidden>()

                    simon.deleteReadingOrder(ReadingOrderId("a")).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.createReadingOrder(ReadingOrderId("a"), ids.cosmere, "URO").shouldFailWith<ReadingOrderError.NotFound>()
                }
            }
        }

        test("deleting an order tombstones it, its memberships and every user's follow of it, in one go") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess")
                sql.seedTestUser("priya")
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val simon = deps.serviceAs("simon", UserRole.ADMIN)
                    simon.createReadingOrder(ReadingOrderId("ro"), ids.cosmere, "URO")
                    simon
                        .addBookToReadingOrder(ReadingOrderId("ro"), BookId("tfe"), ReadingOrderEntryId("e1"))
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.addBookToReadingOrder(ReadingOrderId("ro"), BookId("elantris"), ReadingOrderEntryId("e2"))
                    val uro = ReadingOrderChoice.UserMade(ReadingOrderId("ro"))
                    deps.serviceAs("jess").chooseReadingOrder(ids.cosmere, uro).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.serviceAs("priya").chooseReadingOrder(ids.mistborn, uro).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.serviceAs("priya").chooseReadingOrder(ids.cosmere, ReadingOrderChoice.PublicationOrder)

                    deps.follows.countFollowers("ro") shouldBe 2

                    simon.deleteReadingOrder(ReadingOrderId("ro")).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    deps.orders.findLive("ro") shouldBe null
                    deps.members.liveMembers("ro").shouldBeEmpty()
                    deps.follows.countFollowers("ro") shouldBe 0
                    // A follow of something else is untouched.
                    deps.follows.findLive("priya:${ids.cosmere.value}")!!.readingOrderId shouldBe null
                    // Each follower's tombstone reaches that follower.
                    deps.follows
                        .pullSince(userId = "jess", cursor = 0, limit = 50)
                        .items
                        .single()
                        .deletedAt
                        .shouldBeInstanceOf<Long>()
                    simon.deleteReadingOrder(ReadingOrderId("ro")).shouldFailWith<ReadingOrderError.NotFound>()
                }
            }
        }

        test("orders on a deleted series are dormant: writes are NotFound, and the order is back when the series revives") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val simon = deps.serviceAs("simon", UserRole.ADMIN)
                    simon.createReadingOrder(ReadingOrderId("ro"), ids.discworld, "Watch")
                    deps.hierarchy.service
                        .deleteSeries(ids.discworld)
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.renameReadingOrder(ReadingOrderId("ro"), "City Watch").shouldFailWith<ReadingOrderError.NotFound>()
                    deps.orders.findLive("ro")!!.name shouldBe "Watch"

                    deps.hierarchy.seriesRepo.resolveOrCreate("Discworld") shouldBe ids.discworld
                    simon.renameReadingOrder(ReadingOrderId("ro"), "City Watch").shouldBeInstanceOf<AppResult.Success<Unit>>()
                }
            }
        }

        test("a series deleted under a parent leaves the parent's orders alone") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("simon", UserRoleColumn.ADMIN)
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val simon = deps.serviceAs("simon", UserRole.ADMIN)
                    simon.createReadingOrder(ReadingOrderId("ro"), ids.cosmere, "URO")
                    deps.hierarchy.service
                        .deleteSeries(ids.mistborn)
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.renameReadingOrder(ReadingOrderId("ro"), "URO 2").shouldBeInstanceOf<AppResult.Success<Unit>>()
                }
            }
        }

        test("a create whose first attempt lands between the id check and the name check is a replay, not a clash") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val shared = makeReadingOrderDeps(this)
                runTest {
                    val ids = shared.seedCosmere()
                    val landing = LandsBeforeRead(sql, nth = 2) { landOrder(id = "ro", seriesId = ids.cosmere.value, createdBy = "simon") }
                    val deps = shared.copy(orders = ReadingOrderRepository(landing, shared.hierarchy.bus, SyncRegistry()))

                    deps
                        .serviceAs("simon", UserRole.ADMIN)
                        .createReadingOrder(ReadingOrderId("ro"), ids.cosmere, "URO")
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()

                    shared.orders.findLive("ro")!!.revision shouldBe LANDED_REVISION
                }
            }
        }

        test("another order taking the name between the two checks is still a clash, and so is someone else's id") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val shared = makeReadingOrderDeps(this)
                runTest {
                    val ids = shared.seedCosmere()

                    suspend fun createWhile(
                        series: SeriesId,
                        landed: ListenUpDatabase.() -> Unit,
                    ): AppResult<Unit> {
                        val landing = LandsBeforeRead(sql, nth = 2, landed = landed)
                        return shared
                            .copy(orders = ReadingOrderRepository(landing, shared.hierarchy.bus, SyncRegistry()))
                            .serviceAs("simon", UserRole.ADMIN)
                            .createReadingOrder(ReadingOrderId("ro"), series, "URO")
                    }

                    createWhile(ids.cosmere) { landOrder(id = "other", seriesId = ids.cosmere.value, createdBy = "simon") }
                        .shouldFailWith<ReadingOrderError.NameAlreadyExists>()
                    createWhile(ids.mistborn) { landOrder(id = "ro", seriesId = ids.mistborn.value, createdBy = "jess") }
                        .shouldFailWith<ReadingOrderError.Forbidden>()
                }
            }
        }

        for ([createdBy, deletedAt, refusal] in [
            Triple("jess", null, ReadingOrderError.Forbidden()),
            Triple("jess", 5L, ReadingOrderError.Forbidden()),
            Triple("simon", 5L, ReadingOrderError.NotFound()),
        ]) {
            val state = if (deletedAt == null) "live" else "deleted"
            test("a create whose id lands as $createdBy's $state order, under another name, leaves that order as it is") {
                withSqlDatabase {
                    sql.seedTestLibraryAndFolder()
                    val shared = makeReadingOrderDeps(this)
                    runTest {
                        val ids = shared.seedCosmere()
                        val landing =
                            LandsBeforeRead(sql, nth = 2) {
                                landOrder("ro", ids.cosmere.value, createdBy, name = "Theirs", deletedAt = deletedAt)
                            }

                        val result =
                            shared
                                .copy(orders = ReadingOrderRepository(landing, shared.hierarchy.bus, SyncRegistry()))
                                .serviceAs("simon", UserRole.ADMIN)
                                .createReadingOrder(ReadingOrderId("ro"), ids.cosmere, "URO")

                        result
                            .shouldBeInstanceOf<AppResult.Failure>()
                            .error.code shouldBe refusal.code
                        shared.orders.findAny("ro")!!.let { order ->
                            order.name shouldBe "Theirs"
                            order.createdBy shouldBe createdBy
                            order.deletedAt shouldBe deletedAt
                            order.revision shouldBe LANDED_REVISION
                        }
                    }
                }
            }
        }

        test("attempts at one create racing each other store it once") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val svc = deps.serviceAs("simon", UserRole.ADMIN)
                    val orders = (0 until CONCURRENT_ROUNDS).map { "ro-$it" }

                    val outcomes =
                        withContext(Dispatchers.IO) {
                            orders
                                .flatMap { id ->
                                    (0 until CONCURRENT_CREATES).map {
                                        async { svc.createReadingOrder(ReadingOrderId(id), ids.cosmere, id) }
                                    }
                                }.awaitAll()
                        }

                    outcomes.forEach { it.shouldBeInstanceOf<AppResult.Success<Unit>>() }
                    deps.hierarchy.bus
                        .subscribe()
                        .replayCache
                        .map { it.event.id }
                        .filter { it in orders }
                        .sorted() shouldBe orders.sorted()
                }
            }
        }

        test("renaming an order deleted meanwhile is NotFound, and doesn't bring it back") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val shared = makeReadingOrderDeps(this)
                runTest {
                    val ids = shared.seedCosmere()
                    shared.serviceAs("simon", UserRole.ADMIN).createReadingOrder(ReadingOrderId("ro"), ids.cosmere, "URO")
                    // The gate and the name check have read it; the write is next.
                    val landing = LandsBeforeRead(sql, nth = 3) { landDelete("ro") }

                    shared
                        .copy(orders = ReadingOrderRepository(landing, shared.hierarchy.bus, SyncRegistry()))
                        .serviceAs("simon", UserRole.ADMIN)
                        .renameReadingOrder(ReadingOrderId("ro"), "URO 2")
                        .shouldFailWith<ReadingOrderError.NotFound>()

                    shared.orders.findAny("ro")!!.let { order ->
                        order.deletedAt shouldBe 2
                        order.name shouldBe "URO"
                    }
                }
            }
        }

        test("a series merge and its undo leave an order deleted meanwhile deleted") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val shared = makeReadingOrderDeps(this)
                runTest {
                    val ids = shared.seedCosmere()
                    val svc = shared.serviceAs("simon", UserRole.ADMIN)

                    suspend fun receiptOf(
                        order: String,
                        source: SeriesId,
                        target: SeriesId,
                    ): String {
                        svc.createReadingOrder(ReadingOrderId(order), source, order).shouldBeInstanceOf<AppResult.Success<Unit>>()
                        val _ =
                            sql.seriesMergeReceiptsQueries.insertReceipt(
                                id = "receipt-$order",
                                source_id = source.value,
                                target_id = target.value,
                                merged_at = 1,
                                merged_by = "simon",
                            )
                        val _ =
                            sql.seriesMergeReceiptsQueries.snapshotSourceReadingOrders(
                                receipt_id = "receipt-$order",
                                source_id = source.value,
                            )
                        return "receipt-$order"
                    }

                    fun mergeWhileDeleting(order: String): SeriesMergeReadingOrders {
                        val landing = LandsBeforeRead(sql, nth = 3) { landDelete(order) }
                        return SeriesMergeReadingOrders(ReadingOrderRepository(landing, shared.hierarchy.bus, SyncRegistry()), sql)
                    }

                    val moving = receiptOf("moving", source = ids.discworld, target = ids.mistborn)
                    mergeWhileDeleting("moving").moveOnto(moving, ids.mistborn, "Discworld") shouldBe null

                    // The undo's order is already on its target, as the merge would have left it.
                    val returning = receiptOf("returning", source = ids.cosmere, target = ids.cosmere)
                    mergeWhileDeleting("returning").handBack(returning, ids.mistborn, ids.cosmere, "Cosmere") shouldBe null

                    shared.orders.findAny("moving")!!.let { it.deletedAt to it.seriesId } shouldBe (2L to ids.discworld.value)
                    shared.orders.findAny("returning")!!.let { it.deletedAt to it.seriesId } shouldBe (2L to ids.cosmere.value)
                }
            }
        }
    })

/** Orders raced at once in the concurrency test; each takes [CONCURRENT_CREATES] attempts. */
private const val CONCURRENT_ROUNDS = 20

/** Attempts raced at one create. */
private const val CONCURRENT_CREATES = 4
