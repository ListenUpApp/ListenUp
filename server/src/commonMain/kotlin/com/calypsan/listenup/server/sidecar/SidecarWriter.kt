package com.calypsan.listenup.server.sidecar

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.io.hashBytesSha256
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.services.readBookPayloads
import com.calypsan.listenup.server.settings.ServerSettingsRepository
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private val logger = loggerFor<SidecarWriter>()

/** Default debounce window: a burst of curation edits collapses to one write ~5 s after the last. */
private const val DEFAULT_DEBOUNCE_MS = 5_000L

/** The `server_settings` key gating sidecar writes. Absent = enabled (spec: on by default). */
const val SIDECAR_WRITES_ENABLED_KEY = "sidecar_writes_enabled"

/**
 * The write-through half of the `listenup.json` sidecar (Foundation Trio Phase 2): curation
 * edits call [markDirty], a per-book debounce window collapses bursts (the FolderWatcher
 * coalescing idiom — cancel-and-restart per book), and the flush assembles the book's current
 * DB state via [SidecarAssembler], writes it through [LibraryWriteBroker] (watcher-suppressed,
 * atomic), and records the returned content hash in [SidecarWriteStateRepository] — the
 * round-trip discriminator the read side uses to skip self-written files.
 *
 * Failure is parked, never lost: a broker failure (unwritable mount) leaves the book in a
 * pending set that [retryPending] — called by the periodic `SidecarRetryTask` — flushes when
 * the mount recovers. Gated by the [SIDECAR_WRITES_ENABLED_KEY] admin setting; absent = enabled.
 *
 * **Hook coverage (v1):** every curation edit on `BookServiceImpl` calls [markDirty] — the scalar fields,
 * contributors, series, genres, chapters and tier names. Tag edits (`TagServiceImpl` junction writes) do NOT
 * trigger a rewrite on their own: a tag change reaches the sidecar on the book's next curation flush, not at
 * edit time. The flush always reads the CURRENT tags, so nothing is lost — only delayed until the next hooked
 * edit.
 */
class SidecarWriter(
    private val db: ListenUpDatabase,
    private val assembler: SidecarAssembler,
    private val broker: LibraryWriteBroker,
    private val writeState: SidecarWriteStateRepository,
    private val settings: ServerSettingsRepository,
    private val layoutLock: LibraryLayoutLock,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
) {
    private val lock = SynchronizedObject()
    private val pendingJobs = mutableMapOf<String, Job>()
    private val pendingRetry = mutableSetOf<String>()

    /**
     * Held by the one write that may wait for [layoutLock], which serves first come, first served. After a
     * first import every book has a write due; were they all in that line, a delete or a move would wait
     * behind every one of them. Always taken before [layoutLock].
     */
    private val writeTurn = Mutex()

    /**
     * Signals that [bookId]'s curation changed. Schedules (or restarts) the book's debounce
     * window; the actual write happens [debounceMs] later, against whatever the DB holds then.
     * Call AFTER the curating transaction commits — the flush re-reads the aggregate, so a
     * pre-commit call would snapshot stale state only if the window elapsed before commit
     * (it can't in practice, but the contract is post-commit anyway).
     */
    fun markDirty(bookId: String) {
        synchronized(lock) {
            pendingJobs[bookId]?.cancel()
            pendingJobs[bookId] =
                scope.launch {
                    delay(debounceMs)
                    try {
                        flush(bookId)
                    } finally {
                        // Identity-conditional removal: a cancelled job's finally races the
                        // markDirty that replaced it — an unconditional remove could evict the
                        // NEWER job, breaking coalescing and awaitQuiescent. Only THIS job may
                        // remove itself.
                        val self = coroutineContext[Job]
                        synchronized(lock) {
                            if (pendingJobs[bookId] === self) pendingJobs.remove(bookId)
                        }
                    }
                }
        }
    }

    /**
     * Re-flushes every book whose last write failed (unwritable mount). Called by the periodic
     * `SidecarRetryTask`; safe to call any time — a book that fails again just stays parked.
     */
    suspend fun retryPending() {
        val toRetry = synchronized(lock) { pendingRetry.toList() }
        for (bookId in toRetry) {
            flush(bookId)
        }
    }

    /** Books whose last flush failed and await [retryPending]. Exposed for tests and diagnostics. */
    fun pendingBookIds(): Set<String> = synchronized(lock) { pendingRetry.toSet() }

    /** Waits for every currently-scheduled debounce job to finish — test-support only. */
    internal suspend fun awaitQuiescent() {
        val jobs = synchronized(lock) { pendingJobs.values.toList() }
        jobs.forEach { it.join() }
    }

    /**
     * One write attempt for [bookId]: setting gate → aggregate read → assemble → broker write →
     * hash record. Never throws (short of cancellation) — an unexpected failure is logged and
     * the book parked for retry, because a sidecar write must never break the edit that
     * triggered it.
     */
    private suspend fun flush(bookId: String) {
        try {
            if (!writesEnabled()) return
            // The edit that queued this write often moves the book too. Finding the folder and writing into it
            // under one lock keeps the move from landing in between, which would leave the file in the old folder.
            // The book is read under it as well: the wait can be long, and what was read before it could be old
            // by the time it is written and recorded as current.
            writeTurn.withLock { layoutLock.withLock { writeCurrent(bookId) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "sidecar flush failed for book=$bookId — parked for retry" }
            synchronized(lock) { pendingRetry.add(bookId) }
        }
    }

    private suspend fun writeCurrent(bookId: String) {
        val book = readBook(bookId) ?: return // deleted mid-window — nothing to write
        val bytes = SidecarJson.serialize(assembler.assemble(book, tagNamesFor(bookId)))
        val bookDir = resolveBookDir(bookId) ?: return
        val target = Path(bookDir, SIDECAR_FILENAME)
        if (isAlreadyOnDisk(bookId, bytes, target)) {
            synchronized(lock) { pendingRetry.remove(bookId) }
            return
        }
        when (val written = broker.writeFile(target, bytes)) {
            is AppResult.Success -> {
                writeState.save(
                    bookId = bookId,
                    contentHashHex = written.data.contentHashHex,
                    writtenAtMs = clock.now().toEpochMilliseconds(),
                )
                synchronized(lock) { pendingRetry.remove(bookId) }
            }

            is AppResult.Failure -> {
                logger.warn { "sidecar write parked for retry book=$bookId err=${written.error.code}" }
                synchronized(lock) { pendingRetry.add(bookId) }
            }
        }
    }

    /**
     * True when [target] already holds exactly [bytes] — i.e. the last hash we recorded for
     * [bookId] matches what we are about to write, and the file is still there.
     *
     * Without this the writer rewrites unconditionally, which was harmless while writes were
     * only triggered by a curation change but is not once a scan triggers them: a large library
     * would rewrite every sidecar on every scan pass, churning mtimes and waking the watcher for
     * no change at all.
     *
     * Existence is checked with a stat rather than by re-hashing the file. If someone edited the
     * sidecar by hand, the recorded hash still matches ours and we skip — which is the right
     * outcome: their edit stands, the reader ingests it on this same scan, and the resulting DB
     * change makes our next assembly differ, so the following pass writes. Self-correcting, and
     * it costs one stat instead of a full read per book.
     */
    private suspend fun isAlreadyOnDisk(
        bookId: String,
        bytes: ByteArray,
        target: Path,
    ): Boolean =
        writeState.findByBookId(bookId)?.contentHashHex == hashBytesSha256(bytes) &&
            SystemFileSystem.exists(target)

    /**
     * Queues every live book whose sidecar is missing or older than the book itself.
     *
     * Called when a scan completes, which is what makes `listenup.json` a property of the library
     * rather than of having edited something: the first scan after this ships writes the whole
     * backlog, and later scans match nothing because [selectBookIdsNeedingSidecar] compares each
     * book's `updated_at` against the recorded write time. Work is queued through [markDirty], so
     * it inherits the same debounce, the same admin gate, and the same park-and-retry on failure.
     */
    suspend fun backfillStaleSidecars() {
        if (!writesEnabled()) return
        val stale =
            suspendTransaction(db) {
                db.sidecarWriteStateQueries.selectBookIdsNeedingSidecar().executeAsList()
            }
        if (stale.isEmpty()) return
        logger.info { "sidecar backfill: ${stale.size} book(s) need a listenup.json" }
        stale.forEach { markDirty(it) }
    }

    private suspend fun writesEnabled(): Boolean =
        settings.getValue(SIDECAR_WRITES_ENABLED_KEY)?.toBooleanStrictOrNull() != false

    private suspend fun readBook(bookId: String): BookSyncPayload? =
        suspendTransaction(db) { db.readBookPayloads([bookId]).firstOrNull() }

    /** The book's live tag names — the junction rows resolved to their tags' display names. */
    private suspend fun tagNamesFor(bookId: String): List<String> =
        suspendTransaction(db) {
            val tagIds =
                db.bookTagsQueries
                    .selectByBookId(bookId)
                    .executeAsList()
                    .map { it.tag_id }
            if (tagIds.isEmpty()) {
                []
            } else {
                db.tagsQueries
                    .selectByIds(tagIds)
                    .executeAsList()
                    .map { it.name }
            }
        }

    /**
     * The book's absolute directory: `<library_folders.root_path>/<books.root_rel_path>` —
     * the same join [com.calypsan.listenup.server.audio.AudioFileLocator] resolves file paths
     * through. Null when the book or its folder row is gone.
     *
     * **v1 posture — single-file books get no sidecar.** A bare audio file at the folder root
     * makes the Grouper set `root_rel_path` to the FILE itself, so there is no book directory
     * to put `listenup.json` in. That case returns null (one info log) so the flush skips
     * cleanly instead of parking the book for a retry that can never succeed. Such books gain
     * a sidecar once the organizer (Trio Phase 3) moves them into their own folder.
     *
     * **A folder that is gone gets nothing.** Writing would create it, so a book deleted while the
     * server was down (or a library share that is not mounted) came back as a folder holding only
     * `listenup.json`. Returning null skips without parking: the scan reports the book missing, and
     * if the folder returns, that scan's backfill queues it again.
     */
    private suspend fun resolveBookDir(bookId: String): Path? {
        val bookDir =
            suspendTransaction<Path?>(db) {
                val bookRow =
                    db.booksQueries.selectById(bookId).executeAsOneOrNull()
                        ?: return@suspendTransaction null
                val folderRoot =
                    db.libraryFoldersQueries
                        .selectById(bookRow.folder_id)
                        .executeAsOneOrNull()
                        ?.root_path ?: return@suspendTransaction null
                Path(folderRoot, bookRow.root_rel_path)
            } ?: return null
        val onDisk = SystemFileSystem.metadataOrNull(bookDir)
        if (onDisk == null) {
            logger.info { "book folder is gone — no listenup.json for book=$bookId; the next scan marks it missing" }
            return null
        }
        if (onDisk.isRegularFile) {
            logger.info { "single-file books don't get sidecars in v1 — skipping listenup.json for book=$bookId" }
            return null
        }
        return bookDir
    }

    companion object {
        /** The sidecar's on-disk filename, colocated with the book's audio files. */
        const val SIDECAR_FILENAME = "listenup.json"
    }
}
