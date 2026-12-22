package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.api.sync.UserStatsSyncPayload
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.FixedClock
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.statsRecorder
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * Verifies the lazy window-decay logic on [UserStatsRepository.pullSince]:
 *
 *  - A stale stats row (updatedAt > 1 hour ago) triggers [StaleStatsHealer.healStaleStats]
 *    before the page is returned, so the returned row reflects current windows.
 *  - A fresh stats row (updatedAt within the last hour) is returned unchanged —
 *    no recompute is fired.
 *
 * Strategy: we seed the stats row using a repo whose clock is set to `thenMs`
 * (the historical time), so `updatedAt` is written as `thenMs`. Then we evaluate
 * staleness with a repo whose clock is set to `nowMs`. This way we can precisely
 * control the apparent age of the stats row without raw SQL.
 */
class UserStatsLazyDecayTest :
    FunSpec({

        // Base instant: 2026-05-22 12:00:00 UTC
        val nowMs = 1_779_451_200_000L
        val dayMs = 86_400_000L

        fun eventAt(
            id: String,
            bookId: String,
            endedAtMs: Long,
            wallSeconds: Long = 30L,
        ): ListeningEventSyncPayload =
            ListeningEventSyncPayload(
                id = id,
                bookId = bookId,
                startPositionMs = 0L,
                endPositionMs = wallSeconds * 1_000L,
                startedAt = endedAtMs - wallSeconds * 1_000L,
                endedAt = endedAtMs,
                playbackSpeed = 1.0f,
                tz = "UTC",
                deviceLabel = null,
                revision = 0L,
                updatedAt = 0L,
                createdAt = 0L,
                deletedAt = null,
            )

        test("stale stats row triggers recompute: windows are corrected in pullSince result") {
            withSqlDatabase {
                // thenMs: 2 hours before nowMs — the stats row was written then, making it stale.
                val thenMs = nowMs - 2 * 60 * 60 * 1_000L
                val thenClock = FixedClock(Instant.fromEpochMilliseconds(thenMs))
                val nowClock = FixedClock(Instant.fromEpochMilliseconds(nowMs))

                val bus = ChangeBus()
                // statsRepoThen writes rows with updatedAt = thenMs (stale)
                val statsRepoThen = UserStatsRepository(db = sql, bus = bus, registry = SyncRegistry(), clock = thenClock)
                val eventRepo = ListeningEventRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry())

                runTest {
                    // Seed an event from 10 days ago for u1.
                    // After recompute against nowMs, the 7-day window should be 0 (event is outside 7d).
                    val oldEvent = eventAt("evt-old", "book-1", endedAtMs = nowMs - 10 * dayMs, wallSeconds = 3600L)
                    eventRepo.upsert(oldEvent, clientOpId = null, userId = "u1")

                    // Upsert a stats row whose windows say 3600s in 7d (stale — computed back when
                    // the event was within the 7-day window). updatedAt will be set to thenMs by the thenClock.
                    val staleStats =
                        com.calypsan.listenup.api.sync.UserStatsSyncPayload(
                            id = "u1",
                            totalSecondsAllTime = 3600L,
                            totalSecondsLast7Days = 3600L,
                            totalSecondsLast30Days = 3600L,
                            booksStarted = 1,
                            booksFinished = 0,
                            currentStreakDays = 1,
                            longestStreakDays = 1,
                            lastEventDate = null,
                            revision = 0L,
                            updatedAt = 0L, // overwritten by writePayload to thenMs
                            createdAt = 0L,
                            deletedAt = null,
                        )
                    statsRepoThen.upsert(staleStats, clientOpId = null, userId = "u1")

                    val revisionAfterSeed = statsRepoThen.getForUser("u1").shouldNotBeNull().revision

                    // Now create a repo with the current clock and a lazy-decay healer.
                    val healer = statsRecorder(statsRepoThen, clock = nowClock)
                    val statsRepoWithDecay =
                        UserStatsRepository(
                            db = sql,
                            bus = bus,
                            registry = SyncRegistry(),
                            clock = nowClock,
                            staleStatsHealer = { healer },
                        )

                    val page = statsRepoWithDecay.pullSince(userId = "u1", cursor = 0L, limit = 50)

                    val item = page.items.firstOrNull().shouldNotBeNull()
                    // After recompute: event is 10 days old → outside 7-day window → totalSecondsLast7Days = 0
                    item.totalSecondsLast7Days shouldBe 0L
                    // Revision must have advanced (recompute fired the upsert)
                    item.revision shouldBeGreaterThan revisionAfterSeed
                }
            }
        }

        test("fresh stats row skips recompute: windows are returned unchanged") {
            withSqlDatabase {
                // thenMs: 30 minutes before nowMs — within the 1-hour freshness threshold.
                val thenMs = nowMs - 30 * 60 * 1_000L
                val thenClock = FixedClock(Instant.fromEpochMilliseconds(thenMs))
                val nowClock = FixedClock(Instant.fromEpochMilliseconds(nowMs))

                val bus = ChangeBus()
                val statsRepoThen = UserStatsRepository(db = sql, bus = bus, registry = SyncRegistry(), clock = thenClock)
                val eventRepo = ListeningEventRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry())

                runTest {
                    val oldEvent = eventAt("evt-old", "book-1", endedAtMs = nowMs - 10 * dayMs, wallSeconds = 3600L)
                    eventRepo.upsert(oldEvent, clientOpId = null, userId = "u1")

                    // Upsert stats with stale window values, but updatedAt = thenMs (fresh — 30 min ago).
                    val freshStats =
                        com.calypsan.listenup.api.sync.UserStatsSyncPayload(
                            id = "u1",
                            totalSecondsAllTime = 3600L,
                            totalSecondsLast7Days = 3600L,
                            totalSecondsLast30Days = 3600L,
                            booksStarted = 1,
                            booksFinished = 0,
                            currentStreakDays = 1,
                            longestStreakDays = 1,
                            lastEventDate = null,
                            revision = 0L,
                            updatedAt = 0L,
                            createdAt = 0L,
                            deletedAt = null,
                        )
                    statsRepoThen.upsert(freshStats, clientOpId = null, userId = "u1")

                    val revisionAfterSeed = statsRepoThen.getForUser("u1").shouldNotBeNull().revision

                    val healer = statsRecorder(statsRepoThen, clock = nowClock)
                    val statsRepoWithDecay =
                        UserStatsRepository(
                            db = sql,
                            bus = bus,
                            registry = SyncRegistry(),
                            clock = nowClock,
                            staleStatsHealer = { healer },
                        )

                    val page = statsRepoWithDecay.pullSince(userId = "u1", cursor = 0L, limit = 50)

                    val item = page.items.firstOrNull().shouldNotBeNull()
                    // No recompute — row is fresh — stale window value 3600 is returned as-is
                    item.totalSecondsLast7Days shouldBe 3600L
                    // Revision is unchanged
                    item.revision shouldBe revisionAfterSeed
                }
            }
        }

        test("production-like wiring (lazy provider) fires recompute when stale") {
            // Mirrors the Koin binding shape: `staleStatsHealer = { get<StatsRecorder>() }`.
            // Both repos are constructed before the provider is ever invoked — no cycle at start-up.
            // The provider is only called on first pullSince(), by which time both are live.
            withSqlDatabase {
                val thenMs = nowMs - 2 * 60 * 60 * 1_000L
                val thenClock = FixedClock(Instant.fromEpochMilliseconds(thenMs))
                val nowClock = FixedClock(Instant.fromEpochMilliseconds(nowMs))
                val bus = ChangeBus()

                // statsRepoThen seeds the stale row.
                val statsRepoThen = UserStatsRepository(db = sql, bus = bus, registry = SyncRegistry(), clock = thenClock)
                // Production-like repo: provider returns the recorder, but the recorder is not
                // yet constructed when statsRepoWithDecay is constructed — same as Koin.
                lateinit var recorder: StatsRecorder
                val statsRepoWithDecay =
                    UserStatsRepository(
                        db = sql,
                        bus = bus,
                        registry = SyncRegistry(),
                        clock = nowClock,
                        staleStatsHealer = { recorder },
                    )
                // Construct the recorder after the repo — mirroring Koin's resolution order.
                recorder = statsRecorder(statsRepoThen, clock = nowClock)

                val eventRepo = ListeningEventRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry())

                runTest {
                    val oldEvent = eventAt("evt-koin", "book-1", endedAtMs = nowMs - 10 * dayMs, wallSeconds = 3600L)
                    eventRepo.upsert(oldEvent, clientOpId = null, userId = "u1")

                    val staleStats =
                        com.calypsan.listenup.api.sync.UserStatsSyncPayload(
                            id = "u1",
                            totalSecondsAllTime = 3600L,
                            totalSecondsLast7Days = 3600L,
                            totalSecondsLast30Days = 3600L,
                            booksStarted = 1,
                            booksFinished = 0,
                            currentStreakDays = 1,
                            longestStreakDays = 1,
                            lastEventDate = null,
                            revision = 0L,
                            updatedAt = 0L,
                            createdAt = 0L,
                            deletedAt = null,
                        )
                    statsRepoThen.upsert(staleStats, clientOpId = null, userId = "u1")
                    val revisionAfterSeed = statsRepoThen.getForUser("u1").shouldNotBeNull().revision

                    val page = statsRepoWithDecay.pullSince(userId = "u1", cursor = 0L, limit = 50)

                    val item = page.items.firstOrNull().shouldNotBeNull()
                    // Lazy-decay fires: event is 10 days old → outside 7-day window
                    item.totalSecondsLast7Days shouldBe 0L
                    item.revision shouldBeGreaterThan revisionAfterSeed
                }
            }
        }

        test("a correction that fails doesn't fail the sync, which serves the row as it was") {
            withSqlDatabase {
                runTest {
                    val page = staleRowRepo { error("the history can't be read") }.pullSince(userId = "u1", cursor = 0L, limit = 50)

                    page.items.single().totalSecondsAllTime shouldBe 3_600L
                }
            }
        }

        test("a sync cancelled during the correction stops there") {
            withSqlDatabase {
                runTest {
                    val repo = staleRowRepo { throw CancellationException("the phone went away") }

                    shouldThrow<CancellationException> { repo.pullSince(userId = "u1", cursor = 0L, limit = 50) }
                }
            }
        }
    })

/** A store holding one stats row for `u1`, two hours old and so due a correction, which it asks [healer] for. */
private suspend fun SqlTestDatabases.staleRowRepo(healer: StaleStatsHealer): UserStatsRepository {
    val now = Instant.parse("2026-05-22T12:00:00Z")
    val writer = UserStatsRepository(sql, ChangeBus(), SyncRegistry(), FixedClock(now - 2.hours))
    val row =
        UserStatsSyncPayload(
            id = "u1",
            totalSecondsAllTime = 3_600L,
            totalSecondsLast7Days = 0L,
            totalSecondsLast30Days = 0L,
            booksStarted = 1,
            booksFinished = 0,
            currentStreakDays = 0,
            longestStreakDays = 1,
            lastEventDate = null,
            revision = 0L,
            updatedAt = 0L,
            createdAt = 0L,
            deletedAt = null,
        )
    val _ = writer.upsert(row, clientOpId = null, userId = "u1")
    return UserStatsRepository(sql, ChangeBus(), SyncRegistry(), FixedClock(now), staleStatsHealer = { healer })
}
