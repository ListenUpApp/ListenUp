@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.sync.ReadingOrderRepository
import com.calypsan.listenup.server.db.sqldelight.ReadingOrdersQueries
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.domain.readingorder.ReadingOrderName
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
import kotlinx.coroutines.test.runTest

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

                    simon.deleteReadingOrder(ReadingOrderId("ro")).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    deps.orders.findLive("ro") shouldBe null
                    deps.members.liveMembers("ro").shouldBeEmpty()
                    deps.follows.liveFollowersOf("ro").shouldBeEmpty()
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
                    val landing = LandsAfterFirstRead(sql) { landOrder(id = "ro", seriesId = ids.cosmere.value, createdBy = "simon") }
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
                        val landing = LandsAfterFirstRead(sql, landed)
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
    })

/** The revision [landOrder] stores, so a test can see that nothing wrote the row again. */
private const val LANDED_REVISION = 900L

/** Stores an order named "URO" directly, as another request that got there first would have. */
private fun ListenUpDatabase.landOrder(
    id: String,
    seriesId: String,
    createdBy: String,
) {
    val _ =
        readingOrdersQueries.insert(
            id = id,
            series_id = seriesId,
            name = "URO",
            normalized_name = ReadingOrderName.normalize("URO"),
            created_by = createdBy,
            created_at = 1,
            updated_at = 1,
            revision = LANDED_REVISION,
            deleted_at = null,
            client_op_id = null,
        )
}

/** [db], with [landed] happening just before the second time reading orders are read. */
private class LandsAfterFirstRead(
    private val db: ListenUpDatabase,
    private val landed: ListenUpDatabase.() -> Unit,
) : ListenUpDatabase by db {
    private var reads = 0

    override val readingOrdersQueries: ReadingOrdersQueries
        get() {
            if (++reads == 2) db.landed()
            return db.readingOrdersQueries
        }
}
