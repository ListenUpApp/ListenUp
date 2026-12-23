package com.calypsan.listenup.server.services

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.api.sync.UserStatsSyncPayload
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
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
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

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
                    f.storeTotalSeconds(9 * 3_600L)
                    f.listen(span("next", "b1", fromMin = 0, toMin = 10))

                    f.hoursMilestones() shouldBe [10]
                }
            }
        }

        test("a sweep landing right after a listen is saved neither swallows its milestone nor announces it twice") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.listen(span("nine-hours", "b1", fromMin = -20 * 60, toMin = -20 * 60 + 9 * 60))

                    f.duringNextCommit { f.heal() }
                    f.listen(span("two-more", "b1", fromMin = 0, toMin = 2 * 60))
                    f.hoursMilestones() shouldBe [10]

                    f.sweep().runOnce() shouldBe 0
                    f.hoursMilestones() shouldBe [10]
                }
            }
        }

        test("a listen saved while a sweep is working is not overwritten by the sweep's older answer") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.listen(span("first", "b1", fromMin = 0, toMin = 60))
                    f.storeTotalSeconds(1L)

                    val listen = f.afterNextSpanRead { f.listen(span("second", "b1", fromMin = 60, toMin = 90)) }
                    f.heal() shouldBe true
                    listen.await()

                    f.stats().totalSecondsAllTime shouldBe 90 * 60L
                    f.profiles
                        .getById(USER)
                        .shouldNotBeNull()
                        .totalSecondsAllTime shouldBe 90 * 60L
                }
            }
        }

        test("a sweep that finds imported history the stored total lacks corrects it without announcing old milestones") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.listen(span("live", "b1", fromMin = 0, toMin = 10))
                    // An import saves its sessions first and recomputes last; a sweep can land in between.
                    f.persist(span("abs:1", "b1", fromMin = -100 * 60, toMin = -88 * 60))

                    f.sweep().runOnce() shouldBe 1
                    f.stats().totalSecondsAllTime shouldBe (12 * 60 + 10) * 60L
                    f.recorder.record(StatsEvent.BulkRecompute(USER))
                    f.listen(span("next", "b1", fromMin = 20, toMin = 30))

                    f.hoursMilestones().shouldBeEmpty()
                }
            }
        }

        test("a phone that drops off just after its listen is saved still has the listen counted once") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    val long = span("long", "b1", fromMin = 0, toMin = 11 * 60)
                    lateinit var call: Job
                    f.duringNextCommit { call.cancel() }
                    call = launch(start = CoroutineStart.LAZY) { f.listen(long) }
                    call.join()
                    call.isCancelled shouldBe true
                    // The phone never heard back, so it sends the same listen again.
                    f.listen(long)

                    f.stats().totalSecondsAllTime shouldBe 11 * 3_600L
                    f.hoursMilestones() shouldBe [10]
                    f.listeningSessions() shouldHaveSize 1
                }
            }
        }

        test("a listen given up on while waiting its turn stores nothing and holds nobody up") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.recorder.commitAndRecord(USER) {
                        val waiting =
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                f.listen(span("dropped", "b1", fromMin = 0, toMin = 10))
                            }
                        waiting.cancelAndJoin()
                        Unit to null
                    }
                    f.listen(span("next", "b1", fromMin = 20, toMin = 30))

                    f.stats().totalSecondsAllTime shouldBe 10 * 60L
                }
            }
        }

        test("a listen in the middle of an import does not announce what the days imported before it reached") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    // Twelve hours over the eight days before today, saved but not yet recomputed.
                    for (day in 1..8) {
                        val start = -day * DAY_MIN
                        f.persist(span("abs:$day", "b1", fromMin = start, toMin = start + 90))
                    }

                    f.listen(span("live", "b1", fromMin = 0, toMin = 10))

                    f.stats().totalSecondsAllTime shouldBe (12 * 60 + 10) * 60L
                    f.stats().currentStreakDays shouldBe 9
                    f.hoursMilestones().shouldBeEmpty()
                    f.streakMilestones().shouldBeEmpty()
                }
            }
        }

        test("a correction that lands while the listen that makes day seven is playing does not swallow the milestone") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.listenSixDaysBeforeToday()
                    // The place saved as the book starts already makes today a streak day.
                    f.savePlace(atMin = 0)
                    f.heal() shouldBe true
                    f.stats().currentStreakDays shouldBe 7
                    f.streakMilestones().shouldBeEmpty()

                    f.listen(span("seventh", "b1", fromMin = 0, toMin = 10))

                    f.streakMilestones().map { it.milestoneValue } shouldBe [7]
                }
            }
        }

        test("day seven is announced once, however many listens, retries, restarts and devices it brings") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.listenSixDaysBeforeToday()
                    f.savePlace(atMin = 0)
                    val _ = f.heal()

                    // Two devices at once, then the first one's retry.
                    val phone = span("phone", "b1", fromMin = 0, toMin = 10)
                    val tablet = span("tablet", "b2", fromMin = 5, toMin = 15)
                    [phone, tablet].map { launch(Dispatchers.Default) { f.listen(it) } }.joinAll()
                    f.listen(phone)
                    f.streakMilestones().map { it.milestoneValue } shouldBe [7]

                    // More of the same day, before and after a restart, with a correction in between.
                    f.listen(span("later", "b1", fromMin = 20, toMin = 30))
                    val _ = f.sweep().runOnce()
                    val evening = span("evening", "b1", fromMin = 40, toMin = 50)
                    f.persist(evening)
                    f.newRecorder().record(StatsEvent.ListeningSessionClosed(userId = USER, span = evening))
                    f.recorder.record(
                        StatsEvent.BookCompleted(
                            userId = USER,
                            bookId = "b2",
                            occurredAt = Instant.fromEpochMilliseconds(NOW_MS),
                        ),
                    )
                    // A listen from inside the run that syncs late.
                    f.listen(span("late", "b2", fromMin = -2 * DAY_MIN + 60, toMin = -2 * DAY_MIN + 70))

                    f.stats().currentStreakDays shouldBe 7
                    f.streakMilestones().map { it.milestoneValue } shouldBe [7]
                }
            }
        }

        test("listening today announces the milestone of an imported streak that reaches it today") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    for (day in 0..6) {
                        f.persist(span("abs:$day", "b1", fromMin = -day * DAY_MIN, toMin = -day * DAY_MIN + 10))
                    }
                    f.recorder.record(StatsEvent.BulkRecompute(USER))
                    f.streakMilestones().shouldBeEmpty()

                    f.listen(span("live", "b1", fromMin = 20, toMin = 30))

                    // True, and dated today: the import made day seven today, and today was listened to.
                    f.streakMilestones().map { it.milestoneValue to it.occurredAt } shouldBe [7 to BASE_MS + 10 * MINUTE_MS]
                }
            }
        }

        test("an old listen that syncs late does not announce the milestone of an imported streak it falls inside") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    for (day in 1..7) {
                        f.persist(span("abs:$day", "b1", fromMin = -day * DAY_MIN, toMin = -day * DAY_MIN + 10))
                    }
                    f.recorder.record(StatsEvent.BulkRecompute(USER))
                    f.stats().currentStreakDays shouldBe 7

                    f.listen(span("late", "b2", fromMin = -3 * DAY_MIN + 60, toMin = -3 * DAY_MIN + 70))

                    f.streakMilestones().shouldBeEmpty()
                }
            }
        }

        test("a listen that takes an imported total past a milestone announces that one") {
            withSqlDatabase {
                val f = ConcurrentListeningFixture(this)
                runTest {
                    f.persist(span("abs:1", "b1", fromMin = -100 * 60, toMin = -51 * 60))

                    f.listen(span("live", "b1", fromMin = 0, toMin = 60))

                    f.hoursMilestones() shouldBe [50]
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
private const val DAY_MIN = 24L * 60
private const val YEAR_MIN = 365 * DAY_MIN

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

/** The live stats path over one database: every write goes through the real event store, recorder and projection. */
private class ConcurrentListeningFixture(
    private val dbs: SqlTestDatabases,
) {
    private val clock = FixedClock(Instant.fromEpochMilliseconds(NOW_MS))
    private val bus = ChangeBus()
    private val registry = SyncRegistry()
    private val activities = ActivityRepository(db = dbs.sql)
    private val interleaved = CoroutineScope(Dispatchers.Default)

    // Its own bus, so work run from inside a commit's announcement never waits on that same announcement.
    private val eventBus = ChangeBus()
    private val recorderDriver = AfterSpanReadDriver(dbs.driver)
    private val recorderSql = ListenUpDatabase(recorderDriver)
    val userStats = UserStatsRepository(db = dbs.sql, bus = bus, registry = registry, clock = clock)
    val profiles = PublicProfileRepository(db = dbs.sql, bus = bus, registry = registry)
    val maintainer = PublicProfileMaintainer(sql = dbs.sql, publicProfileRepo = profiles, clock = clock)
    val recorder = newRecorder()
    private val events =
        ListeningEventRepository(db = dbs.sql, bus = eventBus, registry = SyncRegistry(), statsRecorder = recorder)
    private val positions =
        PlaybackPositionRepository(db = dbs.sql, bus = ChangeBus(), registry = SyncRegistry(), clock = clock, statsRecorder = recorder)
    private val eventsOnly = ListeningEventRepository(db = dbs.sql, bus = ChangeBus(), registry = SyncRegistry())

    init {
        dbs.sql.seedTestUser(USER)
        dbs.sql.seedTestLibraryAndFolder()
        dbs.sql.seedTestBook("b1")
        dbs.sql.seedTestBook("b2")
    }

    /** A new recorder over the same database, as after a restart. */
    fun newRecorder() =
        StatsRecorder(
            sql = recorderSql,
            userStatsRepo = userStats,
            bookReadsRepository = BookReadsRepository(db = dbs.sql),
            publicProfileMaintainer = maintainer,
            activityRecorder = dbs.activityRecorder(bus = bus),
            statsBackfill = UserStatsBackfillService(sql = dbs.sql, userStatsRepo = userStats, clock = clock),
            clock = clock,
        )

    /** A new sweep, as after a restart: its first tick visits everyone. */
    fun sweep() = StatsFreshnessSweepTask(sql = dbs.sql, healer = recorder, clock = clock)

    suspend fun heal(): Boolean = recorder.healStaleStats(USER)

    /**
     * Runs [work] between the next span's commit and anything that follows it, giving it [INTERLEAVE_WAIT] to
     * finish. Work that must wait for the listen to be counted is still waiting then, and is dropped.
     */
    suspend fun duringNextCommit(work: suspend () -> Unit) {
        val seen = eventBus.subscribe().replayCache.size
        val _ =
            interleaved.launch(Dispatchers.Unconfined) {
                val _ = eventBus.subscribe().drop(seen).first()
                runBlocking { val _ = withTimeoutOrNull(INTERLEAVE_WAIT) { work() } }
            }
    }

    /**
     * Starts [work] once the recorder has next read the spans and not yet written their total, and holds the
     * recorder there until [work] is done or has shown for [INTERLEAVE_WAIT] that it is waiting its turn.
     */
    fun afterNextSpanRead(work: suspend () -> Unit): Deferred<Unit> {
        val done = CompletableDeferred<Unit>()
        recorderDriver.afterNextSpanRead = {
            val _ =
                interleaved.launch {
                    work()
                    val _ = done.complete(Unit)
                }
            runBlocking { val _ = withTimeoutOrNull(INTERLEAVE_WAIT) { done.await() } }
        }
        return done
    }

    /** Saves [span] without counting it, as an import does until its final recompute. */
    suspend fun persist(span: ListeningEventSyncPayload) {
        val _ = eventsOnly.upsert(span, clientOpId = null, userId = USER)
    }

    suspend fun listen(span: ListeningEventSyncPayload) {
        val _ = events.upsert(span, clientOpId = null, userId = USER)
    }

    /** Ten minutes on each of the six days before today: a streak of six, and today makes seven. */
    suspend fun listenSixDaysBeforeToday() {
        for (day in 6 downTo 1) listen(span("day-$day", "b1", fromMin = -day * DAY_MIN, toMin = -day * DAY_MIN + 10))
    }

    /** Saves a place in b1, as a player does while it plays. */
    suspend fun savePlace(atMin: Long) {
        val _ =
            positions.recordPosition(
                userId = USER,
                bookId = "b1",
                positionMs = 0L,
                lastPlayedAt = BASE_MS + atMin * MINUTE_MS,
                finished = false,
                playbackSpeed = 1f,
                currentChapterId = null,
            )
    }

    /** Overwrites the stored all-time total, as an older server or an older counting rule left it. */
    suspend fun storeTotalSeconds(seconds: Long) {
        val _ = userStats.upsert(stats().copy(totalSecondsAllTime = seconds), clientOpId = null, userId = USER)
    }

    suspend fun stats(): UserStatsSyncPayload = userStats.getForUser(USER).shouldNotBeNull()

    suspend fun hoursMilestones(): List<Int> =
        activities
            .page(before = null, limit = 100)
            .filter { it.type == ActivityType.LISTENING_MILESTONE }
            .map { it.milestoneValue }

    suspend fun streakMilestones() = activities.page(before = null, limit = 100).filter { it.type == ActivityType.STREAK_MILESTONE }

    suspend fun listeningSessions() = activities.page(before = null, limit = 100).filter { it.type == ActivityType.LISTENING_SESSION }

    suspend fun startedBooks() = activities.page(before = null, limit = 100).filter { it.type == ActivityType.STARTED_BOOK }
}

/** How long interleaved work gets to finish; work held back by a lock can never finish in it, however fast the machine. */
private val INTERLEAVE_WAIT = 1.seconds

/** Runs [afterNextSpanRead] once, just before the query that follows a user's spans in the stats derivation. */
private class AfterSpanReadDriver(
    private val delegate: SqlDriver,
) : SqlDriver by delegate {
    @Volatile
    var afterNextSpanRead: (() -> Unit)? = null

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        if ("COUNT(*)" in sql && "book_reads" in sql) {
            val action = afterNextSpanRead
            afterNextSpanRead = null
            action?.invoke()
        }
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }
}
