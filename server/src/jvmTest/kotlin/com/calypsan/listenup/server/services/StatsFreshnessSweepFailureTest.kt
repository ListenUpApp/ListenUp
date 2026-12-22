package com.calypsan.listenup.server.services

import com.calypsan.listenup.server.scheduler.StatsFreshnessSweepTask
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.MutableClock
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.statsRecorder
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** One listener whose stats can't be corrected must not cost the others theirs, nor be forgotten until midnight. */
class StatsFreshnessSweepFailureTest :
    FunSpec({
        val users = ["a", "b", "c"]

        suspend fun SqlTestDatabases.seedUsersWithStats() {
            val stats = UserStatsRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry())
            users.forEach { id ->
                sql.seedTestUser(id)
                val _ = stats.upsert(deriveUserStats(sql, id, NOON.toEpochMilliseconds()), clientOpId = null, userId = id)
            }
        }

        test("a failing user doesn't stop the others, and alone is tried again on each tick until it works") {
            withSqlDatabase {
                runTest {
                    seedUsersWithStats()
                    val clock = MutableClock(NOON)
                    val visited = mutableListOf<String>()
                    var broken = true
                    val sweep =
                        StatsFreshnessSweepTask(
                            sql = sql,
                            healer = { id ->
                                visited += id
                                check(!(broken && id == "b")) { "b's stats can't be read" }
                                true
                            },
                            clock = clock,
                        )

                    suspend fun tick(): List<String> {
                        visited.clear()
                        val _ = sweep.runOnce()
                        clock.instant += 15.minutes
                        return visited.sorted()
                    }

                    tick() shouldBe users
                    tick() shouldBe ["b"]
                    broken = false
                    tick() shouldBe ["b"]
                    tick() shouldBe []
                }
            }
        }

        test("a cancelled sweep stops instead of counting it as one user's failure") {
            withSqlDatabase {
                runTest {
                    seedUsersWithStats()
                    val visited = mutableListOf<String>()
                    val sweep =
                        StatsFreshnessSweepTask(
                            sql = sql,
                            healer = { id ->
                                visited += id
                                throw CancellationException("shutting down")
                            },
                            clock = MutableClock(NOON),
                        )

                    shouldThrow<CancellationException> { sweep.runOnce() }
                    visited.size shouldBe 1
                }
            }
        }

        test("a restore makes the next tick visit everyone again, even one that lands during a tick") {
            withSqlDatabase {
                runTest {
                    seedUsersWithStats()
                    val visited = mutableListOf<String>()
                    var onVisit: suspend () -> Unit = {}
                    val sweep =
                        StatsFreshnessSweepTask(
                            sql = sql,
                            healer = { id ->
                                visited += id
                                onVisit()
                                true
                            },
                            clock = MutableClock(NOON),
                        )

                    suspend fun tick(): List<String> {
                        visited.clear()
                        val _ = sweep.runOnce()
                        return visited.sorted()
                    }

                    tick() shouldBe users
                    tick() shouldBe []

                    sweep.afterRestore()
                    onVisit = { sweep.afterRestore() }
                    tick() shouldBe users
                    onVisit = {}
                    tick() shouldBe users
                    tick() shouldBe []
                }
            }
        }

        test("a leaderboard row that couldn't be refreshed counts as a failure, so the sweep comes back to it") {
            withSqlDatabase {
                runTest {
                    seedUsersWithStats()
                    val stats = UserStatsRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry())
                    val recorder = statsRecorder(stats, clock = MutableClock(NOON))
                    driver.execute(null, "DROP TABLE public_profiles", 0)

                    shouldThrow<Exception> { recorder.healStaleStats("a") }
                }
            }
        }
    })

private val NOON = Instant.parse("2026-05-22T12:00:00Z")
