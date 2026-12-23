package com.calypsan.listenup.server.services

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.hardcover.HARDCOVER_SCOPES
import com.calypsan.listenup.server.hardcover.HardcoverBookLinkStore
import com.calypsan.listenup.server.hardcover.HardcoverConnectionStore
import com.calypsan.listenup.server.hardcover.HardcoverExclusions
import com.calypsan.listenup.server.hardcover.HardcoverMe
import com.calypsan.listenup.server.hardcover.HardcoverOutbox
import com.calypsan.listenup.server.hardcover.HardcoverPushNudge
import com.calypsan.listenup.server.hardcover.HardcoverPushPayload
import com.calypsan.listenup.server.hardcover.HardcoverPushRecorder
import com.calypsan.listenup.server.hardcover.HardcoverTokenCipher
import com.calypsan.listenup.server.hardcover.HardcoverTokens
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.PublicProfileRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.FixedClock
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.activityRecorder
import com.calypsan.listenup.server.testing.seedTestBook
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A phone often drops its connection as a book ends. It then sends the same place again, which the server already
 * has, so everything a finish brings must come from the first time: the read, the feed, Hardcover and the streak.
 */
class DroppedFinishTest :
    FunSpec({
        test("a phone that drops off just after its finish is saved still gets the whole finish, once") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    f.connectHardcover()
                    f.finishSixOtherDays()
                    lateinit var call: Job
                    f.duringNextSave { call.cancel() }
                    call = launch(start = CoroutineStart.LAZY) { f.savePlace(finished = true) }
                    call.join()
                    call.isCancelled shouldBe true
                    // The phone never heard back, so it sends the same place again.
                    f.savePlace(finished = true)

                    // Softly, so a failure names each thing that was lost.
                    assertSoftly {
                        f.reads.finishesForUserBook(USER, BOOK) shouldBe [NOW_MS]
                        f.announced(ActivityType.FINISHED_BOOK).filter { it.bookId == BOOK }.map { it.occurredAt } shouldBe
                            [NOW_MS]
                        f.announced(ActivityType.STREAK_MILESTONE).map { it.milestoneValue } shouldBe [7]
                        f.queuedForHardcover(BOOK) shouldBe [HardcoverPushPayload.Finish(NOW_MS)]
                        f.userStats
                            .getForUser(USER)
                            .shouldNotBeNull()
                            .booksFinished shouldBe 7
                    }
                }
            }
        }

        test("a save given up on while waiting its turn stores nothing and holds nobody up") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    var gaveUp = false
                    f.duringNextSave {
                        val waiting =
                            CoroutineScope(Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
                                f.savePlace(finished = true, at = NOW_MS + 1)
                            }
                        waiting.cancelAndJoin()
                        gaveUp = true
                    }
                    f.savePlace(finished = false)

                    gaveUp shouldBe true
                    f.positions
                        .getPosition(USER, BOOK)
                        .shouldNotBeNull()
                        .lastPlayedAt shouldBe NOW_MS
                    f.savePlace(finished = true, at = NOW_MS + 2)
                    f.reads.finishesForUserBook(USER, BOOK) shouldBe [NOW_MS + 2]
                }
            }
        }

        test("a finish whose totals fail to add up still reaches the reads, the feed and Hardcover, once") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    f.connectHardcover()
                    f.failOnce { "COUNT(*)" in it && "book_reads" in it }
                    shouldThrow<IllegalStateException> { f.savePlace(finished = true) }
                    f.savePlace(finished = true)

                    f.shouldHaveOneFinish(at = NOW_MS)
                }
            }
        }

        test("a finish whose read could not be saved is completed when the phone sends it again") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    f.connectHardcover()
                    f.finishSixOtherDays()
                    f.failOnce { "INSERT INTO book_reads" in it }
                    shouldThrow<IllegalStateException> { f.savePlace(finished = true) }
                    f.reads.finishesForUserBook(USER, BOOK).shouldBeEmpty()
                    repeat(2) { f.savePlace(finished = true) }

                    f.shouldHaveOneFinish(at = NOW_MS)
                    f.announced(ActivityType.STREAK_MILESTONE).map { it.milestoneValue } shouldBe [7]
                }
            }
        }

        test("a finish whose read could not be saved is completed by the next place its phone saves") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    f.connectHardcover()
                    f.failOnce { "INSERT INTO book_reads" in it }
                    shouldThrow<IllegalStateException> { f.savePlace(finished = true) }
                    // Pausing right after the end saves a newer place, still finished when the book was.
                    f.savePlace(finished = true, at = NOW_MS + 5_000, finishedAt = NOW_MS)
                    f.shouldHaveOneFinish(at = NOW_MS)

                    f.savePlace(finished = true, at = NOW_MS + 5_000, finishedAt = NOW_MS)
                    f.shouldHaveOneFinish(at = NOW_MS)
                }
            }
        }

        test("a finish is recorded even when the listener can't be taken off the listening-now list") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    f.connectHardcover()
                    f.failOnce { "DELETE FROM active_sessions" in it }
                    f.savePlace(finished = true)

                    f.shouldHaveOneFinish(at = NOW_MS)
                }
            }
        }

        test("an import's recompute that lands as a finish is saved does not swallow it") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    f.connectHardcover()
                    f.giveLength(BOOK)
                    f.duringNextSave { f.recorder.record(StatsEvent.BulkRecompute(USER)) }
                    f.savePlace(finished = true)
                    f.recorder.record(StatsEvent.BulkRecompute(USER))

                    f.shouldHaveOneFinish(at = NOW_MS)
                }
            }
        }

        test("an old finish that never had a read stays quiet when a phone sends its place again") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    f.connectHardcover()
                    val longAgo = NOW_MS - 30 * DAY_MS
                    f.savePlace(finished = true, at = longAgo, into = f.placesOnly)
                    // A phone sends the stored place back unchanged when its reader dismisses a card, for one.
                    f.savePlace(finished = true, at = longAgo)

                    f.announced(ActivityType.FINISHED_BOOK).shouldBeEmpty()
                    f.queuedForHardcover(BOOK).shouldBeEmpty()
                }
            }
        }

        test("an old finish that never had a read stays quiet when its book is touched today") {
            val longAgo = NOW_MS - 300 * DAY_MS
            // Null as an import or an app older than 0.9.4 left it: with no finish day to go by, it is left alone.
            [longAgo, null].forEach { finishedAt ->
                withClue(finishedAt ?: "no finish day") {
                    withSqlDatabase {
                        val f = DroppedFinishFixture(this)
                        runTest {
                            f.connectHardcover()
                            f.savePlace(finished = true, at = longAgo, finishedAt = finishedAt, into = f.placesOnly)
                            // A pause or a speed change saves the place at today's time, and a lost reply sends it twice.
                            repeat(2) { f.savePlace(finished = true, finishedAt = finishedAt) }

                            f.reads.finishesForUserBook(USER, BOOK).shouldBeEmpty()
                            f.announced(ActivityType.FINISHED_BOOK).shouldBeEmpty()
                            f.queuedForHardcover(BOOK).shouldBeEmpty()
                        }
                    }
                }
            }
        }

        test("a place saved after the finish and sent twice is not a second finish") {
            withSqlDatabase {
                val f = DroppedFinishFixture(this)
                runTest {
                    f.connectHardcover()
                    f.savePlace(finished = true)
                    repeat(2) { f.savePlace(finished = true, at = NOW_MS + 5_000, finishedAt = NOW_MS) }

                    f.shouldHaveOneFinish(at = NOW_MS)
                }
            }
        }
    })

private const val USER = "u1"
private const val BOOK = "b0"
private const val NOW_MS = 1_779_451_200_000L // 2026-05-22 12:00 UTC
private const val DAY_MS = 86_400_000L

/** How long work inside a save gets to finish; work held back by a lock can never finish in it. */
private val INTERLEAVE_WAIT = 1.seconds

/** The live path of a saved place over one database, with the real stats recorder and the real Hardcover queue. */
private class DroppedFinishFixture(
    dbs: SqlTestDatabases,
) {
    private val driver = FailOnceDriver(dbs.driver)
    private val sql = ListenUpDatabase(driver)
    private val clock = FixedClock(Instant.fromEpochMilliseconds(NOW_MS))
    private val bus = ChangeBus()
    private val registry = SyncRegistry()
    private val activities = ActivityRepository(db = sql)
    private val connections =
        HardcoverConnectionStore(sql, HardcoverTokenCipher(HardcoverTokenCipher.deriveKey("secret")), clock)
    private val outbox = HardcoverOutbox(sql, clock)

    // Its own bus, so work run from inside a save's announcement never waits on that same announcement.
    private val positionBus = ChangeBus()
    val reads = BookReadsRepository(db = sql)
    val userStats = UserStatsRepository(db = sql, bus = bus, registry = registry, clock = clock)
    val recorder =
        StatsRecorder(
            sql = sql,
            userStatsRepo = userStats,
            bookReadsRepository = reads,
            publicProfileMaintainer =
                PublicProfileMaintainer(
                    sql = sql,
                    publicProfileRepo = PublicProfileRepository(db = sql, bus = bus, registry = registry),
                    clock = clock,
                ),
            activityRecorder = dbs.activityRecorder(bus = bus),
            statsBackfill = UserStatsBackfillService(sql = sql, userStatsRepo = userStats, clock = clock),
            clock = clock,
            hardcoverPush =
                HardcoverPushRecorder(
                    sql = sql,
                    connections = connections,
                    outbox = outbox,
                    links = HardcoverBookLinkStore(sql, clock),
                    exclusions = HardcoverExclusions(sql),
                    nudge = HardcoverPushNudge { },
                    clock = clock,
                ),
        )
    val positions =
        PlaybackPositionRepository(
            db = sql,
            bus = positionBus,
            registry = SyncRegistry(),
            clock = clock,
            statsRecorder = recorder,
            activeSessionRepo = ActiveSessionRepository(db = sql, bus = bus, clock = clock),
        )

    /** Saves places and nothing else, as an import that stopped half way or a much older server did. */
    val placesOnly = PlaybackPositionRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry(), clock = clock)

    init {
        sql.seedTestUser(USER)
        sql.seedTestLibraryAndFolder()
        for (n in 0..6) sql.seedTestBook("b$n")
    }

    suspend fun connectHardcover() =
        connections.save(USER, HardcoverMe(42, "reader"), HardcoverTokens("at", "rt", 604_800, HARDCOVER_SCOPES))

    /** One other book finished on each of the six days before today, so a finish today makes a seven-day streak. */
    suspend fun finishSixOtherDays() {
        for (n in 6 downTo 1) savePlace(finished = true, bookId = "b$n", at = NOW_MS - n * DAY_MS)
    }

    /** Saves a place as the app does: a finished one always carries the day the book was finished. */
    suspend fun savePlace(
        finished: Boolean,
        bookId: String = BOOK,
        at: Long = NOW_MS,
        finishedAt: Long? = at.takeIf { finished },
        into: PlaybackPositionRepository = positions,
    ) {
        val _ =
            into
                .recordPosition(
                    userId = USER,
                    bookId = bookId,
                    positionMs = 60_000L,
                    lastPlayedAt = at,
                    finished = finished,
                    playbackSpeed = 1f,
                    currentChapterId = null,
                    finishedAt = finishedAt,
                ).shouldSucceed()
    }

    /** Runs [work] between the next saved place's commit and anything that follows it. */
    suspend fun duringNextSave(work: suspend () -> Unit) {
        val seen = positionBus.subscribe().replayCache.size
        val _ =
            CoroutineScope(Dispatchers.Unconfined).launch {
                val _ = positionBus.subscribe().drop(seen).first()
                runBlocking { val _ = withTimeoutOrNull(INTERLEAVE_WAIT) { work() } }
            }
    }

    /** The next statement whose text matches [statement] throws, once. */
    fun failOnce(statement: (String) -> Boolean) {
        driver.failOn = statement
    }

    /** Gives [bookId] ten hours, so a replay with little listening since its last finish merges into that finish. */
    fun giveLength(bookId: String) {
        val _ = sql.booksQueries.updateTotalDuration(total_duration = 36_000_000L, id = bookId)
    }

    /** One read, one "finished" entry and one Hardcover finish for [BOOK], all dated [at]. */
    suspend fun shouldHaveOneFinish(at: Long) {
        val entries = announced(ActivityType.FINISHED_BOOK).filter { it.bookId == BOOK }.map { it.occurredAt }
        val finishes = reads.finishesForUserBook(USER, BOOK)
        val queued = queuedForHardcover(BOOK)
        assertSoftly {
            finishes shouldBe [at]
            entries shouldBe [at]
            queued shouldBe [HardcoverPushPayload.Finish(at)]
        }
    }

    suspend fun announced(type: String) = activities.page(before = null, limit = 100).filter { it.type == type }

    suspend fun queuedForHardcover(bookId: String) = outbox.pendingFor(USER).filter { it.bookId == bookId }.map { it.payload }
}

/** Fails the first statement [failOn] matches, as a database that is closing or full does. */
private class FailOnceDriver(
    private val delegate: SqlDriver,
) : SqlDriver by delegate {
    @Volatile
    var failOn: ((String) -> Boolean)? = null

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        failIfAsked(sql)
        return delegate.execute(identifier, sql, parameters, binders)
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        failIfAsked(sql)
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }

    private fun failIfAsked(sql: String) {
        if (failOn?.invoke(sql) != true) return
        failOn = null
        error("the database refused: $sql")
    }
}
