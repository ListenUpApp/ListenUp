package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.api.dto.activity.ListenSpan
import com.calypsan.listenup.api.dto.activity.RealListen
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.api.sync.UserStatsSyncPayload
import com.calypsan.listenup.domain.stats.countedOnce
import com.calypsan.listenup.domain.stats.secondsSince
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.SelectAwaitingRealStart
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.hardcover.HardcoverPushHook
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.util.KeyedMutex
import com.calypsan.listenup.server.util.runCatchingCancellable
import kotlin.time.Clock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

private val log = loggerFor<StatsRecorder>()

/**
 * The single server-side write choke-point for every stats-affecting trigger. [record] runs ONE
 * fixed ordering per [StatsEvent]: durable source rows (`listening_events` / `book_reads`) →
 * `user_stats` → the `public_profiles` projection (always LAST) → activity emission. A finish alone is
 * announced before the totals: see [recordBookCompleted]. Because
 * [PublicProfileMaintainer.refresh] always runs after the source rows for the same event, the
 * "all-time works, windowed fails" undercount class is impossible by construction.
 *
 * Approach B: sequential, de-nested, idempotent `suspendTransaction` steps — not one atomic
 * transaction. SQLDelight's `transactionWithResult` lambda is non-suspend, so a suspend hook call
 * cannot nest inside it (the same constraint [PlaybackPositionRepository] and
 * [ListeningEventRepository] already document). [PublicProfileMaintainer.refresh] is an idempotent
 * full re-derive, so a crash mid-cascade self-heals on the next trigger.
 *
 * During a bulk import, callers write source rows through this SAME recorder under the
 * [StatsCascadeDeferred] coroutine-context marker, which suppresses the per-row `user_stats` upsert
 * and [PublicProfileMaintainer.refresh] — the importer ends with one [StatsEvent.BulkRecompute] per
 * affected user instead.
 *
 * Every step that changes what a sitting is built from — a span closing, a start or finish announced —
 * ends by asking [sittings] to rebuild that book's sittings, last, so the rebuild sees the announcement.
 * Under [StatsCascadeDeferred] the per-row rebuild is skipped too, and [StatsEvent.BulkRecompute] rebuilds
 * the user's sittings once.
 *
 * `UserStatsRepository.upsert` and `BookReadsRepository.recordRead` are restricted to this class
 * (plus [UserStatsBackfillService], which this class calls for [StatsEvent.BulkRecompute])
 * by [com.calypsan.listenup.server.konsist.StatsRecorderIsSoleStatsWriterRule].
 */
class StatsRecorder(
    private val sql: ListenUpDatabase,
    private val userStatsRepo: UserStatsRepository,
    private val bookReadsRepository: BookReadsRepository,
    private val publicProfileMaintainer: PublicProfileMaintainer,
    private val activityRecorder: ActivityRecorder,
    private val statsBackfill: UserStatsBackfillService,
    private val clock: Clock = Clock.System,
    private val hardcoverPush: HardcoverPushHook = HardcoverPushHook.None,
    private val sittings: SittingsHook = SittingsHook.None,
) : StaleStatsHealer {
    /**
     * Serializes every stats write per user id: without this, two concurrent cascades for the same user
     * (two devices closing sessions, or a retried outbox op racing a live one) could both read the
     * same base `user_stats` row and both emit the same milestone crossing, and a [healStaleStats] could
     * write an answer it worked out before the latest listen. See the class KDoc for
     * the read-base → re-derive → upsert → emit sequence this protects.
     */
    private val userLock = KeyedMutex()

    /** Routes [event] through its fixed ordering. See the class KDoc for the contract. */
    suspend fun record(event: StatsEvent) {
        userLock.withLock(event.userId) { recordLocked(event) }
    }

    /**
     * Saves something through [commit] and records the event it returns, with no other stats write for [userId] in
     * between.
     *
     * Nothing else may count the new row before its own cascade does. A [healStaleStats] landing between the two
     * would take a span into the stored total, and the milestone it crossed would then look already passed. A
     * [StatsEvent.BulkRecompute] landing there would give a finished place its read, and the finish would then look
     * like a replay of it and never be announced. [commit] returns its result and the event to record, or `null`
     * when there is nothing new. It must not call back into this recorder: the lock is not reentrant.
     *
     * Once the lock is held, a caller who goes away can't stop it half way. A phone often drops its connection just
     * as a listen closes, and its retry finds the span already saved, so a count cut off there would never be made
     * up. It is local database work and nothing else, so it is short. A caller who goes away while waiting for the
     * lock has saved nothing yet, and simply leaves.
     */
    suspend fun <T> commitAndRecord(
        userId: String,
        commit: suspend () -> Pair<T, StatsEvent?>,
    ): T =
        userLock.withLock(userId) {
            withContext(NonCancellable) {
                val [result, event] = commit()
                if (event != null) recordLocked(event)
                result
            }
        }

    private suspend fun recordLocked(event: StatsEvent) {
        when (event) {
            is StatsEvent.BookCompleted -> recordBookCompleted(event)
            is StatsEvent.BookRestarted -> recordBookRestarted(event)
            is StatsEvent.ListeningSessionClosed -> recordListeningSessionClosed(event)
            is StatsEvent.BulkRecompute -> recordBulkRecompute(event)
            is StatsEvent.HomeZoneChanged -> recordHomeZoneChanged(event)
        }
    }

    /**
     * Re-derives [userId]'s stats as of now, with the same [deriveUserStats] the cascade uses, and writes the
     * row only if it differs. Then refreshes the projection if *its* row moved — its windowed books and streak
     * columns roll over at midnight even when `user_stats` doesn't.
     *
     * Every derived field is compared, not only the ones the clock moves, so a row written under an older
     * counting rule (time on two devices at once used to count twice) is corrected too.
     *
     * Announces no milestone. Live listening is always counted by its own cascade ([commitAndRecord]), so a total
     * found too low here is history that arrived another way: an import whose recompute has yet to run or never
     * did, or a listen whose cascade a crash cut off. Those can't be told apart, and an old milestone announced
     * as news is worse than a missed one.
     */
    override suspend fun healStaleStats(userId: String): Boolean =
        userLock.withLock(userId) {
            val existing = userStatsRepo.getForUser(userId) ?: return@withLock false
            val tz = sql.homeTimeZone(userId)
            val derived =
                deriveUserStats(sql = sql, userId = userId, nowMs = clock.now().toEpochMilliseconds(), tz = tz)
            val drifted = derived != existing.copy(revision = 0L, updatedAt = 0L, createdAt = 0L)
            if (drifted) {
                val _ = userStatsRepo.upsert(derived, clientOpId = null, userId = userId)
            }
            val projectionHealed = publicProfileMaintainer.refreshIfChanged(userId, tz)
            drifted || projectionHealed
        }

    /**
     * `book_reads` (via the coverage rule — append a new read or merge a below-threshold replay) →
     * the `FINISHED_BOOK` activity, dated [StatsEvent.BookCompleted.occurredAt] and raised only when the
     * finish appended a new read — a merged replay is the same read, already announced → the Hardcover push →
     * re-derived `user_stats` (booksFinished counted from `book_reads`) → `public_profiles.refresh()` →
     * streak milestones. The re-derive and the
     * projection refresh are skipped under [StatsCascadeDeferred] — a bulk import writes the source row
     * per row but defers the recompute to one terminal [StatsEvent.BulkRecompute].
     */
    private suspend fun recordBookCompleted(event: StatsEvent.BookCompleted) {
        val finishedAtMs = event.occurredAt.toEpochMilliseconds()
        val startedAtMs = event.startedAt?.toEpochMilliseconds()
        event.undo?.let { withdrawUndoneRelisten(event, it) }
        // The coverage rule decides append-vs-merge on `book_reads`; the re-derive then reads the new
        // count. booksFinished is a pure function of `book_reads`, so a merge leaves it unchanged.
        val appended =
            bookReadsRepository.recordCompletion(
                userId = event.userId,
                bookId = event.bookId,
                finishedAtMs = finishedAtMs,
                startedAtMs = startedAtMs,
            )
        // Announced once per read, like the Hardcover push: a merged replay is the read already announced. Both come
        // before the totals, which any later event works out again: a retry finds the read and adds nothing to it.
        if (appended) {
            activityRecorder.record(
                userId = event.userId,
                type = ActivityType.FINISHED_BOOK,
                bookId = event.bookId,
                occurredAt = finishedAtMs,
            )
        }
        closeAwaitingListenThrough(event.userId, event.bookId, finishedAtMs)
        // Only a genuinely new read reaches Hardcover: a merged replay is the same read, already pushed.
        if (appended) {
            pushToHardcover(
                event.userId,
                "finish",
            ) {
                onReadAppended(
                    userId = event.userId,
                    bookId = event.bookId,
                    finishedAt = finishedAtMs,
                    startedAt = startedAtMs,
                )
            }
        }
        if (currentCoroutineContext()[StatsCascadeDeferred.Key] == null) {
            val tz = sql.homeTimeZone(event.userId)
            val base = userStatsRepo.getForUser(event.userId) ?: emptyStatsFor(event.userId)
            val derived =
                deriveUserStats(sql = sql, userId = event.userId, nowMs = clock.now().toEpochMilliseconds(), tz = tz)
            val _ = userStatsRepo.upsert(derived, clientOpId = null, userId = event.userId)
            publicProfileMaintainer.refresh(event.userId, tz)
            // A finish can make today a streak day, but adds no listening time, so it can earn no hours.
            emitStreakMilestones(
                userId = event.userId,
                base = base,
                derived = derived,
                earnedOn = localDayOf(finishedAtMs, tz),
                tz = tz,
            )
        }
        reconcileSittings(event.userId, event.bookId)
    }

    /**
     * Begins a new listen-through — the first position on a book, or a finished book reopened. No
     * source row beyond the listen-through marker, and no `user_stats`/projection impact (a start
     * moves no windowed stat). The `STARTED_BOOK` activity is NOT raised here: an eight-second tap is
     * not news. [announceRealStartIfCrossed] raises it once the listen-through holds a real listen —
     * checked here too, because an import can write a book's sessions before its restart.
     *
     * Best-effort ([runCatchingCancellable]): this bookkeeping is server-internal and must never fail
     * the position/session write that triggered it — a book id whose `books` row has since vanished
     * (the `listen_throughs` FK) would otherwise abort an already-committed RPC call, and inside
     * [PlaybackPositionRepository.recordAllForImport]'s per-row hook loop, would abort every row after
     * it. A failure here costs one listen-through's bookkeeping, never the caller.
     */
    private suspend fun recordBookRestarted(event: StatsEvent.BookRestarted) {
        runCatchingCancellable {
            val startedAtMs = event.occurredAt.toEpochMilliseconds()
            val rereadFlag = if (event.isReread) 1L else 0L
            suspendTransaction(sql) {
                // Seeds the row on a genuine first restart (a no-op if one already exists), then
                // resets an existing row only when this restart is genuinely new (see ListenThroughs.sq).
                val _ =
                    sql.listenThroughsQueries.beginListenThrough(
                        user_id = event.userId,
                        book_id = event.bookId,
                        started_at = startedAtMs,
                        is_reread = rereadFlag,
                    )
                val _ =
                    sql.listenThroughsQueries.resetListenThroughIfChanged(
                        started_at = startedAtMs,
                        is_reread = rereadFlag,
                        user_id = event.userId,
                        book_id = event.bookId,
                    )
            }
            if (announceRealStartIfCrossed(event.userId, event.bookId)) reconcileSittings(event.userId, event.bookId)
        }.onFailure {
            log.warn(it) { "listen-through bookkeeping failed on restart user=${event.userId} book=${event.bookId}" }
        }
    }

    /**
     * Full `user_stats` rebuild from raw rows, then a `public_profiles` refresh — the terminal step
     * a bulk import or admin backfill calls once per affected user, never once per row.
     */
    private suspend fun recordBulkRecompute(event: StatsEvent.BulkRecompute) {
        statsBackfill.backfillFor(event.userId)
        publicProfileMaintainer.refresh(event.userId)
        runCatchingCancellable { sittings.reconcileUser(event.userId) }
            .onFailure { log.warn(it) { "sittings rebuild failed on bulk recompute user=${event.userId}" } }
    }

    /**
     * Re-derive `user_stats` in the new home zone via [deriveUserStats] → `public_profiles.refresh()`, and
     * nothing else: the zone moves only day-counted values, so book reads, sittings and milestones stay put.
     */
    private suspend fun recordHomeZoneChanged(event: StatsEvent.HomeZoneChanged) {
        val tz = sql.homeTimeZone(event.userId)
        val derived =
            deriveUserStats(sql = sql, userId = event.userId, nowMs = clock.now().toEpochMilliseconds(), tz = tz)
        val _ = userStatsRepo.upsert(derived, clientOpId = null, userId = event.userId)
        publicProfileMaintainer.refresh(event.userId, tz)
    }

    /**
     * Re-derive `user_stats` from the primitives via [deriveUserStats] → `public_profiles.refresh()` →
     * milestone activity → the `LISTENING_SESSION` activity. The event row is already committed by the
     * caller, so the re-derive reflects it. Because every field is recomputed from all committed events
     * (not incremented), the path is crash-healing and order-independent by construction — no
     * late-arrival guard is needed. The re-derive, refresh, and milestone activity are skipped under
     * [StatsCascadeDeferred] (a bulk import defers them to one terminal [StatsEvent.BulkRecompute]); the
     * `LISTENING_SESSION` row still fires, historically dated.
     */
    private suspend fun recordListeningSessionClosed(event: StatsEvent.ListeningSessionClosed) {
        val userId = event.userId
        val span = event.span
        if (currentCoroutineContext()[StatsCascadeDeferred.Key] == null) {
            val tz = sql.homeTimeZone(userId)
            val base = userStatsRepo.getForUser(userId) ?: emptyStatsFor(userId)
            val history = listenSpansOf(sql, userId)
            val derived =
                deriveUserStats(
                    sql = sql,
                    userId = userId,
                    nowMs = clock.now().toEpochMilliseconds(),
                    tz = tz,
                    spans = history,
                )
            val _ = userStatsRepo.upsert(derived, clientOpId = null, userId = userId)
            publicProfileMaintainer.refresh(userId, tz)
            emitStreakMilestones(
                userId = userId,
                base = base,
                derived = derived,
                earnedOn = localDayOf(span.endedAt, tz),
                tz = tz,
            )
            emitHoursMilestones(userId = userId, span = span, history = history, derived = derived)
        }
        activityRecorder.record(
            userId = userId,
            type = ActivityType.LISTENING_SESSION,
            bookId = span.bookId,
            durationMs = span.endedAt - span.startedAt,
            occurredAt = span.endedAt,
        )
        // Best-effort — see recordBookRestarted's KDoc: this must never fail an already-committed
        // listening-event write.
        runCatchingCancellable { announceRealStartIfCrossed(userId, span.bookId) }
            .onFailure { failure ->
                log.warn(
                    failure,
                ) { "listen-through bookkeeping failed on session-close user=$userId book=${span.bookId}" }
            }
        // After the real-start check, so a session that crosses the line queues START before its PROGRESS.
        pushToHardcover(userId, "progress") { onSessionClosed(userId, span.bookId, span.endPositionMs) }
        // Last, so the rebuilt sitting carries a start the check above just announced.
        reconcileSittings(userId, span.bookId)
    }

    /**
     * Rebuilds [userId]'s sittings of [bookId] from the evidence just committed. Skipped under
     * [StatsCascadeDeferred] — a bulk import rebuilds each user's sittings once, at its
     * [StatsEvent.BulkRecompute]. Best-effort: the sittings are a projection that the next rebuild (or the
     * boot backfill) heals, so a failure here must never fail the write that triggered it.
     */
    private suspend fun reconcileSittings(
        userId: String,
        bookId: String,
    ) {
        if (currentCoroutineContext()[StatsCascadeDeferred.Key] != null) return
        runCatchingCancellable { sittings.reconcile(userId, bookId) }
            .onFailure { log.warn(it) { "sittings rebuild failed user=$userId book=$bookId" } }
    }

    /**
     * Raises `STARTED_BOOK` the first time the user's current listen-through of [bookId] holds a real
     * listen ([RealListen.THRESHOLD_MS] of listening since it began, two devices at once counted once), dated at the
     * listen-through's start — when they actually started, not when the minute ran out.
     *
     * Announces at most once per listen-through: `markRealStarted` only updates a row still awaiting
     * its real start, and the announcement fires only when it changed one. A book with no
     * listen-through row (already in progress before listen-throughs existed) never announces again.
     * Returns whether it announced.
     */
    private suspend fun announceRealStartIfCrossed(
        userId: String,
        bookId: String,
    ): Boolean {
        val crossed =
            suspendTransaction<SelectAwaitingRealStart?>(sql) { claimRealStartIfCrossed(userId, bookId) }
                ?: return false
        activityRecorder.record(
            userId = userId,
            type = ActivityType.STARTED_BOOK,
            bookId = bookId,
            isReread = crossed.is_reread == 1L,
            occurredAt = crossed.started_at,
        )
        pushToHardcover(userId, "start") {
            onRealStart(
                userId = userId,
                bookId = bookId,
                startedAt = crossed.started_at,
                isReread = crossed.is_reread == 1L,
            )
        }
        return true
    }

    /**
     * Hands one event to Hardcover sync. Skipped under [StatsCascadeDeferred]: an import replays history,
     * and history is never pushed. Best-effort — queueing a push must never fail the stats write that
     * triggered it; the outbox is the retry mechanism for Hardcover itself, not for this bookkeeping.
     */
    private suspend fun pushToHardcover(
        userId: String,
        what: String,
        block: suspend HardcoverPushHook.() -> Unit,
    ) {
        if (currentCoroutineContext()[StatsCascadeDeferred.Key] != null) return
        runCatchingCancellable { hardcoverPush.block() }
            .onFailure { log.warn(it) { "hardcover $what enqueue failed user=$userId" } }
    }

    /**
     * Takes back the re-listen begun since the day of [finish], which its listener has undone: its `STARTED_BOOK` is
     * withdrawn and its listen-through forgotten, as is what still waits to go to Hardcover. What was listened to
     * stands. A re-listen that holds a real listen on another device than the [undo]'s went on there, and stands too.
     *
     * Best-effort — see [recordBookRestarted]'s KDoc.
     */
    private suspend fun withdrawUndoneRelisten(
        finish: StatsEvent.BookCompleted,
        undo: RelistenUndo,
    ) {
        val userId = finish.userId
        val bookId = finish.bookId
        runCatchingCancellable {
            val undone = suspendTransaction(sql) { forgetRelistenSince(finish, undo) }
            if (undone != null) {
                undone.announcements.forEach { activityRecorder.withdraw(it) }
                pushToHardcover(userId, "withdrawn start") { onStartWithdrawn(userId, bookId, undone.startedAtMs) }
            }
        }.onFailure {
            log.warn(it) { "listen-through bookkeeping failed on undo user=$userId book=$bookId" }
        }
    }

    /** The non-suspend body of [withdrawUndoneRelisten]'s transaction: `null` when no re-listen was undone. */
    private fun forgetRelistenSince(
        finish: StatsEvent.BookCompleted,
        undo: RelistenUndo,
    ): UndoneRelisten? {
        val userId = finish.userId
        val bookId = finish.bookId
        val startedAtMs =
            sql.listenThroughsQueries
                .selectRelistenSince(
                    user_id = userId,
                    book_id = bookId,
                    finished_at = finish.occurredAt.toEpochMilliseconds(),
                ).executeAsOneOrNull() ?: return null
        val elsewhere =
            sql.listeningEventsQueries
                .selectSpansOnOtherDevicesEndedAfter(
                    userId = userId,
                    bookId = bookId,
                    sinceMs = startedAtMs,
                    deviceLabel = undo.deviceLabel,
                ) { startedAt, endedAt -> listenSpanOf(userId)(bookId, startedAt, endedAt) }
                .executeAsList()
        if (elsewhere.holdRealListen()) return null
        val _ =
            sql.listenThroughsQueries.deleteListenThrough(user_id = userId, book_id = bookId, started_at = startedAtMs)
        return UndoneRelisten(
            startedAtMs = startedAtMs,
            announcements =
                sql.activitiesQueries
                    .liveStartAnnouncements(user_id = userId, book_id = bookId, started_at = startedAtMs)
                    .executeAsList(),
        )
    }

    /**
     * A finished listen-through is over: closes it without announcing, so a book finished from a tap
     * that never crossed [RealListen.THRESHOLD_MS] can't grow a `STARTED_BOOK` AFTER its
     * `FINISHED_BOOK` when spans belonging to it are written later (a delayed sync, an import). A
     * re-read begins its own new listen-through via [recordBookRestarted], not this.
     *
     * Best-effort — see [recordBookRestarted]'s KDoc.
     */
    private suspend fun closeAwaitingListenThrough(
        userId: String,
        bookId: String,
        closedAtMs: Long,
    ) {
        runCatchingCancellable {
            suspendTransaction(sql) {
                sql.listenThroughsQueries.closeAwaitingListenThrough(
                    closed_at = closedAtMs,
                    user_id = userId,
                    book_id = bookId,
                )
            }
        }.onFailure {
            log.warn(it) { "listen-through bookkeeping failed on completion user=$userId book=$bookId" }
        }
    }

    /**
     * The non-suspend body of [announceRealStartIfCrossed]'s transaction: returns the listen-through
     * row that just crossed [RealListen.THRESHOLD_MS], or `null` if it hasn't (or there is none awaiting
     * it). A plain function rather than a lambda with a labelled `return@suspendTransaction` — not
     * because the label doesn't type-check (it does), but because a plain function keeps the early
     * returns local and readable without depending on `suspendTransaction`'s type parameter being
     * pinned by the call's context.
     */
    private fun claimRealStartIfCrossed(
        userId: String,
        bookId: String,
    ): SelectAwaitingRealStart? {
        val awaiting =
            sql.listenThroughsQueries.selectAwaitingRealStart(user_id = userId, book_id = bookId).executeAsOneOrNull()
                ?: return null
        val spans =
            sql.listeningEventsQueries
                .selectSpansForBookEndedAfter(
                    userId = userId,
                    bookId = bookId,
                    sinceMs = awaiting.started_at,
                ) { startedAt, endedAt -> listenSpanOf(userId)(bookId, startedAt, endedAt) }
                .executeAsList()
        if (!spans.holdRealListen()) return null
        val claimed =
            sql.listenThroughsQueries
                .markRealStarted(
                    real_started_at = clock.now().toEpochMilliseconds(),
                    user_id = userId,
                    book_id = bookId,
                ).value
        return if (claimed == 1L) awaiting else null
    }

    /**
     * Announces every hours milestone that [span] itself took the all-time total past: at or below the total in
     * [derived], and above what the rest of [history] adds up to. Judged this way rather than against the stored
     * row, time that arrived without being counted yet (an import still under way) is not announced as if the
     * listener had just earned it.
     *
     * Each is announced once ever, because a corrected total can fall and climb past the same value again.
     */
    private suspend fun emitHoursMilestones(
        userId: String,
        span: ListeningEventSyncPayload,
        history: List<ListenSpan>,
        derived: UserStatsSyncPayload,
    ) {
        val counted = listenSpanOf(userId)(span.bookId, span.startedAt, span.endedAt)
        val hoursWithout = (history - counted).countedOnce().secondsSince(Long.MIN_VALUE) / SECONDS_PER_HOUR
        val hoursWith = derived.totalSecondsAllTime / SECONDS_PER_HOUR
        LISTENING_MILESTONES
            .filter { it in (hoursWithout + 1)..hoursWith }
            .filterNot { hasAnnouncedHours(userId, it) }
            .forEach { milestone ->
                activityRecorder.record(
                    userId = userId,
                    type = ActivityType.LISTENING_MILESTONE,
                    milestoneValue = milestone,
                    milestoneUnit = "hours",
                )
            }
    }

    private suspend fun hasAnnouncedHours(
        userId: String,
        hours: Int,
    ): Boolean =
        suspendTransaction(sql) {
            sql.activitiesQueries
                .hasListeningMilestone(user_id = userId, milestone_value = hours.toLong())
                .executeAsOne()
        }

    /**
     * Announces each streak milestone reached between [base] and [derived] at most once per streak run, dated when
     * it was earned.
     *
     * [earnedOn] is the day of the listen or finish being counted. A milestone the run reached on an earlier day was
     * not earned by it: that is history which arrived another way, such as an import still under way, and is left
     * unannounced. A late day that joins two runs does earn what the days after it now reach. An imported streak
     * that reaches a milestone today is announced by listening today, which is true and dated today.
     *
     * A milestone [base] already stands on counts only for listening on the very day the run reached it. A place
     * saved as a book starts makes today a streak day, so a [healStaleStats] during that listen stores the milestone
     * before the listen closes and can announce it. Listening on any other day of the run did not lengthen it.
     *
     * The day check gives up catching up later. A milestone is never announced when
     * - its day's listening was saved but its count failed, and the next day's listen counts both;
     * - its day is first known from a place in another book, and its own listen arrives once the stored streak is
     *   past it, which takes the next day's listen, or just a place saved that day and a [healStaleStats];
     * - a time zone change makes the run a day longer, so its day is already past at the next listen.
     *
     * These are rare, and a missed milestone is better than an old one announced as news.
     *
     * The stored base streak is not a record of what was announced: the decay heal drops it to 0 the
     * morning after a day with no *synced* listening, and when that day's listening arrives late the
     * re-derive jumps straight back — re-crossing every milestone the run already announced. So the
     * run itself is the key: a milestone already on record inside the current run (dated at or after
     * its first day) is not announced again, while a real gap begins a new run that earns them afresh.
     *
     * Each new milestone is dated at the first listening on the run's threshold day — when it was
     * actually earned — not at the moment the server heard about it.
     */
    private suspend fun emitStreakMilestones(
        userId: String,
        base: UserStatsSyncPayload,
        derived: UserStatsSyncPayload,
        earnedOn: LocalDate,
        tz: TimeZone,
    ) {
        val reached = STREAK_MILESTONES.filter { it in base.currentStreakDays..derived.currentStreakDays }
        if (reached.isEmpty()) return
        val run =
            currentStreakRun(sql = sql, userId = userId, currentStreakDays = derived.currentStreakDays, tz = tz)
                ?: return
        val earned =
            reached.filter { milestone ->
                val reachedOn = run.dayOfLength(milestone)
                if (milestone == base.currentStreakDays) reachedOn == earnedOn else reachedOn >= earnedOn
            }
        earned.forEach { milestone ->
            val alreadyAnnounced =
                suspendTransaction(sql) {
                    sql.activitiesQueries
                        .hasStreakMilestoneInRun(
                            user_id = userId,
                            milestone_value = milestone.toLong(),
                            run_started_at = run.startMs,
                        ).executeAsOne()
                }
            if (!alreadyAnnounced) {
                activityRecorder.record(
                    userId = userId,
                    type = ActivityType.STREAK_MILESTONE,
                    milestoneValue = milestone,
                    milestoneUnit = "days",
                    occurredAt = run.reachedLengthAtMs(milestone),
                )
            }
        }
    }

    private companion object {
        private const val SECONDS_PER_HOUR = 3_600L
        private val STREAK_MILESTONES = [7, 14, 30, 60, 100, 365]
        private val LISTENING_MILESTONES = [10, 50, 100, 250, 500, 1000]
    }

    /** A zero-valued `user_stats` payload for a user with no prior row. */
    private fun emptyStatsFor(userId: String): UserStatsSyncPayload =
        UserStatsSyncPayload(
            id = userId,
            totalSecondsAllTime = 0L,
            totalSecondsLast7Days = 0L,
            totalSecondsLast30Days = 0L,
            booksStarted = 0,
            booksFinished = 0,
            currentStreakDays = 0,
            longestStreakDays = 0,
            lastEventDate = null,
            revision = 0L,
            updatedAt = 0L,
            createdAt = 0L,
            deletedAt = null,
        )
}

/** Whether these spans hold a real listen between them, two devices at once counted once. */
private fun List<ListenSpan>.holdRealListen(): Boolean = countedOnce().sumOf { it.countedMs } >= RealListen.THRESHOLD_MS

/** A re-listen that was undone: when it had begun, and the live activities that announced it. */
private data class UndoneRelisten(
    val startedAtMs: Long,
    val announcements: List<String>,
)
