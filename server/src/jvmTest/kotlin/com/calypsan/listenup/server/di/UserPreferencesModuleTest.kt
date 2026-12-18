package com.calypsan.listenup.server.di

import com.calypsan.listenup.api.UserPreferencesService
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.server.api.userPreferencesServiceScopedTo
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.services.BookReadsRepository
import com.calypsan.listenup.server.services.ListeningEventRepository
import com.calypsan.listenup.server.services.PublicProfileMaintainer
import com.calypsan.listenup.server.services.StatsRecorder
import com.calypsan.listenup.server.services.UserStatsBackfillService
import com.calypsan.listenup.server.services.UserStatsRepository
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
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * The production [userPreferencesModule] wires a zone change to the stats recompute — a lambda Koin's
 * verify cannot see into, so this builds the service from the module itself and watches the streak move.
 */
class UserPreferencesModuleTest :
    FunSpec({
        test("a zone change through the module's service re-derives the streak in the new zone") {
            // 2026-12-16T23:30Z: Wednesday in UTC, Thursday 08:30 in Tokyo.
            val clock = FixedClock(Instant.parse("2026-12-16T23:30:00Z"))
            withSqlDatabase {
                sql.seedTestUser("u1")
                val bus = ChangeBus()
                val registry = SyncRegistry()
                val userStats = UserStatsRepository(db = sql, bus = bus, registry = registry)
                val app =
                    koinApplication {
                        modules(
                            userPreferencesModule(),
                            module {
                                single<ListenUpDatabase> { sql }
                                single<Clock> { clock }
                                single { bus }
                                single {
                                    StatsRecorder(
                                        sql = sql,
                                        userStatsRepo = userStats,
                                        bookReadsRepository = BookReadsRepository(db = sql),
                                        publicProfileMaintainer =
                                            PublicProfileMaintainer(
                                                sql = sql,
                                                publicProfileRepo = PublicProfileRepository(db = sql, bus = bus, registry = registry),
                                                clock = clock,
                                            ),
                                        activityRecorder = activityRecorder(bus = bus),
                                        statsBackfill = UserStatsBackfillService(sql = sql, userStatsRepo = userStats, clock = clock),
                                        clock = clock,
                                    )
                                }
                            },
                        )
                    }
                try {
                    runTest {
                        // Thursday 01:00 and Wednesday 19:00 in Tokyo — both Wednesday in UTC.
                        val events = ListeningEventRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry())
                        listOf("2026-12-16T16:00:00Z", "2026-12-16T10:00:00Z").forEachIndexed { i, endedAt ->
                            events.upsert(listen("evt-$i", Instant.parse(endedAt)), clientOpId = null, userId = "u1")
                        }
                        val service =
                            userPreferencesServiceScopedTo(
                                app.koin.get<UserPreferencesService>(),
                                PrincipalProvider { UserPrincipal(UserId("u1"), SessionId("s-u1"), UserRole.MEMBER) },
                            )

                        service.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("UTC")))
                        userStats.getForUser("u1").shouldNotBeNull().currentStreakDays shouldBe 1

                        service.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo")))
                        userStats.getForUser("u1").shouldNotBeNull().currentStreakDays shouldBe 2
                    }
                } finally {
                    app.close()
                }
            }
        }
    })

private fun listen(
    id: String,
    endedAt: Instant,
): ListeningEventSyncPayload {
    val endedAtMs = endedAt.toEpochMilliseconds()
    return ListeningEventSyncPayload(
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
}
