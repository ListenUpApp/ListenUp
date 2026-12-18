package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.server.api.createUserPreferencesService
import com.calypsan.listenup.server.api.userPreferencesServiceScopedTo
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.PublicProfileRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.FixedClock
import com.calypsan.listenup.server.testing.activityRecorder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class StatsRecorderHomeZoneChangedTest :
    FunSpec({
        // 2026-12-16T23:30Z: Wednesday in UTC, Thursday 08:30 in Tokyo.
        val now = Instant.parse("2026-12-16T23:30:00Z")

        test("a home zone change re-derives the streak and the public profile in the new zone, and rebuilds no sittings") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                val bus = ChangeBus()
                val registry = SyncRegistry()
                val userStatsRepo = UserStatsRepository(db = sql, bus = bus, registry = registry)
                val publicProfileRepo = PublicProfileRepository(db = sql, bus = bus, registry = registry)
                val events = ListeningEventRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry())
                val sittings = CountingSittingsHook()
                val recorder =
                    StatsRecorder(
                        sql = sql,
                        userStatsRepo = userStatsRepo,
                        bookReadsRepository = BookReadsRepository(db = sql),
                        publicProfileMaintainer =
                            PublicProfileMaintainer(sql = sql, publicProfileRepo = publicProfileRepo, clock = FixedClock(now)),
                        activityRecorder = activityRecorder(bus = bus),
                        statsBackfill = UserStatsBackfillService(sql = sql, userStatsRepo = userStatsRepo, clock = FixedClock(now)),
                        clock = FixedClock(now),
                        sittings = sittings,
                    )
                runTest {
                    // Thursday 01:00 and Wednesday 19:00 in Tokyo — both Wednesday in UTC.
                    listOf("2026-12-16T16:00:00Z", "2026-12-16T10:00:00Z").forEachIndexed { i, endedAt ->
                        val endedAtMs = Instant.parse(endedAt).toEpochMilliseconds()
                        events.upsert(listen("evt-$i", endedAtMs), clientOpId = null, userId = "u1")
                    }

                    recorder.record(StatsEvent.HomeZoneChanged(userId = "u1"))
                    userStatsRepo.getForUser("u1").shouldNotBeNull().currentStreakDays shouldBe 1

                    userPreferencesServiceScopedTo(createUserPreferencesService(sql), member("u1"))
                        .updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo")))
                    recorder.record(StatsEvent.HomeZoneChanged(userId = "u1"))

                    userStatsRepo.getForUser("u1").shouldNotBeNull().currentStreakDays shouldBe 2
                    val profile = publicProfileRepo.pullSince(userId = null, cursor = 0L, limit = 10).items.single()
                    profile.currentStreakDays shouldBe 2
                    sittings.calls shouldBe 0
                }
            }
        }
    })

/** Counts every sittings rebuild asked of it. */
private class CountingSittingsHook : SittingsHook {
    var calls = 0

    override suspend fun reconcile(
        userId: String,
        bookId: String,
    ) {
        calls++
    }

    override suspend fun reconcileUser(userId: String) {
        calls++
    }
}

private fun listen(
    id: String,
    endedAtMs: Long,
) = ListeningEventSyncPayload(
    id = id,
    bookId = "book-1",
    startPositionMs = 0L,
    endPositionMs = 600_000L,
    startedAt = endedAtMs - 600_000L,
    endedAt = endedAtMs,
    playbackSpeed = 1.0f,
    tz = "UTC",
    deviceLabel = null,
    revision = 0L,
    updatedAt = 0L,
    createdAt = 0L,
    deletedAt = null,
)

private fun member(id: String) = PrincipalProvider { UserPrincipal(UserId(id), SessionId("s-$id"), UserRole.MEMBER) }
