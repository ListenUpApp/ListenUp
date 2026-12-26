package com.calypsan.listenup.server.scanner

import com.calypsan.listenup.api.dto.scan.ScanIssue
import com.calypsan.listenup.api.dto.scan.ScanIssueReason
import com.calypsan.listenup.api.error.ScanError
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.services.LibraryLayoutLock
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * The reads [com.calypsan.listenup.api.ScannerService] needs from the scan-issue record.
 *
 * A port rather than the concrete repository so the service stays testable without standing up a
 * database — the same shape as [WatcherSupervisorPort] next door, and for the same reason.
 */
interface ScanIssueStore {
    /** Open issues for [libraryId] that still hold on disk, oldest first. */
    suspend fun listOpen(libraryId: LibraryId): List<ScanIssue>

    /** Stops showing [issueId]. Idempotent. */
    suspend fun dismiss(issueId: String)
}

/**
 * The durable record of folders the scanner walked but could not import.
 *
 * This exists because the alternative was a `logger.warn` line. A book that failed to import was
 * simply absent — no row, no notice, nothing the user could act on or even discover. Recording the
 * failure is what turns "it didn't show up and I don't know why" into a sentence the app can say
 * out loud.
 *
 * Not a syncable domain, deliberately: an issue names a filesystem path, which is operator
 * information rather than library content, and exactly one admin screen reads it. Making it
 * syncable would buy a revision cursor and a tombstone obligation nothing wants.
 */
class ScanIssueRepository(
    private val db: ListenUpDatabase,
    private val layoutLock: LibraryLayoutLock,
    private val books: RecordedBooks,
    private val clock: Clock = Clock.System,
) : ScanIssueStore {
    /**
     * Records that [rootRelPath] failed to import, or refreshes the existing record if it already
     * had. `first_seen_at` never moves; everything else does.
     */
    suspend fun record(
        libraryId: LibraryId,
        rootRelPath: String,
        reason: ScanIssueReason,
        detail: String?,
    ) {
        val now = clock.now().toEpochMilliseconds()
        suspendTransaction(db) {
            val _ =
                db.scanIssuesQueries.insertIfAbsent(
                    id = Uuid.random().toString(),
                    library_id = libraryId.value,
                    root_rel_path = rootRelPath,
                    reason = reason.name,
                    detail = detail,
                    seen_at = now,
                )
            val _ =
                db.scanIssuesQueries.refresh(
                    reason = reason.name,
                    detail = detail,
                    seen_at = now,
                    library_id = libraryId.value,
                    root_rel_path = rootRelPath,
                )
        }
    }

    /**
     * Records each of [sightings] that still holds once no move is under way. The walk behind them ran
     * without [layoutLock], so it can have caught a book halfway to its new folder and found the old one,
     * or the new one, without audio. The library's next scan waits here too, for as long as the lock is held.
     */
    internal suspend fun recordStanding(
        libraryId: LibraryId,
        sightings: List<ScanIssueSighting>,
    ) {
        if (sightings.isEmpty()) return
        layoutLock.withLock {
            val recheck = ScanIssueRecheck.of(db, books)
            sightings
                .filter { recheck.stillStands(it.rootRelPath, it.reason) }
                .forEach {
                    record(libraryId = libraryId, rootRelPath = it.rootRelPath, reason = it.reason, detail = it.detail)
                }
        }
    }

    /**
     * Forgets any issue recorded against [rootRelPath] — the folder scanned cleanly this time.
     *
     * The row is deleted rather than marked dismissed: the problem is *gone*, not acknowledged,
     * and leaving a tombstone would make a fixed folder look like an ignored one.
     */
    suspend fun clear(
        libraryId: LibraryId,
        rootRelPath: String,
    ) {
        suspendTransaction(db) {
            val _ = db.scanIssuesQueries.deleteByPath(library_id = libraryId.value, root_rel_path = rootRelPath)
        }
    }

    /**
     * The open issues, less those that are over, which are forgotten here. A scan clears an issue only by
     * importing its folder, and a folder that is gone is never imported. Asking on every read also covers
     * issues recorded by earlier versions. It does not wait for a move under way: that could hold the inbox
     * up for minutes. Each is forgotten as soon as it is known to be over, so a read cut short still helps the
     * next one.
     */
    override suspend fun listOpen(libraryId: LibraryId): List<ScanIssue> {
        val open = readOpen(libraryId)
        if (open.isEmpty()) return open
        val recheck = ScanIssueRecheck.of(db, books)
        return open.filter { issue ->
            val stands = recheck.stillStands(issue.rootRelPath, issue.reason)
            if (!stands) clear(libraryId, issue.rootRelPath)
            stands
        }
    }

    private suspend fun readOpen(libraryId: LibraryId): List<ScanIssue> =
        suspendTransaction(db) {
            db.scanIssuesQueries
                .selectOpen(libraryId.value)
                .executeAsList()
                .map { row ->
                    ScanIssue(
                        id = row.id,
                        rootRelPath = row.root_rel_path,
                        reason = row.reason.toReason(),
                        detail = row.detail,
                        firstSeenAt = row.first_seen_at,
                        lastSeenAt = row.last_seen_at,
                    )
                }
        }

    /** Every path this library holds an issue against, dismissed ones included. */
    suspend fun pathsWithIssues(libraryId: LibraryId): Set<String> =
        suspendTransaction(db) {
            db.scanIssuesQueries
                .selectAllPaths(libraryId.value)
                .executeAsList()
                .toSet()
        }

    override suspend fun dismiss(issueId: String) {
        suspendTransaction(db) {
            val _ =
                db.scanIssuesQueries.dismissById(
                    dismissed_at = clock.now().toEpochMilliseconds(),
                    id = issueId,
                )
        }
    }
}

/** A folder one scan could not import, by its library-relative path. */
internal data class ScanIssueSighting(
    val rootRelPath: String,
    val reason: ScanIssueReason,
    val detail: String?,
)

/**
 * Folds a stored reason string back to its enum.
 *
 * An unrecognised value means the row was written by a newer server than the one reading it. That
 * is a legitimate downgrade, not corruption, so it degrades to [ScanIssueReason.UNKNOWN] — the
 * issue still gets shown with its detail text, which is the part the user acts on anyway.
 */
private fun String.toReason(): ScanIssueReason =
    ScanIssueReason.entries.firstOrNull { it.name == this } ?: ScanIssueReason.UNKNOWN

/**
 * Classifies a scan failure into the reason an admin would act on.
 *
 * The mapping is deliberately lossy: [ScanError] distinguishes faults by where they happened,
 * while an issue distinguishes them by what the user should do about it. Anything that does not
 * imply a distinct action folds to [ScanIssueReason.UNKNOWN] and leans on `detail` instead.
 */
fun ScanError.toIssueReason(): ScanIssueReason =
    when (this) {
        is ScanError.NoRecognizedAudio -> ScanIssueReason.NO_RECOGNIZED_AUDIO

        is ScanError.FileUnreadable -> ScanIssueReason.FILE_UNREADABLE

        is ScanError.MetadataParseError -> ScanIssueReason.METADATA_PARSE_FAILED

        is ScanError.TitleInferenceError -> ScanIssueReason.TITLE_INFERENCE_FAILED

        is ScanError.AlreadyRunning,
        is ScanError.LibraryPathNotConfigured,
        is ScanError.LibraryPathNotFound,
        -> ScanIssueReason.UNKNOWN
    }

/**
 * The library-relative path a [ScanError] blames, or null for a whole-scan fault.
 *
 * Only path-bearing errors become issues. A library root that is unreachable is a server
 * configuration problem, not one broken book, and filing it under a folder name would send the
 * admin to look at the wrong thing.
 */
fun ScanError.issuePathOrNull(): String? =
    when (this) {
        is ScanError.NoRecognizedAudio -> path

        is ScanError.FileUnreadable -> path

        is ScanError.MetadataParseError -> path

        is ScanError.TitleInferenceError -> path

        is ScanError.AlreadyRunning,
        is ScanError.LibraryPathNotConfigured,
        is ScanError.LibraryPathNotFound,
        -> null
    }

/**
 * The path a [ScanError] blames, expressed the way the user's own directory tree reads.
 *
 * The scanner reports failures against **absolute** paths (`Scanner.toScanError` joins the folder
 * root onto the book's relative path) while it reports imports against **library-relative** ones.
 * Those two path spaces must be reconciled somewhere or the record never matches the library, and
 * `clear` silently no-ops forever while appearing to work — so it is reconciled here, once, at the
 * only point that sees both.
 *
 * Falls back to the absolute path when no root contains it. An ugly path in the list beats a
 * failure that vanished because it could not be placed.
 */
internal fun relativizeToRoot(
    absolutePath: String,
    folderRoots: List<String>,
): String =
    folderRoots
        .asSequence()
        .map { it.trimEnd('/') }
        // Longest root first: with nested roots, the deeper one is the more specific answer.
        .sortedByDescending { it.length }
        .firstOrNull { absolutePath.startsWith("$it/") }
        ?.let { absolutePath.removePrefix("$it/") }
        ?: absolutePath

/**
 * Brings the issue record in line with what a completed scan just found.
 *
 * Clears first, then records: a folder that failed and now imports must lose its issue, and doing
 * the clears afterwards could wipe a fresh issue recorded in the same pass for a path appearing in
 * both lists.
 *
 * The clear reads the issue set once and intersects, rather than issuing a delete per imported
 * book. The set is nearly always empty, and a 1,198-book library should not pay 1,198 write
 * transactions per scan to discover that.
 */
suspend fun ScanIssueRepository.reconcile(
    libraryId: LibraryId,
    folderRoots: List<String>,
    importedRelPaths: List<String>,
    errors: List<ScanError>,
) {
    val recorded = pathsWithIssues(libraryId)
    if (recorded.isNotEmpty()) {
        importedRelPaths.asSequence().filter { it in recorded }.forEach { clear(libraryId, it) }
    }
    val sightings =
        errors.mapNotNull { error ->
            error.issuePathOrNull()?.let { absolute ->
                ScanIssueSighting(
                    rootRelPath = relativizeToRoot(absolute, folderRoots),
                    reason = error.toIssueReason(),
                    detail = error.debugInfo,
                )
            }
        }
    recordStanding(libraryId, sightings)
}
