package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.api.dto.activity.groupIntoSittings
import com.calypsan.listenup.client.data.local.db.BookListenRow
import com.calypsan.listenup.client.domain.history.sessionSpan
import com.calypsan.listenup.core.IODispatcher
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import com.calypsan.listenup.client.core.stableAvatarColorHex
import com.calypsan.listenup.client.data.local.db.ActivityDao
import com.calypsan.listenup.client.data.local.db.ActivityWithProfile
import com.calypsan.listenup.client.data.local.db.coverPathFor
import com.calypsan.listenup.client.domain.model.Activity
import com.calypsan.listenup.client.domain.model.ProfileRecentBook
import com.calypsan.listenup.client.domain.repository.ActivityRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Activity-feed repository — a pure Room read seam over the cursored `activities` MirrorDomain.
 *
 * Writes arrive on the sync data channel (the domain's `MirrorApply` upserts entities); this
 * repository only READS. Every row is enriched entirely in the DAO query ([ActivityDao.observeRecent])
 * by joining the local `public_profiles` and `books` mirrors — so identity, the book card, and a
 * later rename of any of them all reflect reactively (the Room Flow re-emits on any joined table),
 * with no per-row N+1. The only read-time computation left here is the deterministic avatar colour.
 *
 * @property dao Room DAO for the local activity mirror (fully-enriched reads).
 * @property imageStorage Resolves a book row's local cover path.
 */
internal class ActivityRepositoryImpl(
    private val dao: ActivityDao,
    private val imageStorage: ImageStorage,
) : ActivityRepository {
    override fun observeRecent(limit: Int): Flow<List<Activity>> =
        dao.observeRecent(limit).map { rows -> rows.map { it.toDomain(imageStorage) } }

    override fun observeRecentlyListened(
        userId: String,
        limit: Int,
    ): Flow<List<ProfileRecentBook>> =
        dao
            .observeBookListens(userId)
            .map { rows -> recentBooks(userId, rows).take(limit) }
            .distinctUntilChanged()
            .flowOn(IODispatcher)

    override fun observeOtherFinishers(
        bookId: String,
        excludeUserId: String,
    ): Flow<List<String>> =
        dao.observeFinishersOf(bookId, excludeUserId).map { rows ->
            rows.map { it.displayName.orEmpty() }
        }
}

/**
 * The books of [rows], once each, newest listen first. A session counts only as part of a real listen, the rule the
 * activity feed goes by: skipping around in a book is not listening to it.
 */
private fun recentBooks(
    userId: String,
    rows: List<BookListenRow>,
): List<ProfileRecentBook> {
    val [sessions, startsAndFinishes] = rows.partition { it.type == ActivityType.LISTENING_SESSION }
    val realListens =
        sessions
            .groupIntoSittings { session ->
                sessionSpan(
                    userId = userId,
                    bookId = session.bookId,
                    endedAtMs = session.occurredAt,
                    durationMs = session.durationMs,
                )
            }.filter { it.isRealListen }
            .flatMap { it.parts }
    return (startsAndFinishes + realListens)
        .sortedWith(compareByDescending<BookListenRow> { it.occurredAt }.thenBy { it.bookId })
        .distinctBy { it.bookId }
        .map { ProfileRecentBook(bookId = it.bookId, title = it.title, coverHash = it.coverHash) }
}

/**
 * Map a fully-enriched [ActivityWithProfile] row to a domain [Activity]. Identity comes from the
 * joined `public_profiles` row (empty/`auto` fallback when the author's profile is not yet mirrored);
 * the avatar colour is derived locally; the book card comes from the joined `books` row and is null
 * when the activity has no book or the book is inaccessible/tombstoned locally.
 */
private fun ActivityWithProfile.toDomain(imageStorage: ImageStorage): Activity =
    Activity(
        id = id,
        type = type,
        userId = userId,
        occurredAtMs = occurredAt,
        user =
            Activity.ActivityUser(
                displayName = displayName.orEmpty(),
                avatarColor = stableAvatarColorHex(userId),
                avatarType = avatarType ?: "auto",
                avatarValue = null,
            ),
        book =
            ifOrNull(bookId != null && bookTitle != null) {
                Activity.ActivityBook(
                    id = bookId,
                    title = bookTitle,
                    authorName = bookAuthorName,
                    coverPath = imageStorage.coverPathFor(BookId(bookId), bookCoverDownloadedAt),
                    coverHash = bookCoverHash,
                )
            },
        isReread = isReread,
        durationMs = durationMs,
        milestoneValue = milestoneValue,
        milestoneUnit = milestoneUnit,
        shelfId = shelfId,
        shelfName = shelfName,
    )
