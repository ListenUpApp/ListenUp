package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.withoutParts
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.device.displayName
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.isAnotherListenerThan
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * Implementation of PlaybackPositionRepository using Room.
 *
 * Wraps PlaybackPositionDao and converts entities to domain models.
 * Position operations are instant and local-first.
 *
 * After each position-moving write, enqueues a [RecordPositionRequest] onto the
 * pending-operation queue so the sync engine pushes the updated position to the server.
 * Enqueues with coalescing on: rapid successive writes for one book replace the
 * still-queued op for that `(domain, entityId, opType)` slot instead of piling up, so
 * only the latest position is ever pushed — no flooding.
 *
 * The [savePlaybackState] entry point owns per-book Mutex serialization
 * plus per-call transactional dispatch over the [PlaybackUpdate] sealed
 * hierarchy. Every variant handler runs inside [TransactionRunner.atomically]
 * so each fetch-then-save pair is rollback-safe. Concurrent writes for the same
 * book serialize on a per-book Mutex; different books proceed in parallel. The lock is taken and
 * released on [saveDispatcher], never on the caller's thread: Android blocks the main thread on a
 * save as its playback service is torn down, and a holder that needed that thread would never let go.
 *
 * @property dao Room DAO for position operations
 * @property partMarks What a finish of the book does to what was said by hand about its parts in reading orders
 * @property transactionRunner Runs each variant handler inside a write transaction
 * @property pendingQueue Outbox queue for server-side position writes
 * @property authSession Source of the current user ID for queue ownership
 * @property deviceInfo Names this device to the server when it undoes a re-listen
 * @property saveDispatcher Runs each write from start to finish; tests pass their own, to keep virtual time
 */
internal class PlaybackPositionRepositoryImpl(
    private val dao: PlaybackPositionDao,
    private val partMarks: PartMarksOnSave,
    private val transactionRunner: TransactionRunner,
    private val pendingQueue: PendingOperationQueue,
    private val authSession: AuthSession,
    private val serverSupport: ServerSupport,
    private val deviceInfo: DeviceInfoProvider,
    private val saveDispatcher: CoroutineDispatcher = IODispatcher,
) : PlaybackPositionRepository {
    // ----- Per-book writes ------------------------------------------------------------------

    private val writesMapLock = Mutex()
    private val writes = mutableMapOf<BookId, BookWrites>()

    /**
     * Returns the [BookWrites] of [bookId]. Creates and stores them on first access; subsequent
     * accesses for the same book return the same instance. The map grows monotonically; eviction
     * is a future optimization.
     *
     * Holds [writesMapLock] only for the duration of [getOrPut] so other books don't block on
     * per-book write durations.
     */
    private suspend fun writesOf(bookId: BookId): BookWrites =
        writesMapLock.withLock { writes.getOrPut(bookId) { BookWrites() } }

    // ----- Read paths -----------------------------------------------------------------------

    override suspend fun get(bookId: BookId): AppResult<PlaybackPosition?> =
        suspendRunCatching {
            // getLive (not get): a resume read must never resurface a position the server
            // tombstoned (C-C04) — see PlaybackPositionDao.get's KDoc for why the raw,
            // unfiltered query is reserved for write-handler merges and the sync conflict check.
            dao.getLive(bookId)?.toDomain()
        }

    override fun observeAll(): Flow<Map<BookId, PlaybackPosition>> =
        dao.observeAll().map { positions ->
            positions.associate { it.bookId to it.toDomain() }
        }

    override fun observe(bookId: BookId): Flow<PlaybackPosition?> = dao.observe(bookId).map { it?.toDomain() }

    // ----- Write paths -----------------------------------------------------------------------

    override suspend fun delete(bookId: BookId): AppResult<Unit> =
        suspendRunCatching {
            dao.delete(bookId)
        }

    override suspend fun markComplete(
        bookId: BookId,
        startedAt: Long?,
        finishedAt: Long?,
    ): AppResult<Unit> =
        // The finish itself needs nothing new of the server; a day it can't keep is left out, and the finish is now.
        savePlaybackState(
            bookId,
            PlaybackUpdate.MarkComplete(
                startedAt = startedAt.takeIf { serverSupport.supports(ServerFeature.START_DAY) },
                finishedAt = finishedAt.takeIf { serverSupport.supports(ServerFeature.FINISH_DAY) },
            ),
        )

    override suspend fun discardProgress(bookId: BookId): AppResult<Unit> =
        savePlaybackState(bookId, PlaybackUpdate.DiscardProgress)

    override suspend fun restartBook(bookId: BookId): AppResult<Unit> =
        savePlaybackState(bookId, PlaybackUpdate.Restart(positionMs = 0L))

    // ----- Canonical entry point ------------------------------------------------------------

    override suspend fun savePlaybackState(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> =
        suspendRunCatching {
            val askedBy = authSession.authState.value
            withContext(saveDispatcher) {
                val writes = writesOf(bookId)
                writes.turn.withLock {
                    // One reading for the row and the request, which claims the same listening.
                    val now = currentEpochMilliseconds()
                    // The Room merge AND the outbox enqueue commit in ONE transaction — all-or-nothing.
                    // A crash between them can no longer leave the newest position local-only (catch-up
                    // is inbound-only and NewerWins shields the local row, so a lost enqueue would never
                    // reach the server). The drain SIGNAL is deferred to after commit: ticking it inside
                    // the transaction races the drain collector against pre-commit state (see OfflineEditor).
                    var finished: PartFinish? = null
                    val sent =
                        transactionRunner.atomically {
                            // Inside the transaction: a sign-out empties the library in one of its own, so this save is
                            // either wiped by it or finds its listener gone. Nothing of it may reach the next one.
                            if (authSession.authState.value.isAnotherListenerThan(askedBy)) {
                                logger.info { "Dropped a save for ${bookId.value}: its listener has signed out" }
                                return@atomically null
                            }
                            val before = dao.get(bookId)
                            writes.noteStored(before?.lastPlayedAt)
                            val isWritten = handle(bookId = bookId, update = update, now = now, writes = writes)
                            ifOrNull(isWritten) {
                                val cleared =
                                    partMarks.clear(bookId = bookId, update = update, before = before, now = now)
                                finished =
                                    partMarks.finishAtItsEnd(
                                        update = update,
                                        before = before,
                                        now = now,
                                        userId = ::userWithParts,
                                    )
                                sendPartMarks(
                                    cleared + listOfNotNull(finished?.mark) +
                                        partMarks.takeBack(update, writes::partsFinishedSince),
                                )
                                enqueueIfPositionMoving(
                                    bookId = bookId,
                                    update = update,
                                    now = now,
                                    finishMadeAt = update.finishMadeAt(before, now),
                                )
                            }
                        }
                    finished?.let(writes::notePartFinished)
                    if (sent != null) {
                        writes.noteSent(sent.lastPlayedAt)
                        pendingQueue.signalEnqueued()
                    }
                }
            }
        }

    /**
     * Exhaustive dispatcher over the [PlaybackUpdate] hierarchy.
     *
     * Adding a new variant produces a `when` exhaustiveness compile error here —
     * the sealed-hierarchy contract every consumer must satisfy.
     *
     * @return false when [update] lost to a newer row, so the server has nothing to hear.
     */
    private suspend fun handle(
        bookId: BookId,
        update: PlaybackUpdate,
        now: Long,
        writes: BookWrites,
    ): Boolean {
        when (update) {
            is PlaybackUpdate.Position -> {
                handlePosition(bookId, update, now)
            }

            is PlaybackUpdate.Speed -> {
                handleSpeed(bookId, update, now)
            }

            is PlaybackUpdate.SpeedReset -> {
                handleSpeedReset(bookId, update, now)
            }

            is PlaybackUpdate.VolumeBoost -> {
                handleVolumeBoost(bookId, update, now)
            }

            is PlaybackUpdate.BoostReset -> {
                handleBoostReset(bookId, update, now)
            }

            is PlaybackUpdate.MeasuredGain -> {
                handleMeasuredGain(bookId, update, now)
            }

            is PlaybackUpdate.PlaybackStarted -> {
                handlePlaybackStarted(bookId, update, now)
            }

            is PlaybackUpdate.PlaybackPaused -> {
                handlePlaybackPaused(bookId, update, now)
            }

            is PlaybackUpdate.PeriodicUpdate -> {
                handlePeriodicUpdate(bookId, update, now)
            }

            is PlaybackUpdate.RestingPlace -> {
                return handleRestingPlace(bookId, update, now)
            }

            is PlaybackUpdate.BookFinished -> {
                handleBookFinished(bookId, update, now)
            }

            is PlaybackUpdate.MarkComplete -> {
                handleMarkComplete(bookId, update, now)
            }

            is PlaybackUpdate.FinishedByParts -> {
                return handleFinishedByParts(
                    bookId = bookId,
                    u = update,
                    now = now,
                    writes = writes,
                )
            }

            PlaybackUpdate.DiscardProgress -> {
                handleDiscardProgress(bookId, now)
            }

            is PlaybackUpdate.Restart -> {
                handleRestart(bookId, update, now)
            }

            is PlaybackUpdate.DismissFinishedCard -> {
                handleDismissFinishedCard(bookId, update, now)
            }

            is PlaybackUpdate.SettlePartsQuestion -> {
                handleSettlePartsQuestion(bookId, update, now)
            }

            is PlaybackUpdate.PutBack -> {
                handlePutBack(
                    bookId = bookId,
                    u = update,
                    now = now,
                    newestSentAt = writes.newestSentAt,
                )
            }
        }
        return true
    }

    // ----- Outbox enqueue -------------------------------------------------------------------

    /** Whose marks on parts are kept, or null when nobody's are: the server is too old for them. */
    private suspend fun userWithParts(): String? =
        authSession.getUserId()?.takeIf { serverSupport.supports(ServerFeature.READING_ORDER_PARTS) }

    private suspend fun sendPartMarks(marks: List<ReadingOrderPartMarkEntity>) {
        val userId = userWithParts() ?: return
        for (mark in marks) {
            pendingQueue.enqueue(
                channel = OutboxChannels.ReadingOrderPartMarks,
                entityId = mark.id,
                op = OpKind.Upsert,
                payload = contractJson.encodeToString(ReadingOrderPartMarkMutation.serializer(), mark.toMutation()),
                ownerUserId = userId,
                coalesce = true,
                signal = false,
                // Behind whatever is queued for the part itself, which the server has to have first.
                inSequence = true,
            )
        }
    }

    /**
     * Enqueues a [RecordPositionRequest] for the position-moving [PlaybackUpdate] variants,
     * returning it when an op was enqueued so the caller can tick the drain signal once the
     * enclosing transaction commits.
     *
     * Runs INSIDE the caller's transaction (atomic with the Room merge). The row snapshot it reads
     * (`dao.get`) therefore sees the just-written state within the same transaction, and a failed
     * enqueue rolls the whole save back rather than being swallowed — the OfflineEditor pattern.
     * The next position tick re-saves and re-enqueues, so a rolled-back save is never a lost update.
     *
     * No sign-in user means no server to push to — silently skipped (returns `null`).
     *
     * Non-terminal variants carry the row's current `isFinished` onto the wire — a
     * periodic/seek write must never un-finish a finished book on the server. Unfinishing
     * is explicit: only [PlaybackUpdate.DiscardProgress]/[PlaybackUpdate.Restart] unfinish.
     */
    private suspend fun enqueueIfPositionMoving(
        bookId: BookId,
        update: PlaybackUpdate,
        now: Long,
        finishMadeAt: Long?,
    ): RecordPositionRequest? {
        val userId = authSession.getUserId() ?: return null
        // Post-transaction snapshot of the row handle() just wrote — requestFor reads the
        // wire fields the variant doesn't override (isFinished, speed, boost, measured gain)
        // from it. Deliberately unfiltered (dao.get, not dao.getLive): the snapshot must reflect
        // the just-written row regardless of tombstone status, or a still-tombstoned row (a
        // variant that doesn't heal it) would look absent here and push a blank-defaults request.
        val entity = dao.get(bookId)
        val snapshot = requestFor(bookId = bookId, update = update, entity = entity, now = now) ?: return null
        val whole = snapshot.copy(finishRecordedAt = finishMadeAt).carryingOverFromQueued(bookId)
        val request = if (serverSupport.supports(ServerFeature.READING_ORDER_PARTS)) whole else whole.withoutParts()

        // signal = false: the row write stays in the transaction, but the drain signal must fire
        // only AFTER commit (savePlaybackState calls signalEnqueued). No swallow: a failed enqueue
        // propagates, rolling back the atomically {} block so no half-saved state can persist.
        pendingQueue.enqueue(
            channel = OutboxChannels.Positions,
            entityId = bookId.value,
            op = OpKind.Upsert,
            payload = contractJson.encodeToString(RecordPositionRequest.serializer(), request),
            ownerUserId = userId,
            coalesce = true,
            signal = false,
        )
        return request
    }

    /**
     * This request, keeping what only the queued finish it is about to supersede can say.
     *
     * Position writes coalesce, so a later write for the book (a speed change, say) replaces a queued finish before it
     * drains, or one the server never took. The replacement is a fresh snapshot of the row: it carries the finish and its day, which the row keeps,
     * but not the start the reader picked, which only the [PlaybackUpdate.MarkComplete] request ever holds, nor that
     * the finish undoes a re-listen, which only the [PlaybackUpdate.PutBack] request does, nor when the reader made the
     * finish. Without this none would ever reach the server. A request that is no longer a finish (a reset) drops all.
     */
    private suspend fun RecordPositionRequest.carryingOverFromQueued(bookId: BookId): RecordPositionRequest {
        if (!finished) return this
        val payload =
            pendingQueue.payloadToReplace(OutboxChannels.Positions, bookId.value, OpKind.Upsert) ?: return this
        val queued = contractJson.decodeFromString(RecordPositionRequest.serializer(), payload)
        if (!queued.finished) return this
        return copy(
            startedAt = startedAt ?: queued.startedAt,
            undoesRelisten = undoesRelisten || queued.undoesRelisten,
            deviceLabel = deviceLabel ?: queued.deviceLabel,
            finishRecordedAt = finishRecordedAt ?: queued.finishRecordedAt,
        )
    }

    /**
     * Builds the [RecordPositionRequest] for [update], or `null` for the variants that
     * have nothing to push (a reset on a book with no row, a preference on a book never played).
     *
     * Non-terminal variants carry the row's `isFinished` onto the wire — a periodic/seek
     * write must never un-finish a finished book on the server. Unfinishing is explicit:
     * only [PlaybackUpdate.DiscardProgress]/[PlaybackUpdate.Restart] send finished=false
     * by design.
     */
    private fun requestFor(
        bookId: BookId,
        update: PlaybackUpdate,
        entity: PlaybackPositionEntity?,
        now: Long,
    ): RecordPositionRequest? =
        when (update) {
            is PlaybackUpdate.Position -> {
                snapshotRequest(
                    bookId = bookId,
                    entity = entity,
                    positionMs = update.positionMs,
                    lastPlayedAt = now,
                    playbackSpeed = update.speed,
                )
            }

            // The handler has just written the preference and the place it goes with, so the row is the
            // request. `now`, because the server drops an older stamp and the preference with it. A row
            // nobody has listened to yet has no place to claim that for: the first listening write
            // carries the whole row, preference included.
            is PlaybackUpdate.Speed,
            is PlaybackUpdate.SpeedReset,
            is PlaybackUpdate.VolumeBoost,
            is PlaybackUpdate.BoostReset,
            is PlaybackUpdate.MeasuredGain,
            -> {
                entity
                    ?.takeIf { it.lastPlayedAt != null }
                    ?.let { row ->
                        snapshotRequest(bookId = bookId, entity = row, positionMs = row.positionMs, lastPlayedAt = now)
                    }
            }

            is PlaybackUpdate.PlaybackStarted -> {
                snapshotRequest(
                    bookId = bookId,
                    entity = entity,
                    positionMs = update.positionMs,
                    // The row's own value, which handlePlaybackStarted deliberately left at the
                    // last REAL listening (see there). Sending `now` would push a stale position
                    // as globally-newest and discard another device's newer progress. `?: now`
                    // only covers the never-played row, where blank() has already stamped now.
                    lastPlayedAt = entity?.lastPlayedAt ?: now,
                    playbackSpeed = update.speed,
                )
            }

            is PlaybackUpdate.PlaybackPaused -> {
                snapshotRequest(
                    bookId = bookId,
                    entity = entity,
                    positionMs = update.positionMs,
                    lastPlayedAt = now,
                    playbackSpeed = update.speed,
                )
            }

            is PlaybackUpdate.PeriodicUpdate -> {
                snapshotRequest(
                    bookId = bookId,
                    entity = entity,
                    positionMs = update.positionMs,
                    lastPlayedAt = now,
                    playbackSpeed = update.speed,
                )
            }

            is PlaybackUpdate.BookFinished -> {
                snapshotRequest(
                    bookId = bookId,
                    entity = entity,
                    positionMs = update.finalPositionMs,
                    lastPlayedAt = now,
                    finished = true,
                )
            }

            // The start rides the wire only here, and only when the reader picked it: the server
            // dates the read it records by that day. A start they left alone is null on the update,
            // and the row's own startedAt (local playback bookkeeping) is never sent.
            is PlaybackUpdate.MarkComplete -> {
                snapshotRequest(
                    bookId = bookId,
                    entity = entity,
                    positionMs = entity?.positionMs ?: 0L,
                    lastPlayedAt = now,
                    finished = true,
                    startedAt = update.startedAt,
                )
            }

            // No row means nothing to push.
            is PlaybackUpdate.RestingPlace,
            is PlaybackUpdate.FinishedByParts,
            is PlaybackUpdate.DismissFinishedCard,
            is PlaybackUpdate.SettlePartsQuestion,
            -> {
                entity?.let { row -> storedRowRequest(bookId, row) }
            }

            // The row just put back, at the stamp handlePutBack gave it. No row means nothing to push.
            is PlaybackUpdate.PutBack -> {
                entity?.let { row -> putBackRequest(bookId, row) }
            }

            // User-command resets: enqueue the post-reset row so the discard/restart
            // reaches the server immediately (NewerWins on lastPlayedAt lets it beat
            // stale positions from other devices). coalesce=true supersedes any queued
            // periodic write for this book. The startedAt reset stays local-only: the
            // request's startedAt is a picked start for a finish, never a reset.
            // No row means nothing to push (null).
            PlaybackUpdate.DiscardProgress,
            is PlaybackUpdate.Restart,
            -> {
                entity?.let { row -> resetRequest(bookId, row, now) }
            }
        }

    /** [row] as it was put back. A finish says so: the server can't tell it from the end of a re-listen. */
    private fun putBackRequest(
        bookId: BookId,
        row: PlaybackPositionEntity,
    ): RecordPositionRequest {
        val request = storedRowRequest(bookId, row)
        if (!row.isFinished) return request
        return request.copy(undoesRelisten = true, deviceLabel = deviceInfo.current().displayName())
    }

    // ----- Per-variant handlers -------------------------------------------------------------

    private suspend fun handlePosition(
        bookId: BookId,
        u: PlaybackUpdate.Position,
        now: Long,
    ) {
        // Periodic position save during playback. Use updatePositionOnly to preserve
        // hasCustomSpeed + playbackSpeed against concurrent speed-change writers
        // (PlaybackPositionDao.updatePositionOnly contract). A book with no prior row
        // updates 0 rows — insert a fresh blank row in that case only, so the fallback
        // can never race a concurrent speed/boost writer (C-C05).
        if (dao.updatePositionOnly(bookId = bookId, positionMs = u.positionMs, updatedAt = now, lastPlayedAt = now) ==
            0
        ) {
            dao.save(blank(bookId, now).copy(positionMs = u.positionMs, lastPlayedAt = now))
        }
    }

    // The five preference handlers below (speed, speed reset, boost, boost reset, measured gain)
    // change only their own columns of [preferenceRow]: a preference is not a claim about where the
    // listener is. [requestFor] still sends them with `lastPlayedAt = now`, deliberately (the server
    // short-circuits an older stamp).
    private suspend fun handleSpeed(
        bookId: BookId,
        u: PlaybackUpdate.Speed,
        now: Long,
    ) {
        dao.save(preferenceRow(bookId, u.positionMs, now).copy(playbackSpeed = u.speed, hasCustomSpeed = u.custom))
    }

    private suspend fun handleSpeedReset(
        bookId: BookId,
        u: PlaybackUpdate.SpeedReset,
        now: Long,
    ) {
        dao.save(preferenceRow(bookId, u.positionMs, now).copy(playbackSpeed = u.defaultSpeed, hasCustomSpeed = false))
    }

    private suspend fun handleVolumeBoost(
        bookId: BookId,
        u: PlaybackUpdate.VolumeBoost,
        now: Long,
    ) {
        dao.save(preferenceRow(bookId, u.positionMs, now).copy(volumeBoostDb = u.boostDb, hasCustomBoost = u.custom))
    }

    private suspend fun handleBoostReset(
        bookId: BookId,
        u: PlaybackUpdate.BoostReset,
        now: Long,
    ) {
        dao
            .save(
                preferenceRow(bookId, u.positionMs, now).copy(volumeBoostDb = u.defaultBoostDb, hasCustomBoost = false),
            )
    }

    // Sets ONLY measuredGainDb among the boost columns — a measurement arriving is not a
    // user choice, so hasCustomBoost and volumeBoostDb are untouched.
    private suspend fun handleMeasuredGain(
        bookId: BookId,
        u: PlaybackUpdate.MeasuredGain,
        now: Long,
    ) {
        dao.save(preferenceRow(bookId, u.positionMs, now).copy(measuredGainDb = u.gainDb))
    }

    /**
     * The row a preference is about to change: at [playingAtMs] when the listener is playing the book, else at the
     * place it already has. It keeps its `lastPlayedAt`, the NewerWins conflict key, for the reason spelled out in
     * [handlePlaybackStarted].
     *
     * A book with neither a row nor a playing position gets a row that records no listening (a null `lastPlayedAt`),
     * so the place the server may still have for it wins when it syncs in.
     */
    private suspend fun preferenceRow(
        bookId: BookId,
        playingAtMs: Long?,
        now: Long,
    ): PlaybackPositionEntity {
        val row = dao.get(bookId) ?: blank(bookId, now).copy(lastPlayedAt = playingAtMs?.let { now })
        return row.copy(positionMs = playingAtMs ?: row.positionMs, updatedAt = now, syncedAt = null)
    }

    private suspend fun handlePlaybackStarted(
        bookId: BookId,
        u: PlaybackUpdate.PlaybackStarted,
        now: Long,
    ) {
        val existing = dao.get(bookId)
        val merged =
            existing?.copy(
                positionMs = u.positionMs,
                playbackSpeed = u.speed,
                startedAt = existing.startedAt ?: now, // preserve original startedAt if set
                // NOT `now`. lastPlayedAt is the conflict key, so writing it claims "this is the
                // newest truth about where the listener is" — and starting playback is not that.
                // Stamping here made a locally-stale row instantly outrank newer progress from
                // another device that catch-up had not yet delivered. The claim belongs to the
                // writes that follow from real listening (the periodic save, and pause).
                lastPlayedAt = existing.lastPlayedAt,
                updatedAt = now,
                syncedAt = null,
                readingOrderEntryId = u.readingOrderEntryId,
            ) ?: blank(bookId, now).copy(
                positionMs = u.positionMs,
                playbackSpeed = u.speed,
                startedAt = now,
                readingOrderEntryId = u.readingOrderEntryId,
            )
        dao.save(merged)
    }

    private suspend fun handlePlaybackPaused(
        bookId: BookId,
        u: PlaybackUpdate.PlaybackPaused,
        now: Long,
    ) {
        // Same shape as Position — periodic position flush; speed preserved via
        // updatePositionOnly (per dao contract). See handlePosition for the insert-if-zero
        // fallback rationale (C-C05).
        if (dao.updatePositionOnly(bookId = bookId, positionMs = u.positionMs, updatedAt = now, lastPlayedAt = now) ==
            0
        ) {
            dao.save(blank(bookId, now).copy(positionMs = u.positionMs, lastPlayedAt = now))
        }
    }

    private suspend fun handlePeriodicUpdate(
        bookId: BookId,
        u: PlaybackUpdate.PeriodicUpdate,
        now: Long,
    ) {
        // See handlePosition for the insert-if-zero fallback rationale (C-C05).
        val updated =
            dao.updatePositionOnly(
                bookId = bookId,
                positionMs = u.positionMs,
                updatedAt = now,
                lastPlayedAt = now,
                readingOrderEntryId = u.readingOrderEntryId,
            )
        if (updated == 0) {
            dao.save(
                blank(bookId, now).copy(
                    positionMs = u.positionMs,
                    lastPlayedAt = now,
                    readingOrderEntryId = u.readingOrderEntryId,
                ),
            )
        }
    }

    /** Whether the resting place was stored: an existing row gives way only when it is older (see the DAO write). */
    private suspend fun handleRestingPlace(
        bookId: BookId,
        u: PlaybackUpdate.RestingPlace,
        now: Long,
    ): Boolean {
        if (dao.get(bookId) == null) {
            val observedAt = u.observedAt ?: now
            dao.save(
                blank(bookId, now).copy(
                    positionMs = u.positionMs,
                    lastPlayedAt = observedAt,
                    isFinished = u.finished,
                    finishedAt = observedAt.takeIf { u.finished },
                    readingOrderEntryId = u.readingOrderEntryId,
                ),
            )
            return true
        }
        val observedAt = u.observedAt ?: return false
        return dao.updateRestingPlace(
            bookId = bookId,
            positionMs = u.positionMs,
            updatedAt = now,
            observedAt = observedAt,
            finished = u.finished,
            readingOrderEntryId = u.readingOrderEntryId,
        ) > 0
    }

    private suspend fun handleBookFinished(
        bookId: BookId,
        u: PlaybackUpdate.BookFinished,
        now: Long,
    ) {
        val existing = dao.get(bookId)
        // A book that stands finished keeps its day. One being listened to again can still hold the day of its old
        // finish, when the re-listen began on another device: that day is not this finish's.
        val finishedAt = existing?.takeIf { it.isFinished }?.finishedAt ?: now
        val startedAt = existing?.startedAt ?: now
        val merged =
            existing?.copy(
                positionMs = u.finalPositionMs,
                isFinished = true,
                finishedAt = finishedAt,
                startedAt = startedAt,
                updatedAt = now,
                lastPlayedAt = now,
                syncedAt = null,
                // Finishing a book is an active local write — heal a position-only server
                // tombstone rather than leaving it permanently excluded from resume/Continue-
                // Listening reads and the streak (C-C04).
                deletedAt = null,
                readingOrderEntryId = null,
            ) ?: blank(bookId, now).copy(
                positionMs = u.finalPositionMs,
                isFinished = true,
                finishedAt = finishedAt,
                startedAt = startedAt,
            )
        dao.save(merged)
    }

    private suspend fun handleMarkComplete(
        bookId: BookId,
        u: PlaybackUpdate.MarkComplete,
        now: Long,
    ) {
        val row = dao.get(bookId) ?: blank(bookId, now)
        val startedAt = u.startedAt ?: row.startedAt ?: now
        dao.save(row.finished(finishedAt = u.finishedAt ?: now, startedAt = startedAt, now = now))
    }

    /** Whether the finish was stored: listening on another device since the reader said so wins over it. */
    private suspend fun handleFinishedByParts(
        bookId: BookId,
        u: PlaybackUpdate.FinishedByParts,
        now: Long,
        writes: BookWrites,
    ): Boolean {
        if (writes.wasHeardElsewhereAfter(u.atMs)) return false
        val row = dao.get(bookId) ?: blank(bookId, u.atMs)
        dao.save(
            row.finished(finishedAt = u.atMs, startedAt = row.startedAt ?: u.atMs, now = now).copy(
                lastPlayedAt = writes.stampFor(u.atMs),
                partsQuestionAt = maxOf(u.atMs, row.partsQuestionAt ?: u.atMs),
            ),
        )
        return true
    }

    private suspend fun handleDiscardProgress(
        bookId: BookId,
        now: Long,
    ) {
        val existing = dao.get(bookId) ?: return // no-op if no row
        dao.save(
            existing.copy(
                positionMs = 0L,
                isFinished = false,
                finishedAt = null,
                updatedAt = now,
                lastPlayedAt = now,
                syncedAt = null,
                readingOrderEntryId = null,
                // Its parts in reading orders start afresh too.
                listeningCountsFrom = maxOf(now, existing.listeningCountsFrom ?: now),
            ),
        )
    }

    private suspend fun handleRestart(
        bookId: BookId,
        u: PlaybackUpdate.Restart,
        now: Long,
    ) {
        val existing = dao.get(bookId) ?: return // no-op if no row
        dao.save(
            existing.copy(
                positionMs = u.positionMs,
                isFinished = false,
                finishedAt = null,
                startedAt = now, // new reading session starts now (matches existing facade)
                updatedAt = now,
                lastPlayedAt = now,
                syncedAt = null,
                // An active local write must be visible to the reads that follow; a server tombstone
                // would otherwise hide the restarted position.
                deletedAt = null,
                readingOrderEntryId = null,
            ),
        )
    }

    private suspend fun handleDismissFinishedCard(
        bookId: BookId,
        u: PlaybackUpdate.DismissFinishedCard,
        now: Long,
    ) {
        val existing = dao.get(bookId) ?: return // no-op if no row
        if ((existing.finishedCardDismissedAt ?: Long.MIN_VALUE) >= u.atMs) return
        dao.save(
            existing.copy(
                finishedCardDismissedAt = u.atMs,
                updatedAt = now,
                syncedAt = null,
            ),
        )
    }

    private suspend fun handleSettlePartsQuestion(
        bookId: BookId,
        u: PlaybackUpdate.SettlePartsQuestion,
        now: Long,
    ) {
        val existing = dao.get(bookId) ?: return // no-op if no row
        if ((existing.partsQuestionAt ?: Long.MIN_VALUE) >= u.atMs) return
        dao.save(existing.copy(partsQuestionAt = u.atMs, updatedAt = now, syncedAt = null))
    }

    /**
     * Undo a jump. lastPlayedAt is the conflict key, so it moves past whatever the jump saved, even in the same
     * millisecond: a stamp from before the jump would lose to it on the server and the undo would come undone. The
     * server may have been told a later stamp than the row holds ([newestSentAt]): a change of speed claims the moment
     * it was made there, and nothing here. It moves no further than past both, because undoing is not listening: a place
     * another device got to since is newer, and stands even when this device has not heard of it yet.
     */
    private suspend fun handlePutBack(
        bookId: BookId,
        u: PlaybackUpdate.PutBack,
        now: Long,
        newestSentAt: Long?,
    ) {
        val existing = dao.get(bookId) ?: return // the jump never got as far as a row
        val place = u.place
        val jumpSavedAt = maxOf(existing.lastPlayedAt ?: existing.updatedAt, newestSentAt ?: Long.MIN_VALUE)
        dao.save(
            existing.copy(
                positionMs = place?.positionMs ?: 0L,
                isFinished = place?.isFinished == true,
                // A finish with no day of its own keeps the last day the book was played: sent without one, the
                // server would date it today.
                finishedAt = place?.run { finishedAtMs ?: effectiveLastPlayedAtMs.takeIf { isFinished } },
                startedAt = place?.startedAtMs,
                updatedAt = now,
                lastPlayedAt = jumpSavedAt + 1,
                syncedAt = null,
                deletedAt = null,
                readingOrderEntryId = place?.readingOrderEntryId,
            ),
        )
    }
}

/** The post-reset row, unfinished, at its own lastPlayedAt (else [now]). */
private fun resetRequest(
    bookId: BookId,
    row: PlaybackPositionEntity,
    now: Long,
): RecordPositionRequest =
    snapshotRequest(
        bookId = bookId,
        entity = row,
        positionMs = row.positionMs,
        lastPlayedAt = row.lastPlayedAt ?: now,
        finished = false,
    )

/**
 * The row as it stands, at its own lastPlayedAt — never `now`, because no update that sends it is listening now.
 * A resting place counts from the moment the listener left it. Dismissing a finish card claims no listening at
 * all, so it must not win the server's lastPlayedAt guard; the server merges the dismissal apart from it.
 */
private fun storedRowRequest(
    bookId: BookId,
    row: PlaybackPositionEntity,
): RecordPositionRequest =
    snapshotRequest(
        bookId = bookId,
        entity = row,
        positionMs = row.positionMs,
        lastPlayedAt = row.lastPlayedAt ?: row.updatedAt,
    )

/** This row once the reader has said that they finished the book. */
private fun PlaybackPositionEntity.finished(
    finishedAt: Long,
    startedAt: Long,
    now: Long,
): PlaybackPositionEntity =
    copy(
        isFinished = true,
        finishedAt = finishedAt,
        startedAt = startedAt,
        updatedAt = now,
        syncedAt = null,
        // An active local write must be visible to the reads that follow; a server tombstone
        // would otherwise hide the finished state.
        deletedAt = null,
        // The part it was in is finished with it, so there is nothing to go on with.
        readingOrderEntryId = null,
    )

/** How many of its own stamps this device remembers for a book: more than can wait for the server's echo at once. */
private const val OWN_STAMPS = 32

/**
 * Construct a fresh blank entity for [bookId] anchored at [now].
 * Used when a variant handler must materialize a row that doesn't yet exist.
 */
private fun blank(
    bookId: BookId,
    now: Long,
): PlaybackPositionEntity =
    PlaybackPositionEntity(
        bookId = bookId,
        positionMs = 0L,
        playbackSpeed = 1.0f,
        hasCustomSpeed = false,
        volumeBoostDb = 0f,
        hasCustomBoost = false,
        measuredGainDb = null,
        updatedAt = now,
        syncedAt = null,
        lastPlayedAt = now,
        isFinished = false,
        finishedAt = null,
        startedAt = now,
    )

/**
 * The writes for one book: they take [turn]s, and [newestSentAt] is the latest `lastPlayedAt` any of them has told the
 * server. All but [turn] is read and written only during a turn. None of it need outlive the app, since neither an undo
 * nor a finish the listener can still take back does.
 */
private class BookWrites {
    val turn = Mutex()
    var newestSentAt: Long? = null
        private set

    /** The `lastPlayedAt`s this device came up with itself, the latest last. */
    private val ownStamps = ArrayDeque<Long>()

    /** The parts finished only because the listener got to their ends, by entry. */
    private val finishedParts = mutableMapOf<String, PartFinish>()
    private var storedAt: Long? = null
    private var newestHeardElsewhereAt: Long? = null

    /**
     * The row is about to be written, and holds a place of [lastPlayedAt]. One that isn't from here is another
     * device's: it is remembered, since a write from here may cover it.
     */
    fun noteStored(lastPlayedAt: Long?) {
        storedAt = lastPlayedAt
        if (lastPlayedAt == null || lastPlayedAt in ownStamps) return
        newestHeardElsewhereAt = maxOf(lastPlayedAt, newestHeardElsewhereAt ?: Long.MIN_VALUE)
    }

    /** The server is told of [lastPlayedAt]: the one the row had already, or a new one of this device's. */
    fun noteSent(lastPlayedAt: Long) {
        newestSentAt = maxOf(lastPlayedAt, newestSentAt ?: Long.MIN_VALUE)
        if (lastPlayedAt == storedAt || lastPlayedAt in ownStamps) return
        ownStamps += lastPlayedAt
        if (ownStamps.size > OWN_STAMPS) ownStamps.removeFirst()
    }

    /** [finish] was made because the listener got to the end of the part. */
    fun notePartFinished(finish: PartFinish) {
        finishedParts[finish.mark.entryId] = finish
    }

    /** What [notePartFinished] was told at [sinceMs] or later. */
    fun partsFinishedSince(sinceMs: Long): List<PartFinish> =
        finishedParts.values.filter { it.mark.updatedAt >= sinceMs }

    /** Whether another device played the book after [atMs]. Anything not known to be from here counts as that. */
    fun wasHeardElsewhereAfter(atMs: Long): Boolean = newestHeardElsewhereAt.let { it != null && it > atMs }

    /**
     * The `lastPlayedAt` of what the listener said at [atMs]. The server keeps the later of two, so it moves just past
     * what this device itself told it since, and no further: a place from another device is newer, heard of or not.
     */
    fun stampFor(atMs: Long): Long = maxOf(atMs, (ownStamps.maxOrNull() ?: Long.MIN_VALUE) + 1)
}

/**
 * The common "request from current entity snapshot + position" construction: every wire
 * field a variant doesn't override defaults to the row's current value (or the blank-row
 * fallback when no row exists yet).
 */
private fun snapshotRequest(
    bookId: BookId,
    entity: PlaybackPositionEntity?,
    positionMs: Long,
    lastPlayedAt: Long,
    finished: Boolean = entity?.isFinished == true,
    playbackSpeed: Float = entity?.playbackSpeed ?: 1.0f,
    volumeBoostDb: Float = entity?.volumeBoostDb ?: 0f,
    measuredGainDb: Float? = entity?.measuredGainDb,
    finishedAt: Long? = entity?.finishedAt,
    hasCustomSpeed: Boolean = entity?.hasCustomSpeed == true,
    hasCustomBoost: Boolean = entity?.hasCustomBoost == true,
    startedAt: Long? = null,
    finishedCardDismissedAt: Long? = entity?.finishedCardDismissedAt,
): RecordPositionRequest =
    RecordPositionRequest(
        bookId = bookId.value,
        positionMs = positionMs,
        lastPlayedAt = lastPlayedAt,
        finished = finished,
        playbackSpeed = playbackSpeed,
        currentChapterId = null,
        volumeBoostDb = volumeBoostDb,
        measuredGainDb = measuredGainDb,
        finishedAt = finishedAt,
        hasCustomSpeed = hasCustomSpeed,
        hasCustomBoost = hasCustomBoost,
        startedAt = startedAt,
        finishedCardDismissedAt = finishedCardDismissedAt,
        readingOrderEntryId = entity?.readingOrderEntryId,
        listeningCountsFrom = entity?.listeningCountsFrom,
        partsQuestionAt = entity?.partsQuestionAt,
    )

/**
 * Convert PlaybackPositionEntity to PlaybackPosition domain model.
 */
private fun PlaybackPositionEntity.toDomain(): PlaybackPosition =
    PlaybackPosition(
        bookId = bookId.value,
        positionMs = positionMs,
        playbackSpeed = playbackSpeed,
        hasCustomSpeed = hasCustomSpeed,
        volumeBoostDb = volumeBoostDb,
        hasCustomBoost = hasCustomBoost,
        measuredGainDb = measuredGainDb,
        updatedAtMs = updatedAt,
        syncedAtMs = syncedAt,
        lastPlayedAtMs = lastPlayedAt,
        isFinished = isFinished,
        finishedAtMs = finishedAt,
        startedAtMs = startedAt,
        finishedCardDismissedAtMs = finishedCardDismissedAt,
        readingOrderEntryId = readingOrderEntryId,
        listeningCountsFromMs = listeningCountsFrom,
        partsQuestionAtMs = partsQuestionAt,
    )
