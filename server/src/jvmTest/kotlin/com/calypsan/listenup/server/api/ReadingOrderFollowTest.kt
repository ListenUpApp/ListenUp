@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldFailWith
import com.calypsan.listenup.server.testing.withSqlDatabase
import com.calypsan.listenup.server.sync.ReadingOrderFollowRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/** Choosing and clearing a reading order per series, and the follower count (#962). */
class ReadingOrderFollowTest :
    FunSpec({
        test("anyone may follow a built-in on any live series; the row is <user>:<series> and reaches only them") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess")
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    deps
                        .serviceAs("jess")
                        .chooseReadingOrder(ids.cosmere, ReadingOrderChoice.PublicationOrder)
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.follows
                        .pullSince(userId = "jess", cursor = 0, limit = 50)
                        .items
                        .single()
                        .let { follow ->
                            follow.id shouldBe "jess:${ids.cosmere.value}"
                            follow.seriesId shouldBe ids.cosmere.value
                            follow.choice shouldBe ReadingOrderChoiceKind.PUBLICATION
                            follow.readingOrderId shouldBe null
                        }
                    deps.follows
                        .pullSince(userId = "priya", cursor = 0, limit = 50)
                        .items
                        .shouldBeEmpty()
                }
            }
        }

        test("a member may follow a parent's order on a sub-series, but not a child's order on the parent") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess")
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val simon = deps.serviceAs("simon", UserRole.ADMIN)
                    simon.createReadingOrder(ReadingOrderId("ro"), ids.cosmere, "URO")
                    simon.createReadingOrder(ReadingOrderId("mb"), ids.mistborn, "Mistborn with novellas")
                    val jess = deps.serviceAs("jess")
                    jess
                        .chooseReadingOrder(ids.mistborn, ReadingOrderChoice.UserMade(ReadingOrderId("ro")))
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    jess
                        .chooseReadingOrder(ids.cosmere, ReadingOrderChoice.UserMade(ReadingOrderId("ro")))
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    jess
                        .chooseReadingOrder(ids.cosmere, ReadingOrderChoice.UserMade(ReadingOrderId("mb")))
                        .shouldFailWith<ReadingOrderError.ChoiceUnavailable>()
                }
            }
        }

        test("following a missing order, or one on an unrelated series, is ChoiceUnavailable; a missing series NotFound") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess")
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    deps.serviceAs("simon", UserRole.ADMIN).createReadingOrder(ReadingOrderId("dw"), ids.discworld, "Watch")
                    val jess = deps.serviceAs("jess")
                    jess
                        .chooseReadingOrder(ids.cosmere, ReadingOrderChoice.UserMade(ReadingOrderId("ghost")))
                        .shouldFailWith<ReadingOrderError.ChoiceUnavailable>()
                    jess
                        .chooseReadingOrder(ids.cosmere, ReadingOrderChoice.UserMade(ReadingOrderId("dw")))
                        .shouldFailWith<ReadingOrderError.ChoiceUnavailable>()
                    jess
                        .chooseReadingOrder(SeriesId("nope"), ReadingOrderChoice.SeriesOrder)
                        .shouldFailWith<ReadingOrderError.NotFound>()
                }
            }
        }

        test("clear tombstones the row and is idempotent; choosing again revives the same id") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess")
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val jess = deps.serviceAs("jess")
                    val followId = "jess:${ids.cosmere.value}"
                    jess.clearReadingOrderChoice(ids.cosmere).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    jess.chooseReadingOrder(ids.cosmere, ReadingOrderChoice.PublicationOrder)
                    jess.clearReadingOrderChoice(ids.cosmere).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.follows.findLive(followId) shouldBe null
                    val revision =
                        deps.follows
                            .pullSince(userId = "jess", cursor = 0, limit = 5)
                            .items
                            .single()
                            .revision
                    jess.clearReadingOrderChoice(ids.cosmere).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    deps.follows
                        .pullSince(userId = "jess", cursor = 0, limit = 5)
                        .items
                        .single()
                        .revision shouldBe revision
                    jess.chooseReadingOrder(ids.cosmere, ReadingOrderChoice.SeriesOrder)
                    deps.follows.findLive(followId)!!.choice shouldBe ReadingOrderChoiceKind.SERIES
                }
            }
        }

        test("the follower count is people, not follows, and the maker counts too") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                ["simon", "jess", "priya"].forEach { sql.seedTestUser(it) }
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val simon = deps.serviceAs("simon")
                    val ro = ReadingOrderId("ro")
                    simon.createReadingOrder(ro, ids.cosmere, "URO").shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.followerCount(ro) shouldBe AppResult.Success(0)

                    val following = ReadingOrderChoice.UserMade(ro)
                    ["simon", "jess", "priya"].forEach { user ->
                        deps
                            .serviceAs(user)
                            .chooseReadingOrder(ids.cosmere, following)
                            .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    }
                    deps
                        .serviceAs("jess")
                        .chooseReadingOrder(ids.mistborn, following)
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.followerCount(ro) shouldBe AppResult.Success(3)

                    deps
                        .serviceAs("priya")
                        .clearReadingOrderChoice(ids.cosmere)
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.followerCount(ro) shouldBe AppResult.Success(2)
                    deps.serviceAs("boss", UserRole.ADMIN).followerCount(ro) shouldBe AppResult.Success(2)
                }
            }
        }

        test("a follower whose account was deleted isn't counted") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                ["simon", "jess"].forEach { sql.seedTestUser(it) }
                sql.seedTestUser("gone", deletedAt = 5)
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val ro = ReadingOrderId("ro")
                    val simon = deps.serviceAs("simon")
                    simon.createReadingOrder(ro, ids.cosmere, "URO").shouldBeInstanceOf<AppResult.Success<Unit>>()
                    ["jess", "gone"].forEach { user ->
                        deps
                            .serviceAs(user)
                            .chooseReadingOrder(ids.cosmere, ReadingOrderChoice.UserMade(ro))
                            .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    }

                    simon.followerCount(ro) shouldBe AppResult.Success(1)
                }
            }
        }

        test("following an order deleted meanwhile is ChoiceUnavailable, and stores nothing") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("jess")
                val shared = makeReadingOrderDeps(this)
                runTest {
                    val ids = shared.seedCosmere()
                    val ro = ReadingOrderId("ro")
                    shared.serviceAs("simon", UserRole.ADMIN).createReadingOrder(ro, ids.cosmere, "URO")
                    val landing = LandsBeforeRead(sql, nth = 1) { landDelete("ro") }

                    shared
                        .copy(follows = ReadingOrderFollowRepository(landing, shared.hierarchy.bus, SyncRegistry()))
                        .serviceAs("jess")
                        .chooseReadingOrder(ids.cosmere, ReadingOrderChoice.UserMade(ro))
                        .shouldFailWith<ReadingOrderError.ChoiceUnavailable>()

                    landing.hasLanded shouldBe true
                    shared.follows.findLive("jess:${ids.cosmere.value}") shouldBe null
                }
            }
        }

        test("only those who may change the order learn how many follow it") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("simon", canMakeReadingOrders = false)
                sql.seedTestUser("jess")
                val deps = makeReadingOrderDeps(this)
                runTest {
                    val ids = deps.seedCosmere()
                    val ro = ReadingOrderId("ro")
                    val simon = deps.serviceAs("simon", UserRole.ADMIN)
                    simon.createReadingOrder(ro, ids.cosmere, "URO").shouldBeInstanceOf<AppResult.Success<Unit>>()

                    deps.serviceAs("jess").followerCount(ro).shouldFailWith<ReadingOrderError.Forbidden>()
                    // The maker, once they may no longer make orders.
                    deps.serviceAs("simon").followerCount(ro).shouldFailWith<AuthError.PermissionDenied>()
                    simon.followerCount(ReadingOrderId("ghost")).shouldFailWith<ReadingOrderError.NotFound>()
                    simon.deleteReadingOrder(ro).shouldBeInstanceOf<AppResult.Success<Unit>>()
                    simon.followerCount(ro).shouldFailWith<ReadingOrderError.NotFound>()
                }
            }
        }
    })
