package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.activity.ActivityType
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
import io.kotest.core.spec.style.FunSpec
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
    })

private const val USER = "u1"
private const val BOOK = "b0"
private const val NOW_MS = 1_779_451_200_000L // 2026-05-22 12:00 UTC
private const val DAY_MS = 86_400_000L

/** How long work inside a save gets to finish; work held back by a lock can never finish in it. */
private val INTERLEAVE_WAIT = 1.seconds

/** The live path of a saved place over one database, with the real stats recorder and the real Hardcover queue. */
private class DroppedFinishFixture(
    private val dbs: SqlTestDatabases,
) {
    private val sql = dbs.sql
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
    val positions =
        PlaybackPositionRepository(
            db = sql,
            bus = positionBus,
            registry = SyncRegistry(),
            clock = clock,
            statsRecorder =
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
                ),
        )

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

    suspend fun savePlace(
        finished: Boolean,
        bookId: String = BOOK,
        at: Long = NOW_MS,
    ) {
        val _ =
            positions
                .recordPosition(
                    userId = USER,
                    bookId = bookId,
                    positionMs = 60_000L,
                    lastPlayedAt = at,
                    finished = finished,
                    playbackSpeed = 1f,
                    currentChapterId = null,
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

    suspend fun announced(type: String) = activities.page(before = null, limit = 100).filter { it.type == type }

    suspend fun queuedForHardcover(bookId: String) = outbox.pendingFor(USER).filter { it.bookId == bookId }.map { it.payload }
}
