package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.api.sync.UserStatsSyncPayload
import com.calypsan.listenup.server.scheduler.StatsFreshnessSweepTask
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.PublicProfileRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.FixedClock
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.activityRecorder
import com.calypsan.listenup.server.testing.seedTestBook
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * Time two devices played at once is one stretch of the listener's time, in every number the server keeps:
 * the stored totals, the leaderboard windows, the hours milestones and the "started a book" threshold.
 * However the spans arrive — live, late, or already counted twice by an older server — the numbers end the same.
 */
class ConcurrentListeningStatsTest :
    FunSpec({
        test("a late-synced overlapping span leaves the same totals as a rebuild, in every arrival order") {
            val phone = span("phone", "b1", fromMin = 0, toMin = 60)
            val tablet = span("tablet", "b2", fromMin = 30, toMin = 90)
            val web = span("web", "b1", fromMin = 10, toMin = 20)
            val orders =
                [
                    [phone, tablet, web],
                    [phone, web, tablet],
                    [tablet, phone, web],
                    [tablet, web, phone],
                    [web, phone, tablet],
                    [web, tablet, phone],
                ]
            orders.forEach { arrival ->
                withClue(arrival.map { it.id }) {
                    withSqlDatabase {
                        val f = ConcurrentListeningFixture(this)
                        runTest {
                            arrival.forEach { f.listen(it) }
                            val live = f.stats()

                            live.totalSecondsAllTime shouldBe 90 * 60L
                            live.totalSecondsLast7Days shouldBe 90 * 60L
                            live.totalSecondsLast30Days shouldBe 90 * 60L
                            live.booksStarted shouldBe 2

                            f.recorder.record(StatsEvent.BulkRecompute(USER))
                            f.stats().withoutSubstrate() shouldBe live.withoutSubstrate()

                            val profile = f.profiles.getById(USER).shouldNotBeNull()
                            profile.totalSecondsAllTime shouldBe 90 * 60L
                            profile.totalSecondsLast365Days shouldBe 90 * 60L
                        }
                    }
                }
            }
        }

        test("the first sweep after an upgrade corrects totals counted twice, and the next writes nothing") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    // Two years back: no window or streak moves, so only the all-time total can give it away.
                    f.persist(span("phone", "b1", fromMin = -2 * YEAR_MIN, toMin = -2 * YEAR_MIN + 60))
                    f.persist(span("tablet", "b1", fromMin = -2 * YEAR_MIN, toMin = -2 * YEAR_MIN + 60))
                    val correct = deriveUserStats(sql, USER, NOW_MS)
                    val _ =
                        f.userStats.upsert(
                            correct.copy(totalSecondsAllTime = 7_200L),
                            clientOpId = null,
                            userId = USER,
                        )
                    f.maintainer.refresh(USER)

                    f.sweep().runOnce() shouldBe 1

                    f.stats().totalSecondsAllTime shouldBe 3_600L
                    f.profiles
                        .getById(USER)
                        .shouldNotBeNull()
                        .totalSecondsAllTime shouldBe 3_600L

                    val revision = f.stats().revision
                    f.sweep().runOnce() shouldBe 0
                    f.stats().revision shouldBe revision
                }
            }
        }

        test("an hours milestone already announced is not announced again after the total was corrected down") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.listen(span("long", "b1", fromMin = -20 * 60, toMin = -20 * 60 + 11 * 60))
                    f.hoursMilestones() shouldBe [10]

                    // The stored total falls below the milestone, as it does for someone whose overlap is no longer doubled.
                    val _ =
                        f.userStats.upsert(
                            f.stats().copy(totalSecondsAllTime = 9 * 3_600L),
                            clientOpId = null,
                            userId = USER,
                        )
                    f.listen(span("next", "b1", fromMin = 0, toMin = 10))

                    f.hoursMilestones() shouldBe [10]
                }
            }
        }

        test("forty seconds on two devices together is not yet a started book") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.recorder.record(
                        StatsEvent.BookRestarted(
                            userId = USER,
                            bookId = "b1",
                            occurredAt = Instant.fromEpochMilliseconds(BASE_MS),
                            isReread = false,
                        ),
                    )
                    f.listen(spanMs("phone", "b1", BASE_MS, BASE_MS + 40_000L))
                    f.listen(spanMs("tablet", "b1", BASE_MS, BASE_MS + 40_000L))
                    f.startedBooks().shouldBeEmpty()

                    f.listen(spanMs("phone-2", "b1", BASE_MS + 50_000L, BASE_MS + 70_000L))
                    f.startedBooks() shouldHaveSize 1
                }
            }
        }
    })

private const val USER = "u1"
private const val BASE_MS = 1_779_451_200_000L // 2026-05-22 12:00 UTC
private const val NOW_MS = BASE_MS + 3 * 3_600_000L
private const val MINUTE_MS = 60_000L
private const val YEAR_MIN = 365L * 24 * 60

private fun span(
    id: String,
    bookId: String,
    fromMin: Long,
    toMin: Long,
) = spanMs(id, bookId, BASE_MS + fromMin * MINUTE_MS, BASE_MS + toMin * MINUTE_MS)

private fun spanMs(
    id: String,
    bookId: String,
    startedAt: Long,
    endedAt: Long,
) = ListeningEventSyncPayload(
    id = id,
    bookId = bookId,
    startPositionMs = 0L,
    endPositionMs = endedAt - startedAt,
    startedAt = startedAt,
    endedAt = endedAt,
    playbackSpeed = 1.0f,
    tz = "UTC",
    deviceLabel = id,
    revision = 0L,
    updatedAt = 0L,
    createdAt = 0L,
    deletedAt = null,
)

private fun UserStatsSyncPayload.withoutSubstrate() = copy(revision = 0L, updatedAt = 0L, createdAt = 0L)

/** The live stats path over one database: every write goes through the real recorder and projection. */
private class ConcurrentListeningFixture(
    private val dbs: SqlTestDatabases,
) {
    private val clock = FixedClock(Instant.fromEpochMilliseconds(NOW_MS))
    private val bus = ChangeBus()
    private val registry = SyncRegistry()
    private val activities = ActivityRepository(db = dbs.sql)
    private val events = ListeningEventRepository(db = dbs.sql, bus = ChangeBus(), registry = SyncRegistry())
    val userStats = UserStatsRepository(db = dbs.sql, bus = bus, registry = registry, clock = clock)
    val profiles = PublicProfileRepository(db = dbs.sql, bus = bus, registry = registry)
    val maintainer = PublicProfileMaintainer(sql = dbs.sql, publicProfileRepo = profiles, clock = clock)
    val recorder =
        StatsRecorder(
            sql = dbs.sql,
            userStatsRepo = userStats,
            bookReadsRepository = BookReadsRepository(db = dbs.sql),
            publicProfileMaintainer = maintainer,
            activityRecorder = dbs.activityRecorder(bus = bus),
            statsBackfill = UserStatsBackfillService(sql = dbs.sql, userStatsRepo = userStats, clock = clock),
            clock = clock,
        )

    init {
        dbs.sql.seedTestUser(USER)
        dbs.sql.seedTestLibraryAndFolder()
        dbs.sql.seedTestBook("b1")
        dbs.sql.seedTestBook("b2")
    }

    /** A new sweep, as after a restart: its first tick visits everyone. */
    fun sweep() =
        StatsFreshnessSweepTask(
            sql = dbs.sql,
            updater = UserStatsUpdater(dbs.sql, userStats, maintainer),
            clock = clock,
        )

    suspend fun persist(span: ListeningEventSyncPayload) {
        val _ = events.upsert(span, clientOpId = null, userId = USER)
    }

    suspend fun listen(span: ListeningEventSyncPayload) {
        persist(span)
        recorder.record(StatsEvent.ListeningSessionClosed(userId = USER, span = span))
    }

    suspend fun stats(): UserStatsSyncPayload = userStats.getForUser(USER).shouldNotBeNull()

    suspend fun hoursMilestones(): List<Int> =
        activities
            .page(before = null, limit = 100)
            .filter { it.type == ActivityType.LISTENING_MILESTONE }
            .map { it.milestoneValue }

    suspend fun startedBooks() = activities.page(before = null, limit = 100).filter { it.type == ActivityType.STARTED_BOOK }
}
