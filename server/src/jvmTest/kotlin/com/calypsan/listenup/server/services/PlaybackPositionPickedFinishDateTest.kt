package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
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
import com.calypsan.listenup.server.hardcover.unsentHardcoverHistory
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.PublicProfileRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.MutableClock
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.activityRecorder
import com.calypsan.listenup.server.testing.seedTestBook
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant

private const val USER = "u1"
private const val BOOK = "book-1"
private val EDMONTON = TimeZoneContext.System.get("America/Edmonton")

/** When the reader pressed "Mark as finished": Oct 3, noon, in Edmonton. */
private val PRESSED_AT = LocalDateTime(2026, 10, 3, 12, 0).toInstant(EDMONTON, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds()

/** The day they said they finished: Sep 30, as the client sends it — local midnight in their zone. */
private val SEP_30 = LocalDate(2026, 9, 30).atStartOfDayIn(EDMONTON).toEpochMilliseconds()

/** The day they said they started: Sep 1, sent the same way. */
private val SEP_1 = LocalDate(2026, 9, 1).atStartOfDayIn(EDMONTON).toEpochMilliseconds()

private const val PHONE = "Phone"
private const val TABLET = "Tablet"
private const val ONE_MINUTE_MS = 60_000L
private const val THREE_DAYS_MS = 3L * 24 * 60 * 60 * 1000

/**
 * The real position → stats → Hardcover chain, with a connected Hardcover account, so one finish can be
 * read back from every place it is dated: `book_reads`, the FINISHED_BOOK activity and the FINISH push.
 */
private class FinishRig(
    dbs: SqlTestDatabases,
) {
    val sql = dbs.sql
    val driver = dbs.driver
    val clock = MutableClock(Instant.fromEpochMilliseconds(PRESSED_AT))
    private val outbox = HardcoverOutbox(sql, clock)
    private val connections =
        HardcoverConnectionStore(sql, HardcoverTokenCipher(HardcoverTokenCipher.deriveKey("secret")), clock)
    private val activities = ActivityRepository(db = sql)
    val positions: PlaybackPositionRepository
    private val events: ListeningEventRepository

    init {
        sql.seedTestUser(USER)
        sql.seedTestLibraryAndFolder()
        sql.seedTestBook(BOOK)
        val bus = ChangeBus()
        val registry = SyncRegistry()
        val userStats = UserStatsRepository(db = sql, bus = bus, registry = registry)
        val recorder =
            StatsRecorder(
                sql = sql,
                userStatsRepo = userStats,
                bookReadsRepository = BookReadsRepository(db = sql, clock = clock),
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
        events = ListeningEventRepository(db = sql, bus = bus, registry = registry, clock = clock, statsRecorder = recorder)
        positions =
            PlaybackPositionRepository(
                db = sql,
                bus = bus,
                registry = registry,
                clock = clock,
                statsRecorder = recorder,
            )
    }

    suspend fun connectHardcover() =
        connections.save(USER, HardcoverMe(42, "reader"), HardcoverTokens("at", "rt", 604_800, HARDCOVER_SCOPES))

    suspend fun record(
        finished: Boolean,
        lastPlayedAt: Long,
        finishedAt: Long? = null,
        startedAt: Long? = null,
        undoneOn: String? = null,
    ) = positions.recordPositionDetailed(
        userId = USER,
        bookId = BOOK,
        positionMs = if (finished) 99_000L else 0L,
        lastPlayedAt = lastPlayedAt,
        finished = finished,
        playbackSpeed = 1.0f,
        currentChapterId = null,
        finishedAt = finishedAt,
        startedAt = startedAt,
        undo = undoneOn?.let(::RelistenUndo),
    )

    /** The listener hears [heardMs] of the book, ending now. */
    suspend fun listen(
        id: String,
        heardMs: Long,
        fromPositionMs: Long = 0L,
        on: String = PHONE,
    ) {
        val now = clock.now().toEpochMilliseconds()
        val _ =
            events.upsert(
                ListeningEventSyncPayload(
                    id = id,
                    bookId = BOOK,
                    startPositionMs = fromPositionMs,
                    endPositionMs = fromPositionMs + heardMs,
                    startedAt = now - heardMs,
                    endedAt = now,
                    playbackSpeed = 1.0f,
                    tz = "America/Edmonton",
                    deviceLabel = on,
                    revision = 0L,
                    updatedAt = 0L,
                    createdAt = 0L,
                    deletedAt = null,
                ),
                clientOpId = null,
                userId = USER,
            )
    }

    /** The book stands finished, last played at [PRESSED_AT], but nothing ever recorded the read. */
    fun finishedWithoutRead(finishedAt: Long?) =
        sql.playbackPositionsQueries.insert(
            id = "pos-1",
            user_id = USER,
            book_id = BOOK,
            position_ms = 99_000L,
            last_played_at = PRESSED_AT,
            finished = 1L,
            playback_speed = 1.0,
            volume_boost_db = 0.0,
            measured_gain_db = null,
            finished_at = finishedAt,
            has_custom_speed = 0L,
            has_custom_boost = 0L,
            current_chapter_id = null,
            revision = 1L,
            created_at = PRESSED_AT,
            updated_at = PRESSED_AT,
            deleted_at = null,
            client_op_id = null,
        )

    fun bookLasts(durationMs: Long) = sql.booksQueries.updateTotalDuration(total_duration = durationMs, id = BOOK)

    suspend fun activityCount(): Int = activities.page(before = null, limit = 50).size

    fun readsFinishedAt(): List<Long> = sql.bookReadsQueries.finishesForUserBook(USER, BOOK).executeAsList()

    suspend fun finishedActivitiesAt(): List<Long> =
        activities
            .page(before = null, limit = 50)
            .filter { it.type == ActivityType.FINISHED_BOOK }
            .map { it.occurredAt }

    /** The live "started" announcements, as (when, whether it says "again"). */
    suspend fun startedActivities(): List<Pair<Long, Boolean>> =
        activities
            .page(before = null, limit = 50)
            .filter { it.type == ActivityType.STARTED_BOOK }
            .map { it.occurredAt to it.isReread }

    /** Every announcement made that has been taken back since, as another member's device hears of it. */
    suspend fun withdrawnActivities(): Int =
        sql.activitiesQueries
            .countAll()
            .executeAsOne()
            .toInt() - activityCount()

    fun listenThroughStartedAt(): Long? =
        sql.listenThroughsQueries
            .selectCurrent(USER, BOOK)
            .executeAsOneOrNull()
            ?.started_at

    suspend fun queuedStarts(): Int = outbox.pendingFor(USER).count { it.payload is HardcoverPushPayload.Start }

    suspend fun queuedFinishes(): List<Long> =
        outbox
            .pendingFor(USER)
            .map { it.payload }
            .filterIsInstance<HardcoverPushPayload.Finish>()
            .map { it.finishedAt }

    suspend fun queuedFinishStarts(): List<Long?> =
        outbox
            .pendingFor(USER)
            .map { it.payload }
            .filterIsInstance<HardcoverPushPayload.Finish>()
            .map { it.startedAt }

    /** When each read history would send began, as Hardcover would be told on connecting after [at]. */
    suspend fun historyStartsBefore(at: Long): List<Long?> = sql.unsentHardcoverHistory(USER, at).map { it.startedAt }
}

private fun finishTest(block: suspend FinishRig.() -> Unit) = withSqlDatabase { runTest { FinishRig(this@withSqlDatabase).block() } }

/**
 * "Mark as finished" lets the reader say WHEN they finished. That day — not the moment they pressed
 * the button — is the finish: the read in `book_reads`, the FINISHED_BOOK activity, and the FINISH
 * Hardcover receives all carry it.
 */
class PlaybackPositionPickedFinishDateTest :
    FunSpec({

        test("a finish recorded with a picked day is dated that day everywhere it lands") {
            finishTest {
                connectHardcover()

                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30)

                readsFinishedAt() shouldBe [SEP_30]
                finishedActivitiesAt() shouldBe [SEP_30]
                queuedFinishes() shouldBe [SEP_30]
                positions.getPosition(USER, BOOK).shouldNotBeNull().finishedAt shouldBe SEP_30
            }
        }

        test("a picked day beyond the clock-skew tolerance is clamped, in the read and on the position") {
            finishTest {
                val ceiling = PRESSED_AT + SKEW_TOLERANCE_MS

                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = PRESSED_AT + THREE_DAYS_MS)

                readsFinishedAt() shouldBe [ceiling]
                finishedActivitiesAt() shouldBe [ceiling]
                positions.getPosition(USER, BOOK).shouldNotBeNull().finishedAt shouldBe ceiling
            }
        }

        test("a finish with no picked day is dated when it was played") {
            finishTest {
                record(finished = true, lastPlayedAt = PRESSED_AT - ONE_MINUTE_MS)

                readsFinishedAt() shouldBe [PRESSED_AT - ONE_MINUTE_MS]
                finishedActivitiesAt() shouldBe [PRESSED_AT - ONE_MINUTE_MS]
            }
        }

        test("a picked day that is not a real instant falls back to when it was played") {
            finishTest {
                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = 0L)

                readsFinishedAt() shouldBe [PRESSED_AT]
                finishedActivitiesAt() shouldBe [PRESSED_AT]
            }
        }

        test("an imported finish carrying its own day is dated that day everywhere it lands") {
            finishTest {
                connectHardcover()

                positions.recordAllForImport(
                    [
                        ImportPositionWrite(
                            userId = USER,
                            bookId = BOOK,
                            positionMs = 99_000L,
                            lastPlayedAt = PRESSED_AT,
                            finished = true,
                            playbackSpeed = 1.0f,
                            currentChapterId = null,
                            finishedAt = SEP_30,
                        ),
                    ],
                )

                readsFinishedAt() shouldBe [SEP_30]
                finishedActivitiesAt() shouldBe [SEP_30]
                queuedFinishes() shouldBe [SEP_30]
                positions.getPosition(USER, BOOK).shouldNotBeNull().finishedAt shouldBe SEP_30
            }
        }

        test("a stats rebuild that recovers a lost finish dates it by the position's finish day") {
            finishTest {
                // A finished position whose completion cascade never ran (a crash between the two).
                finishedWithoutRead(finishedAt = SEP_30)

                reconcileBookReadsFromPositions(sql, USER, nowMs = PRESSED_AT)

                readsFinishedAt() shouldBe [SEP_30]
            }
        }

        test("re-dating a finish with nothing listened since moves the same read back to the picked day") {
            finishTest {
                // A known length lets the coverage rule see that nothing was listened between the finishes.
                driver.execute(null, "UPDATE books SET total_duration = 36000000 WHERE id = '$BOOK'", 0)

                // Finished on the day it was pressed, then un-finished to correct the date…
                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = PRESSED_AT)
                clock.instant = Instant.fromEpochMilliseconds(PRESSED_AT + ONE_MINUTE_MS)
                record(finished = false, lastPlayedAt = PRESSED_AT + ONE_MINUTE_MS)

                // …and finished again, this time saying Sep 30.
                clock.instant = Instant.fromEpochMilliseconds(PRESSED_AT + 2 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT + 2 * ONE_MINUTE_MS, finishedAt = SEP_30)

                readsFinishedAt() shouldBe [SEP_30]
            }
        }

        // ── The day they STARTED ───────────────────────────────────────────────────────────────────
        // The same form lets the reader say when they started. That day dates the read's start on
        // Hardcover — whether the push is live (the FINISH) or sent later as history.

        test("a picked start rides the FINISH Hardcover receives") {
            finishTest {
                connectHardcover()

                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30, startedAt = SEP_1)

                queuedFinishes() shouldBe [SEP_30]
                queuedFinishStarts() shouldBe [SEP_1]
            }
        }

        test("a picked start after the finish is ignored") {
            finishTest {
                connectHardcover()

                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_1, startedAt = SEP_30)

                queuedFinishes() shouldBe [SEP_1]
                queuedFinishStarts() shouldBe [null]
            }
        }

        test("a picked start in the future is ignored") {
            finishTest {
                connectHardcover()

                record(finished = true, lastPlayedAt = PRESSED_AT, startedAt = PRESSED_AT + THREE_DAYS_MS)

                queuedFinishStarts() shouldBe [null]
            }
        }

        test("a picked start that is not a real instant is ignored") {
            finishTest {
                connectHardcover()

                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30, startedAt = 0L)

                queuedFinishStarts() shouldBe [null]
            }
        }

        test("a finish with no picked start carries none, as before") {
            finishTest {
                connectHardcover()

                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30)

                queuedFinishStarts() shouldBe [null]
            }
        }

        test("a picked start on a book finished before connecting is the start history sends") {
            finishTest {
                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30, startedAt = SEP_1)

                historyStartsBefore(PRESSED_AT + ONE_MINUTE_MS) shouldBe [SEP_1]
            }
        }

        test("history still has no start for a read finished with none picked and nothing listened") {
            finishTest {
                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30)

                historyStartsBefore(PRESSED_AT + ONE_MINUTE_MS) shouldBe [null]
            }
        }

        // Undoing a jump into a finished book: the jump opened a re-listen, and the undo sends the old finish back.
        suspend fun FinishRig.jumpInAndUndo(finishedAt: Long) {
            record(finished = false, lastPlayedAt = PRESSED_AT + ONE_MINUTE_MS)
            record(finished = true, lastPlayedAt = PRESSED_AT + 2 * ONE_MINUTE_MS, finishedAt = finishedAt, undoneOn = PHONE)
        }

        test("putting a finish back after a jump into the book is the same read, and tells no one") {
            finishTest {
                connectHardcover()
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val before = [activityCount(), queuedFinishes().size]

                jumpInAndUndo(finishedAt = PRESSED_AT)

                readsFinishedAt() shouldBe [PRESSED_AT]
                [activityCount(), queuedFinishes().size] shouldBe before
                positions.getPosition(USER, BOOK).shouldNotBeNull().run { [finished, finishedAt] } shouldBe [true, PRESSED_AT]
            }
        }

        test("putting back a finish dated before most of the listening is still the same read") {
            finishTest {
                connectHardcover()
                bookLasts(10 * ONE_MINUTE_MS)
                listen("the whole book, on the day it was marked", heardMs = 10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30)
                val before = [activityCount(), queuedFinishes().size]

                jumpInAndUndo(finishedAt = SEP_30)

                readsFinishedAt() shouldBe [SEP_30]
                [activityCount(), queuedFinishes().size] shouldBe before
            }
        }

        test("putting back a finish older than the newest read is still the same read, and tells no one") {
            finishTest {
                connectHardcover()
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT - 30 * ONE_MINUTE_MS)
                listen("the whole book again", heardMs = 10 * ONE_MINUTE_MS)
                record(finished = false, lastPlayedAt = PRESSED_AT - 10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30)
                val reads = [PRESSED_AT - 30 * ONE_MINUTE_MS, SEP_30]
                readsFinishedAt() shouldBe reads
                val before = [activityCount(), queuedFinishes().size]

                jumpInAndUndo(finishedAt = SEP_30)

                readsFinishedAt() shouldBe reads
                [activityCount(), queuedFinishes().size] shouldBe before
            }
        }

        test("putting back a finish that never had a read gives it one, and tells no one") {
            // Dated, and from before finishes kept a day of their own: a client then sends the last day it was played.
            [SEP_30, null].forEach { storedDay ->
                finishTest {
                    connectHardcover()
                    finishedWithoutRead(finishedAt = storedDay)
                    val finishedAt = storedDay ?: PRESSED_AT

                    jumpInAndUndo(finishedAt)
                    // The same undo sent again, as after a dropped connection.
                    record(finished = true, lastPlayedAt = PRESSED_AT + 2 * ONE_MINUTE_MS, finishedAt = finishedAt, undoneOn = PHONE)

                    readsFinishedAt() shouldBe [finishedAt]
                    finishedActivitiesAt() shouldBe []
                    queuedFinishes() shouldBe []
                }
            }
        }

        test("listening again to a finished book that never had a read is a new read, and announced") {
            finishTest {
                connectHardcover()
                bookLasts(10 * ONE_MINUTE_MS)
                finishedWithoutRead(finishedAt = SEP_30)
                record(finished = false, lastPlayedAt = PRESSED_AT + ONE_MINUTE_MS)
                clock.instant = Instant.fromEpochMilliseconds(PRESSED_AT + 20 * ONE_MINUTE_MS)
                listen("the whole book again", heardMs = 10 * ONE_MINUTE_MS)
                val finishedAgainAt = PRESSED_AT + 20 * ONE_MINUTE_MS

                record(finished = true, lastPlayedAt = finishedAgainAt)

                readsFinishedAt() shouldBe [finishedAgainAt, SEP_30]
                finishedActivitiesAt() shouldBe [finishedAgainAt]
                queuedFinishes() shouldBe [finishedAgainAt]
            }
        }

        test("putting a finish back is the same read when the book's length is not known") {
            finishTest {
                bookLasts(0L)
                record(finished = true, lastPlayedAt = PRESSED_AT)

                jumpInAndUndo(finishedAt = PRESSED_AT)

                readsFinishedAt() shouldBe [PRESSED_AT]
            }
        }

        // ── A jump into a finished book that is listened to for a while, then undone ──────────────────

        /** Jumps into the finished book and listens there for [heardMs]; answers when the jump was. */
        suspend fun FinishRig.jumpInAndListen(heardMs: Long): Long {
            val jumpedAt = PRESSED_AT + ONE_MINUTE_MS
            clock.instant = Instant.fromEpochMilliseconds(jumpedAt)
            record(finished = false, lastPlayedAt = jumpedAt)
            clock.instant = Instant.fromEpochMilliseconds(jumpedAt + heardMs)
            listen("after the jump", heardMs)
            return jumpedAt
        }

        test("undoing a jump into a finished book takes back the start it announced, and all that came of it") {
            finishTest {
                connectHardcover()
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val jumpedAt = jumpInAndListen(76_000L)
                startedActivities() shouldBe [jumpedAt to true]
                queuedStarts() shouldBe 1

                record(finished = true, lastPlayedAt = jumpedAt + 76_001L, finishedAt = PRESSED_AT, undoneOn = PHONE)

                startedActivities() shouldBe []
                withdrawnActivities() shouldBe 1
                listenThroughStartedAt() shouldBe null
                queuedStarts() shouldBe 0
                finishedActivitiesAt() shouldBe [PRESSED_AT]
                readsFinishedAt() shouldBe [PRESSED_AT]
            }
        }

        test("listening that arrives after the undo announces no start either") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val jumpedAt = jumpInAndListen(30_000L)
                record(finished = true, lastPlayedAt = jumpedAt + 80_000L, finishedAt = PRESSED_AT, undoneOn = PHONE)
                clock.instant = Instant.fromEpochMilliseconds(jumpedAt + 90_000L)

                listen("the rest of it, sent late", heardMs = 50_000L)

                startedActivities() shouldBe []
            }
        }

        test("starting a finished book again without an undo stays announced, also once it is finished again") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val startedAt = jumpInAndListen(9 * ONE_MINUTE_MS)
                startedActivities() shouldBe [startedAt to true]

                record(finished = true, lastPlayedAt = startedAt + 9 * ONE_MINUTE_MS)

                startedActivities() shouldBe [startedAt to true]
                readsFinishedAt() shouldBe [startedAt + 9 * ONE_MINUTE_MS, PRESSED_AT]
            }
        }

        // A device that slept through the re-listen still holds the old finish day, and sends it with the new finish.
        test("a book really listened to again is a new read, dated today, though its finish is sent with the old day") {
            finishTest {
                connectHardcover()
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val startedAt = jumpInAndListen(9 * ONE_MINUTE_MS)
                val finishedAgainAt = startedAt + 9 * ONE_MINUTE_MS

                record(finished = true, lastPlayedAt = finishedAgainAt, finishedAt = PRESSED_AT)

                readsFinishedAt() shouldBe [finishedAgainAt, PRESSED_AT]
                startedActivities() shouldBe [startedAt to true]
                withdrawnActivities() shouldBe 0
                finishedActivitiesAt() shouldBe [finishedAgainAt, PRESSED_AT]
                queuedStarts() shouldBe 1
                queuedFinishes() shouldBe [PRESSED_AT, finishedAgainAt]
                positions.getPosition(USER, BOOK).shouldNotBeNull().finishedAt shouldBe finishedAgainAt
            }
        }

        test("the new finish keeps its day when the device that sent the old one saves the book again") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val finishedAgainAt = jumpInAndListen(9 * ONE_MINUTE_MS) + 9 * ONE_MINUTE_MS
                record(finished = true, lastPlayedAt = finishedAgainAt, finishedAt = PRESSED_AT)

                record(finished = true, lastPlayedAt = finishedAgainAt + ONE_MINUTE_MS, finishedAt = PRESSED_AT)

                positions.getPosition(USER, BOOK).shouldNotBeNull().finishedAt shouldBe finishedAgainAt
                readsFinishedAt() shouldBe [finishedAgainAt, PRESSED_AT]
            }
        }

        test("several jumps, each listened to for almost a minute, are still undone") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                var now = jumpInAndListen(59_000L) + 59_000L
                repeat(4) { jump ->
                    now += 59_000L
                    clock.instant = Instant.fromEpochMilliseconds(now)
                    listen("after jump ${jump + 2}", heardMs = 59_000L, fromPositionMs = jump * ONE_MINUTE_MS)
                }

                record(finished = true, lastPlayedAt = now + 1, finishedAt = PRESSED_AT, undoneOn = PHONE)

                readsFinishedAt() shouldBe [PRESSED_AT]
                startedActivities() shouldBe []
            }
        }

        test("an undo in a book shorter than what was heard of it is still an undo") {
            finishTest {
                bookLasts(ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val jumpedAt = jumpInAndListen(76_000L)

                record(finished = true, lastPlayedAt = jumpedAt + 76_001L, finishedAt = PRESSED_AT, undoneOn = PHONE)

                readsFinishedAt() shouldBe [PRESSED_AT]
                startedActivities() shouldBe []
            }
        }

        test("an undo sent twice, as it was or with a newer stamp, changes nothing more") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val jumpedAt = jumpInAndListen(76_000L)

                [76_001L, 76_001L, 77_000L].forEach { afterJump ->
                    record(finished = true, lastPlayedAt = jumpedAt + afterJump, finishedAt = PRESSED_AT, undoneOn = PHONE)
                }

                readsFinishedAt() shouldBe [PRESSED_AT]
                withdrawnActivities() shouldBe 1
                finishedActivitiesAt() shouldBe [PRESSED_AT]
            }
        }

        test("an undo that arrives after newer listening on another device loses to it") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val jumpedAt = jumpInAndListen(76_000L)
                record(finished = false, lastPlayedAt = jumpedAt + 80_000L)

                record(finished = true, lastPlayedAt = jumpedAt + 77_000L, finishedAt = PRESSED_AT, undoneOn = PHONE)

                positions.getPosition(USER, BOOK).shouldNotBeNull().finished shouldBe false
                startedActivities() shouldBe [jumpedAt to true]
            }
        }

        test("an undo takes back the start unless another device has really listened since") {
            [ONE_MINUTE_MS to 1, ONE_MINUTE_MS - 1 to 0].forEach { [heardOnTablet, startsLeft] ->
                finishTest {
                    connectHardcover()
                    bookLasts(10 * ONE_MINUTE_MS)
                    record(finished = true, lastPlayedAt = PRESSED_AT)
                    val tabletFrom = jumpInAndListen(76_000L) + 76_000L
                    clock.instant = Instant.fromEpochMilliseconds(tabletFrom + heardOnTablet)
                    listen("on the tablet", heardOnTablet, on = TABLET)

                    record(finished = true, lastPlayedAt = tabletFrom + 61_000L, finishedAt = PRESSED_AT, undoneOn = PHONE)

                    startedActivities().size shouldBe startsLeft
                    queuedStarts() shouldBe startsLeft
                    readsFinishedAt() shouldBe [PRESSED_AT]
                }
            }
        }

        test("marking a book finished again on the day picked before keeps that day") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                listen("the whole book, on the day it was marked", heardMs = 10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT, finishedAt = SEP_30)
                record(finished = false, lastPlayedAt = PRESSED_AT + ONE_MINUTE_MS)

                record(finished = true, lastPlayedAt = PRESSED_AT + 2 * ONE_MINUTE_MS, finishedAt = SEP_30, startedAt = SEP_1)

                readsFinishedAt() shouldBe [SEP_30]
                positions.getPosition(USER, BOOK).shouldNotBeNull().finishedAt shouldBe SEP_30
            }
        }

        // Not how it should be: the re-listen was real, but nothing proved it when its finish came.
        test("today, a re-listen whose listening arrives after its finish is merged into the old read") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                record(finished = false, lastPlayedAt = PRESSED_AT + ONE_MINUTE_MS)
                val finishedAgainAt = PRESSED_AT + 11 * ONE_MINUTE_MS
                clock.instant = Instant.fromEpochMilliseconds(finishedAgainAt)
                record(finished = true, lastPlayedAt = finishedAgainAt)

                listen("the whole book again, sent late", heardMs = 10 * ONE_MINUTE_MS)

                readsFinishedAt() shouldBe [finishedAgainAt]
                finishedActivitiesAt() shouldBe [PRESSED_AT]
            }
        }

        test("a jump near the end that runs to the end again is the same read, whichever day is sent with it") {
            [PRESSED_AT, null].forEach { sentDay ->
                finishTest {
                    connectHardcover()
                    bookLasts(10 * ONE_MINUTE_MS)
                    record(finished = true, lastPlayedAt = PRESSED_AT)
                    val jumpedAt = jumpInAndListen(2 * ONE_MINUTE_MS)
                    val finishedAgainAt = jumpedAt + 2 * ONE_MINUTE_MS

                    record(finished = true, lastPlayedAt = finishedAgainAt, finishedAt = sentDay)

                    startedActivities() shouldBe [jumpedAt to true]
                    readsFinishedAt() shouldBe [sentDay ?: finishedAgainAt]
                    finishedActivitiesAt() shouldBe [PRESSED_AT]
                    queuedFinishes() shouldBe [PRESSED_AT]
                }
            }
        }

        test("a real start after an undone one is announced") {
            finishTest {
                bookLasts(10 * ONE_MINUTE_MS)
                record(finished = true, lastPlayedAt = PRESSED_AT)
                val jumpedAt = jumpInAndListen(76_000L)
                record(finished = true, lastPlayedAt = jumpedAt + 76_001L, finishedAt = PRESSED_AT, undoneOn = PHONE)
                val startedAt = jumpedAt + 10 * ONE_MINUTE_MS
                clock.instant = Instant.fromEpochMilliseconds(startedAt)
                record(finished = false, lastPlayedAt = startedAt)
                clock.instant = Instant.fromEpochMilliseconds(startedAt + 2 * ONE_MINUTE_MS)

                listen("again, and meant", heardMs = 2 * ONE_MINUTE_MS)

                startedActivities() shouldBe [startedAt to true]
            }
        }
    })
