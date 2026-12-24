package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.RecordPositionResult
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.PlaybackPositionId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.EntryEdit
import com.calypsan.listenup.server.sync.FirehoseSuppressed
import com.calypsan.listenup.server.sync.FrameCapture
import com.calypsan.listenup.server.sync.IdRev
import com.calypsan.listenup.server.sync.ReadingOrderPartMarkRepository
import com.calypsan.listenup.server.sync.SqlSyncableRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.sync.SyncableSubstrateQueries
import com.calypsan.listenup.server.util.KeyedMutex
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.min
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * SQLDelight syncable repository for per-user playback positions (Playback P1).
 *
 * One row per `(userId, bookId)` pair — the current resume point for one user's progress through
 * one book. `lastPlayedAt`-wins conflict resolution: a write with a stale `lastPlayedAt` (less
 * than the stored value) is silently dropped so a stale offline write never clobbers a fresher
 * position from another device.
 *
 * `userScoped = true` — every `upsert`, `softDelete`, `pullSince`, and `digest` call routes
 * through the per-user dimension of the [SqlSyncableRepository] base (the [ShelfRepository]
 * pattern).
 *
 * `idAsString(PlaybackPositionId) = id.value` is load-bearing — Kotlin's default `toString()` on
 * a value class returns `"PlaybackPositionId(value=foo)"`, which would corrupt every column the
 * id is written to.
 *
 * **Hooks.** [recordPosition] fires the completion/start cascade. All hooks are **de-nested**: the
 * position row commits in [SqlSyncableRepository.upsert]'s own transaction first, then the hooks run
 * sequentially afterwards. De-nesting is required, not
 * merely convenient: the project's SQLDelight `suspendTransaction` body is a plain (non-suspend)
 * `transactionWithResult` lambda, so the suspend [statsRecorder] and [activeSessionRepo] calls —
 * which open their own transactions — cannot nest inside it. Running each hook after the position
 * commits, on the single serialized SQLite connection, is `SQLITE_BUSY`-free. The flip/start
 * decision is taken with the in-transaction `existed`/`priorFinished` view captured before the write,
 * so it is unaffected by the de-nesting.
 */
class PlaybackPositionRepository(
    db: ListenUpDatabase,
    bus: ChangeBus,
    registry: SyncRegistry,
    clock: Clock = Clock.System,
    statsRecorder: StatsRecorder? = null,
    activeSessionRepo: ActiveSessionRepository? = null,
    private val partMarks: ReadingOrderPartMarkRepository? = null,
) : SqlSyncableRepository<PlaybackPositionSyncPayload, PlaybackPositionId>(
        db = db,
        bus = bus,
        registry = registry,
        key = SyncDomains.PLAYBACK_POSITIONS,
        clock = clock,
    ) {
    /**
     * Serializes [recordPositionDetailed] per `(user, book)`: it reads the stored row, decides in memory
     * whether the write is newer, then writes in a second transaction, so without this two devices saving
     * at once can leave the older write last, clash on the unique index, or both complete the book. The
     * hooks run inside it too, so a book's hooks fire in the order its places were saved; [StatsRecorder]'s
     * own lock is only ever taken after this one, never the other way round.
     * Mirrors [ListeningEventRepository]'s `firstInsertLock`; per process, which is enough because one
     * server runs per data home.
     */
    private val saveLock = KeyedMutex()

    private val cascade =
        PlaybackPositionCascade(
            statsRecorder = statsRecorder,
            activeSessionRepo = activeSessionRepo,
        )

    private val importBatch =
        PlaybackPositionImportBatch(
            db = db,
            clock = clock,
            cascade = cascade,
            findByBookIds = ::findByBookIds,
            upsertInOpenTransaction = { value, suppressed, userId ->
                val _ =
                    storePlace(
                        value = value,
                        userId = userId,
                        sent = SentFinish(madeAt = null, finishedAt = value.finishedAt),
                        edit = EntryEdit(this, suppressed, capture = null),
                    )
            },
        )

    override val userScoped: Boolean = true

    override fun idAsString(id: PlaybackPositionId): String = id.value

    override val PlaybackPositionSyncPayload.id: PlaybackPositionId
        get() = PlaybackPositionId(this.id)

    /**
     * [SyncableSubstrateQueries] adapter over the generated [ListenUpDatabase.playbackPositionsQueries].
     * Canonical user-scoped adapter shape (see [ShelfRepository]).
     */
    override val substrate: SyncableSubstrateQueries =
        object : SyncableSubstrateQueries {
            override fun existsById(id: String): Boolean = db.playbackPositionsQueries.existsById(id).executeAsOne()

            override fun softDeleteById(
                id: String,
                revision: Long,
                updatedAt: Long,
                deletedAt: Long,
                clientOpId: String?,
            ): Long =
                db.playbackPositionsQueries
                    .softDeleteById(
                        revision = revision,
                        updated_at = updatedAt,
                        deleted_at = deletedAt,
                        client_op_id = clientOpId,
                        id = id,
                    ).value

            override fun selectIdsAboveRevision(
                cursor: Long,
                limit: Long,
            ): List<IdRev> =
                db.playbackPositionsQueries
                    .selectIdsAboveRevision(cursor, limit) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdRevAtMost(cursor: Long): List<IdRev> =
                db.playbackPositionsQueries
                    .selectIdRevAtMost(cursor) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdsAboveRevisionForUser(
                userId: String,
                cursor: Long,
                limit: Long,
            ): List<IdRev> =
                db.playbackPositionsQueries
                    .selectIdsAboveRevisionForUser(userId, cursor, limit) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdRevAtMostForUser(
                userId: String,
                cursor: Long,
            ): List<IdRev> =
                db.playbackPositionsQueries
                    .selectIdRevAtMostForUser(userId, cursor) { id, revision -> IdRev(id, revision) }
                    .executeAsList()
        }

    override fun readPayload(idStr: String): PlaybackPositionSyncPayload? =
        db.playbackPositionsQueries
            .selectById(idStr)
            .executeAsOneOrNull()
            ?.toSyncPayload()

    override fun readPayloads(idStrs: List<String>): List<PlaybackPositionSyncPayload> {
        if (idStrs.isEmpty()) return []
        val byId =
            idStrs
                .chunked(SQLITE_IN_CHUNK)
                .flatMap { chunk -> db.playbackPositionsQueries.selectByIds(chunk).executeAsList() }
                .associateBy { it.id }
        return idStrs.mapNotNull { byId[it]?.toSyncPayload() }
    }

    override fun writePayload(
        value: PlaybackPositionSyncPayload,
        rev: Long,
        now: Long,
        clientOpId: String?,
        userId: String?,
        existed: Boolean,
    ) {
        requireNotNull(userId) { "PlaybackPositionRepository.writePayload requires a userId" }
        if (existed) {
            val _ =
                db.playbackPositionsQueries.update(
                    position_ms = value.positionMs,
                    last_played_at = value.lastPlayedAt,
                    finished = value.finished.toDbLong(),
                    playback_speed = value.playbackSpeed.toDouble(),
                    volume_boost_db = value.volumeBoostDb.toDouble(),
                    measured_gain_db = value.measuredGainDb?.toDouble(),
                    finished_at = value.finishedAt,
                    has_custom_speed = value.hasCustomSpeed.toDbLong(),
                    has_custom_boost = value.hasCustomBoost.toDbLong(),
                    current_chapter_id = value.currentChapterId,
                    revision = rev,
                    updated_at = now,
                    deleted_at = null,
                    client_op_id = clientOpId,
                    id = value.id,
                )
        } else {
            val _ =
                db.playbackPositionsQueries.insert(
                    id = value.id,
                    user_id = userId,
                    book_id = value.bookId,
                    position_ms = value.positionMs,
                    last_played_at = value.lastPlayedAt,
                    finished = value.finished.toDbLong(),
                    playback_speed = value.playbackSpeed.toDouble(),
                    volume_boost_db = value.volumeBoostDb.toDouble(),
                    measured_gain_db = value.measuredGainDb?.toDouble(),
                    finished_at = value.finishedAt,
                    has_custom_speed = value.hasCustomSpeed.toDbLong(),
                    has_custom_boost = value.hasCustomBoost.toDbLong(),
                    current_chapter_id = value.currentChapterId,
                    revision = rev,
                    created_at = now,
                    updated_at = now,
                    deleted_at = null,
                    client_op_id = clientOpId,
                )
        }
        // Monotonic and independent of the write's other columns: null never erases, an older value never lowers.
        value.finishedCardDismissedAt?.let { at ->
            val _ = db.playbackPositionsQueries.raiseFinishedCardDismissedAt(at = at, id = value.id)
        }
        value.listeningCountsFrom?.let { at ->
            val _ = db.playbackPositionsQueries.raiseListeningCountsFrom(at = at, id = value.id)
        }
        value.partsQuestionAt?.let { at ->
            val _ = db.playbackPositionsQueries.raisePartsQuestionAt(at = at, id = value.id)
        }
        // Exactly as sent, null included: a write without a part comes from someone playing the book itself.
        val _ = db.playbackPositionsQueries.setReadingOrderEntryId(entry_id = value.readingOrderEntryId, id = value.id)
    }

    /**
     * Record a playback position for `(userId, bookId)`. `lastPlayedAt`-wins: if a row already
     * exists with a `lastPlayedAt >=` the incoming one, this is a no-op and the stored payload is
     * returned unchanged — a stale offline write never clobbers a fresher position from another
     * device.
     *
     * `lastPlayedAt` arrives verbatim from the client's device clock, so it is clamped against the
     * server clock before it does anything else — see the *why* comment at the clamp site.
     *
     * The position row commits via [SqlSyncableRepository.upsert]; the completion/start cascade hooks
     * are de-nested and fire sequentially afterwards (see the class KDoc).
     *
     * [startedBookOccurredAt] overrides ONLY the `STARTED_BOOK` activity date (both the new-start and
     * the re-read [StatsEvent.BookRestarted] branches). The ABS-import backfill uses it to date the
     * imported start strictly before the book's imported sessions; live callers leave it null and the
     * activity keeps using the clamped `lastPlayedAt`. Position `lastPlayedAt` semantics (the
     * wins-guard, the payload, the `BookCompleted` fallback date) are untouched by this parameter.
     *
     * [finishedAt] is the day the reader said they finished — "Mark as finished" lets them pick it. It
     * dates the finish everywhere it lands (`book_reads`, the `FINISHED_BOOK` activity, the Hardcover
     * FINISH) in place of the moment the write arrived; see [resolveFinishedAt] for how it is bounded.
     *
     * [startedAt] is the day the reader said they STARTED, picked in the same form. On a finish it dates
     * the read's start (`book_reads.started_at`, the Hardcover FINISH); see [resolveStartedAt] for when
     * it is ignored. It never touches the position row or the listen-through.
     *
     * [finishedCardDismissedAt] is when the reader dismissed Home's "just finished" card. It merges on its own rule
     * (latest wins, null never erases) and lands even when this write loses the `lastPlayedAt` guard — see
     * [raiseTimes]. [listeningCountsFrom] (the reader discarded the book's progress) and [partsQuestionAt] (they
     * answered whether finishing its parts finishes the book) do the same.
     *
     * [readingOrderEntryId] is the part in a reading order this place was reached in. It belongs to the place, so it is
     * stored exactly as given with a write that wins, null included, and dropped with one that loses.
     *
     * [finishRecordedAt] is when the reader acted to finish the book; without it a finish was made at [lastPlayedAt].
     */
    suspend fun recordPosition(
        userId: String,
        bookId: String,
        positionMs: Long,
        lastPlayedAt: Long,
        finished: Boolean,
        playbackSpeed: Float,
        currentChapterId: String?,
        volumeBoostDb: Float = 0f,
        measuredGainDb: Float? = null,
        finishedAt: Long? = null,
        hasCustomSpeed: Boolean = false,
        hasCustomBoost: Boolean = false,
        startedBookOccurredAt: Long? = null,
        startedAt: Long? = null,
        finishedCardDismissedAt: Long? = null,
        readingOrderEntryId: String? = null,
        listeningCountsFrom: Long? = null,
        partsQuestionAt: Long? = null,
        finishRecordedAt: Long? = null,
    ): AppResult<PlaybackPositionSyncPayload> =
        recordPositionDetailed(
            userId = userId,
            bookId = bookId,
            positionMs = positionMs,
            lastPlayedAt = lastPlayedAt,
            finished = finished,
            playbackSpeed = playbackSpeed,
            currentChapterId = currentChapterId,
            volumeBoostDb = volumeBoostDb,
            measuredGainDb = measuredGainDb,
            finishedAt = finishedAt,
            hasCustomSpeed = hasCustomSpeed,
            hasCustomBoost = hasCustomBoost,
            startedBookOccurredAt = startedBookOccurredAt,
            startedAt = startedAt,
            finishedCardDismissedAt = finishedCardDismissedAt,
            readingOrderEntryId = readingOrderEntryId,
            listeningCountsFrom = listeningCountsFrom,
            partsQuestionAt = partsQuestionAt,
            finishRecordedAt = finishRecordedAt,
        ).map { it.position }

    /**
     * [recordPosition], also saying whether this write was [accepted][RecordPositionResult.accepted]
     * or lost to an equal-or-newer stored `lastPlayedAt` — the answer the RPC surface returns so a
     * client can tell a superseded write from a landed one.
     *
     * [undo] says that this finish is an old one put back after a jump into the finished book.
     */
    suspend fun recordPositionDetailed(
        userId: String,
        bookId: String,
        positionMs: Long,
        lastPlayedAt: Long,
        finished: Boolean,
        playbackSpeed: Float,
        currentChapterId: String?,
        volumeBoostDb: Float = 0f,
        measuredGainDb: Float? = null,
        finishedAt: Long? = null,
        hasCustomSpeed: Boolean = false,
        hasCustomBoost: Boolean = false,
        startedBookOccurredAt: Long? = null,
        startedAt: Long? = null,
        finishedCardDismissedAt: Long? = null,
        readingOrderEntryId: String? = null,
        listeningCountsFrom: Long? = null,
        partsQuestionAt: Long? = null,
        finishRecordedAt: Long? = null,
        undo: RelistenUndo? = null,
    ): AppResult<RecordPositionResult> {
        val now = clock.now().toEpochMilliseconds()
        // Clamp #1 (persisted): a device with a clock set into the future must not be able to plant
        // a `lastPlayedAt` that permanently outranks every honest write that follows — that write
        // would poison this row forever, since positions are digest-opt-out and nothing else ever
        // reconciles them. SKEW_TOLERANCE is generous for honest clock drift; an offline-for-days
        // device has an OLD timestamp, which this clamp never touches — only future-dating is capped.
        // This clamped value is what gets persisted below and what ships in the sync payload.
        val clampedLastPlayedAt = min(lastPlayedAt, now + SKEW_TOLERANCE_MS)
        val resolvedFinishedAt = resolveFinishedAt(finishedAt, now)
        val resolvedStartedAt = resolveStartedAt(startedAt, finishedAt = resolvedFinishedAt ?: clampedLastPlayedAt, now)
        // Clamped as lastPlayedAt is: a device clock set ahead must not hide every later re-read's card.
        val times =
            RisingTimes(
                finishedCardDismissedAt = finishedCardDismissedAt?.let { min(it, now + SKEW_TOLERANCE_MS) },
                listeningCountsFrom = listeningCountsFrom?.let { min(it, now + SKEW_TOLERANCE_MS) },
                partsQuestionAt = partsQuestionAt?.let { min(it, now + SKEW_TOLERANCE_MS) },
            )

        return saveLock.withLock("$userId:$bookId") {
            // Once it is this write's turn, a caller who goes away can't stop it half way. A phone often drops its
            // connection as a book ends, and its retry finds the place already saved, so a finish cut off here
            // would never be recorded. Only the wait for its turn can be given up on: nothing is saved yet then.
            cascade.saveAndFire(userId = userId, finishes = finished) save@{
                val existing = getPosition(userId, bookId)
                val lostFinishAt = if (finished) existing?.let { finishWithoutReadAt(userId, it, now) } else null
                // Clamp #2 (comparison-only, never rewrites the stored row): a row poisoned before this
                // clamp existed — or written by any path that bypasses it — can carry a raw `lastPlayedAt`
                // arbitrarily far in the future. No row this method writes can EVER legitimately exceed
                // `now + SKEW_TOLERANCE` (clamp #1 guarantees that), so a stored value beyond that ceiling
                // is definitionally corrupt — it can only have gotten there some other way. Such a row
                // unconditionally LOSES to a fresh honest write, immediately, regardless of how far in the
                // future its raw value is: healing must not depend on real time closing a gap that could be
                // years wide.
                val existingIsPoisoned = existing != null && existing.lastPlayedAt > now + SKEW_TOLERANCE_MS
                // lastPlayedAt-wins: a stale write is a no-op, returning the stored payload and firing no hooks.
                if (existing != null && !existingIsPoisoned && existing.lastPlayedAt >= clampedLastPlayedAt) {
                    val stored =
                        when (val raised = raiseTimes(existing, times, userId)) {
                            is AppResult.Success -> raised.data
                            is AppResult.Failure -> return@save raised to null
                        }
                    val lostFinish =
                        lostFinishAt?.let { finishedAtMs ->
                            PositionCascadeEvent(
                                userId = userId,
                                bookId = bookId,
                                finished = true,
                                priorFinished = false,
                                existedBefore = true,
                                completedAtMs = finishedAtMs,
                                startedAtMs = resolvedStartedAt,
                                restartedAtMs = existing.lastPlayedAt,
                                updatePresence = true,
                            )
                        }
                    return@save AppResult.Success(
                        RecordPositionResult(position = stored, accepted = false, serverNowMs = now),
                    ) to lostFinish
                }

                // Reopening a finished book writes over its finish. Its read must be on record first, or an undo that
                // sends the finish back would pass for the first one, and be announced.
                if (existing != null && existing.finished && !finished) {
                    suspendTransaction(db) {
                        db.keepReadOfFinish(
                            userId = userId,
                            bookId = bookId,
                            finishedAt = existing.finishedAt,
                            lastPlayedAt = existing.lastPlayedAt,
                            nowMs = now,
                        )
                    }
                }

                val id = existing?.id ?: Uuid.random().toString()
                val sent =
                    PlaybackPositionSyncPayload(
                        id = id,
                        bookId = bookId,
                        positionMs = positionMs,
                        lastPlayedAt = clampedLastPlayedAt,
                        finished = finished,
                        playbackSpeed = playbackSpeed,
                        currentChapterId = currentChapterId,
                        volumeBoostDb = volumeBoostDb,
                        measuredGainDb = measuredGainDb,
                        finishedAt = resolvedFinishedAt,
                        hasCustomSpeed = hasCustomSpeed,
                        hasCustomBoost = hasCustomBoost,
                        finishedCardDismissedAt = times.finishedCardDismissedAt,
                        readingOrderEntryId = readingOrderEntryId,
                        listeningCountsFrom = times.listeningCountsFrom,
                        partsQuestionAt = times.partsQuestionAt,
                        revision = 0L,
                        updatedAt = 0L,
                        createdAt = 0L,
                        deletedAt = null,
                    )
                val payload = datedByItsOwnFinish(userId = userId, sent = sent, stored = existing, undo = undo)
                val written =
                    savePlace(
                        value = payload,
                        userId = userId,
                        sent = SentFinish(finishRecordedAt, finishedAt, isPutBack = undo != null),
                    )
                // Fired after the commit, each step in its own transactions: see the class KDoc.
                AppResult.Success(RecordPositionResult(position = written, accepted = true, serverNowMs = now)) to
                    PositionCascadeEvent(
                        userId = userId,
                        bookId = bookId,
                        finished = finished,
                        priorFinished = existing?.finished == true && lostFinishAt == null,
                        existedBefore = existing != null,
                        completedAtMs = payload.finishedAt ?: lostFinishAt ?: clampedLastPlayedAt,
                        startedAtMs = resolvedStartedAt,
                        restartedAtMs = startedBookOccurredAt ?: clampedLastPlayedAt,
                        updatePresence = true,
                        undo = undo,
                    )
            }
        }
    }

    /** [storePlace] in a transaction of its own. */
    private suspend fun savePlace(
        value: PlaybackPositionSyncPayload,
        userId: String,
        sent: SentFinish,
    ): PlaybackPositionSyncPayload {
        val isSuppressed = isFirehoseSuppressed()
        val capture = currentCoroutineContext()[FrameCapture.Key]
        return suspendTransaction(db) {
            storePlace(
                value = value,
                userId = userId,
                sent = sent,
                edit = EntryEdit(this, isSuppressed, capture),
            )
        }
    }

    /**
     * Stores [value] as part of [edit]. Every place that can finish a book is stored here, whether it was finished by
     * hand, by playing, in an old app or by an import. So this is where a finish gets the time it was made, and where
     * the reader's marks on the book's parts give way to it ([ReadingOrderPartMarkRepository.bookFinished]).
     *
     * That time is when the reader acted, [SentFinish.madeAt] or else the write's own `lastPlayedAt`, and never the day
     * they gave the finish, which can be long ago. A time ahead of this server's clock is now: a fast device clock must
     * not outdo what they say about a part later.
     *
     * A place that says the book is unfinished takes that time away with the finish. It never touches the marks: what a
     * finish cleared stays cleared, and what the reader says from then on stands.
     */
    private fun storePlace(
        value: PlaybackPositionSyncPayload,
        userId: String,
        sent: SentFinish,
        edit: EntryEdit,
    ): PlaybackPositionSyncPayload =
        with(edit.transaction) {
            // Revision first: it makes this transaction a writer before it reads, so nothing changes underneath it.
            val revision = nextRevision()
            val now = clock.now().toEpochMilliseconds()
            // A finish an undo puts back is no new one, and what the reader said since stands, if its read is here.
            val isOldFinish =
                sent.isPutBack && sent.madeAt == null && db.hasReadFinishedAt(userId, value.bookId, value.finishedAt)
            val isNewFinish = !isOldFinish && value.recordsFinishAfter(finishOnRecord(value.id), sent, now)
            val [saved, event] =
                upsertEventInOpenTransaction(
                    value = value,
                    suppressed = edit.isSuppressed,
                    userId = userId,
                    revision = revision,
                )
            if (!edit.isSuppressed) captureAfterCommit(edit.capture, event)
            if (isNewFinish) {
                val madeAt = min(sent.madeAt?.takeIf { it > 0 } ?: value.lastPlayedAt, now)
                val _ = db.playbackPositionsQueries.setFinishRecordedAt(at = madeAt, sent_at = sent.time, id = value.id)
                partMarks?.bookFinished(userId = userId, bookId = value.bookId, finishMadeAt = madeAt, edit = edit)
            }
            saved
        }

    /** The finish the live position [id] holds, or null when the book is open. Runs in the open transaction. */
    private fun finishOnRecord(id: String): RecordedFinish? =
        db.playbackPositionsQueries
            .selectById(id)
            .executeAsOneOrNull()
            ?.takeIf { it.finished == 1L && it.deleted_at == null }
            ?.let { RecordedFinish(it.toSyncPayload(), madeAt = it.finish_recorded_at, sentAt = it.finish_sent_at) }

    /**
     * [sent] as it is, unless it is a finish that came with the day of the old one though the book has been listened to
     * again since ([endsRelisten]). Then it gets its own day: when it was last played, or the day the place already
     * [stored] has if that stands finished, since the client goes on sending the old one. An [undo] means the old day.
     */
    private suspend fun datedByItsOwnFinish(
        userId: String,
        sent: PlaybackPositionSyncPayload,
        stored: PlaybackPositionSyncPayload?,
        undo: RelistenUndo?,
    ): PlaybackPositionSyncPayload {
        if (undo != null) return sent
        val sentDay = sent.finishedAt?.takeIf { sent.finished } ?: return sent
        if (!suspendTransaction(db) { db.endsRelisten(userId, sent.bookId, sentDay) }) return sent
        return sent.copy(finishedAt = stored?.takeIf { it.finished }?.finishedAt ?: sent.lastPlayedAt)
    }

    /**
     * When [stored] was finished, if that finish was cut short: the database failed, or the server stopped, after
     * the place was saved and before the read was. The next finished place for the book then completes it, whether
     * it is the same one sent again or a newer one. `null` when nothing is owed.
     *
     * Judged by the read alone, because it is what a finish records first. A book with any ListenUp read is left
     * alone, so a lost re-read is not recovered: a place saved after an earlier finish looks just like it.
     *
     * Only a finish in the last [FINISH_REPAIR_WINDOW_MS] counts, by the day it was finished and not by when the
     * place was last saved: an old finished book whose import never gave it a read is not news because someone
     * changed its speed today. A place that doesn't say when it was finished is left alone too.
     */
    private suspend fun finishWithoutReadAt(
        userId: String,
        stored: PlaybackPositionSyncPayload,
        now: Long,
    ): Long? {
        val finishedAt = stored.finishedAt?.takeIf { stored.finished && now - it <= FINISH_REPAIR_WINDOW_MS }
        if (finishedAt == null) return null
        val hasRead =
            suspendTransaction(db) { db.bookReadsQueries.existsForUserBook(userId, stored.bookId).executeAsOne() }
        return finishedAt.takeUnless { hasRead }
    }

    /**
     * [stored] with whichever of [times] are newer than the ones it holds, else [stored] unchanged. None of them is
     * listening, so they land even when the write carrying them loses the `lastPlayedAt` guard; the upsert bumps the
     * revision so every device hears it. No completion or start hook fires.
     */
    private suspend fun raiseTimes(
        stored: PlaybackPositionSyncPayload,
        times: RisingTimes,
        userId: String,
    ): AppResult<PlaybackPositionSyncPayload> {
        if (times.raisedIn(stored) == stored) return AppResult.Success(stored)
        // Re-read inside the writing transaction: the full-row update must start from the row as it is
        // now, never from [stored] as it was read earlier, or it could roll a newer place back.
        val suppressed = currentCoroutineContext()[FirehoseSuppressed.Key] != null
        return AppResult.Success(
            suspendTransaction(db) {
                val fresh =
                    db.playbackPositionsQueries
                        .selectById(stored.id)
                        .executeAsOneOrNull()
                        ?.toSyncPayload()
                        ?: return@suspendTransaction stored
                val raised = times.raisedIn(fresh)
                if (raised == fresh) return@suspendTransaction fresh
                upsertInOpenTransaction(value = raised, suppressed = suppressed, userId = userId)
            },
        )
    }

    /**
     * Batch-persist [rows] for an ABS import — the chunked-transaction counterpart to
     * [recordPosition]. Delegates to [PlaybackPositionImportBatch].
     */
    suspend fun recordAllForImport(rows: List<ImportPositionWrite>) {
        importBatch.recordAll(rows)
    }

    /**
     * Returns the current position for `(userId, bookId)`, or `null` if the user
     * has never played this book.
     */
    suspend fun getPosition(
        userId: String,
        bookId: String,
    ): PlaybackPositionSyncPayload? =
        suspendTransaction(db) {
            db.playbackPositionsQueries
                .selectLiveForUserBook(userId, bookId)
                .executeAsOneOrNull()
                ?.toSyncPayload()
        }

    /** Test-only accessor for the protected [idAsString]. */
    internal fun idAsStringForTest(id: PlaybackPositionId): String = idAsString(id)

    /**
     * All non-tombstoned positions for [userId], up to [limit] rows.
     * Order is unspecified — callers sort if needed.
     */
    suspend fun listForUser(
        userId: UserId,
        limit: Int,
    ): List<PlaybackPositionSyncPayload> =
        suspendTransaction(db) {
            db.playbackPositionsQueries
                .listForUser(userId.value, limit.toLong())
                .executeAsList()
                .map { it.toSyncPayload() }
        }

    /**
     * Sparse batch lookup — returns only the positions that exist for the given [bookIds].
     * Missing positions (no progress recorded) are silently omitted. Returns an empty list
     * when [bookIds] is empty.
     */
    suspend fun findByBookIds(
        userId: UserId,
        bookIds: List<BookId>,
    ): List<PlaybackPositionSyncPayload> {
        if (bookIds.isEmpty()) return []
        return suspendTransaction(db) {
            bookIds
                .asSequence()
                .map { it.value }
                .chunked(SQLITE_IN_CHUNK)
                .flatMap { chunk -> db.playbackPositionsQueries.findByBookIds(userId.value, chunk).executeAsList() }
                .map { it.toSyncPayload() }
                .toList()
        }
    }

    /**
     * An [InProgressPosition] for every user with a live, in-progress (unfinished, positionMs>0)
     * position on [bookId] played at or after [playedSince]. The floor is the caller's decision: this
     * repository knows about positions, not about what counts as recent enough to show someone.
     */
    suspend fun listInProgressForBook(
        bookId: String,
        playedSince: Long,
    ): List<InProgressPosition> =
        suspendTransaction(db) {
            db.playbackPositionsQueries
                .listInProgressForBook(bookId, playedSince) { userId, positionMs, lastPlayedAt ->
                    InProgressPosition(userId = userId, positionMs = positionMs, lastPlayedAt = lastPlayedAt)
                }.executeAsList()
        }

    private companion object {
        /**
         * Chunk size for `IN (…)` batch reads. Kept under SQLite's default
         * `SQLITE_MAX_VARIABLE_NUMBER` (999) with headroom for any fixed bind params.
         */
        const val SQLITE_IN_CHUNK = 900

        /** How long after the day a book was finished its lost finish is still completed: seven days. */
        const val FINISH_REPAIR_WINDOW_MS = 7L * 24 * 60 * 60 * 1_000
    }
}
