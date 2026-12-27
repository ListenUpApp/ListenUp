package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.partOpeningOver
import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookGenreInput
import com.calypsan.listenup.api.dto.BookMutation
import com.calypsan.listenup.api.dto.BookSeriesInput
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.ChapterInput
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.client.data.local.db.BookContributorCrossRef
import com.calypsan.listenup.client.data.local.db.BookContributorDao
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.BookGenreCrossRef
import com.calypsan.listenup.client.data.local.db.BookSeriesCrossRef
import com.calypsan.listenup.client.data.local.db.BookSeriesDao
import com.calypsan.listenup.client.data.local.db.ChapterDao
import com.calypsan.listenup.client.data.local.db.ChapterEntity
import com.calypsan.listenup.client.data.local.db.CollectionBookDao
import com.calypsan.listenup.client.data.local.db.CollectionBookEntity
import com.calypsan.listenup.client.data.local.db.ContributorDao
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.GenreDao
import com.calypsan.listenup.client.data.local.db.SeriesDao
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.domain.model.ContributorRole
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ChapterId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.domain.AiNarration
import kotlin.uuid.Uuid

private val NARRATOR = ContributorRole.NARRATOR.apiValue

/**
 * The optimistic Room merge for every [BookMutation], mirroring [com.calypsan.listenup.client.data.sync.domains.BookMirrorApply]'s
 * reconciliation apply so the local state a user sees immediately equals what the book's own firehose echo
 * will produce once the edit drains. Runs INSIDE
 * [com.calypsan.listenup.client.data.sync.OfflineEditor]'s transaction (composed with the outbox
 * enqueue), so a crash can never leave a committed local edit without its durable op.
 *
 * Two edits can't be perfectly mirrored offline because their authoritative identity is minted
 * server-side and is unknown until the echo:
 *  - a **new-by-name** contributor or series ([BookContributorInput.id] / [BookSeriesInput.id] null)
 *    can't be linked optimistically (no id to key the junction), so it surfaces only once the op
 *    drains and the echo lands; existing contributors/series link immediately.
 *  - a series' [BookSeriesInput.position] is written to the junction verbatim. It used to be
 *    rendered to a string with a best-effort format that the echo then overwrote with the server's
 *    canonical spelling — both sides are the same number now, so there is nothing to approximate
 *    and nothing for the echo to correct.
 * The `books`-keyed in-flight shield defers the echo while the op is queued, so these approximations
 * are transient display only — the echo is always the final word.
 */
internal class BookMutationLocalApply(
    private val bookDao: BookDao,
    private val bookContributorDao: BookContributorDao,
    private val contributorDao: ContributorDao,
    private val bookSeriesDao: BookSeriesDao,
    private val seriesDao: SeriesDao,
    private val genreDao: GenreDao,
    private val chapterDao: ChapterDao,
    private val collectionBookDao: CollectionBookDao,
) {
    private val systemMembership = SystemMembershipReconciler(collectionBookDao)

    /** Apply [mutation]'s optimistic Room merge for the book [bookId]. */
    suspend fun apply(
        bookId: BookId,
        mutation: BookMutation,
    ) {
        when (mutation) {
            is BookMutation.Update -> {
                applyUpdate(bookId, mutation.patch)
            }

            is BookMutation.SetContributors -> {
                applyContributors(bookId, mutation.contributors)
            }

            is BookMutation.SetSeries -> {
                applySeries(bookId, mutation.series)
            }

            is BookMutation.SetGenres -> {
                applyGenres(bookId, mutation.genres)
            }

            is BookMutation.SetChapters -> {
                applyChapters(bookId, mutation.chapters)
            }

            is BookMutation.SetTierLabels -> {
                applyTierLabels(bookId, mutation.bookTierLabel, mutation.partTierLabel)
            }

            is BookMutation.SetCollections -> {
                applyCollections(bookId, mutation.collectionIds)
            }

            is BookMutation.DeleteCover -> {
                applyDeleteCover(bookId)
            }
        }
    }

    /**
     * Merge the PATCH into the book row — non-null scalars replace, null leaves untouched — and stamp
     * USER provenance on the edited fields, matching `BookServiceImpl.applyPatch` so the local
     * provenance is correct offline and before the firehose echo. "Narrated by AI" takes the narrators off, as there.
     */
    private suspend fun applyUpdate(
        bookId: BookId,
        patch: BookUpdate,
    ) {
        val existing = bookDao.getById(bookId) ?: return
        bookDao.upsert(
            existing.copy(
                title = patch.title ?: existing.title,
                sortTitle = patch.sortTitle ?: existing.sortTitle,
                subtitle = patch.subtitle ?: existing.subtitle,
                description = patch.description ?: existing.description,
                publisher = patch.publisher ?: existing.publisher,
                publishYear = patch.publishYear ?: existing.publishYear,
                language = patch.language ?: existing.language,
                isbn = patch.isbn ?: existing.isbn,
                asin = patch.asin ?: existing.asin,
                abridged = patch.abridged ?: existing.abridged,
                narratedByAi = patch.narratedByAi ?: existing.narratedByAi,
                fieldProvenance = existing.fieldProvenance.stampUser(patch.editedFields()),
            ),
        )
        if (patch.narratedByAi == true) {
            bookContributorDao.deleteRole(bookId, NARRATOR)
        }
    }

    /**
     * Replace the book's contributor junctions — mirrors `BookMirrorApply.applyContributors`. Inputs
     * with a known [BookContributorInput.id] link immediately (a missing contributor row is
     * bootstrapped from the input so the FK holds); id-null inputs are auto-created server-side and
     * surface via the echo. As on the server, only the credits that change count as edited by hand, naming a
     * narrator ends "Narrated by AI", and Audible's AI voice names nobody on a book that has that mark.
     */
    private suspend fun applyContributors(
        bookId: BookId,
        contributors: List<BookContributorInput>,
    ) {
        val existing = bookDao.getById(bookId) ?: return
        val credits = if (existing.narratedByAi) contributors.filterNot { it.isVirtualVoiceNarrator() } else contributors
        val before = bookContributorDao.getForBook(bookId)
        bookContributorDao.deleteContributorsForBook(bookId)
        credits.forEachIndexed { ordinal, input ->
            // An id-null input is created server-side and arrives with the echo; its position is kept for it.
            val contributorId = input.id ?: return@forEachIndexed
            contributorEnsureExists(contributorId, input.name)
            bookContributorDao.insert(
                BookContributorCrossRef(
                    bookId = bookId,
                    contributorId = contributorId,
                    role = input.role,
                    creditedAs = input.creditedAs,
                    ordinal = ordinal,
                ),
            )
        }
        bookDao.upsert(
            existing.copy(
                narratedByAi = existing.narratedByAi && credits.none { it.role == NARRATOR },
                fieldProvenance = existing.fieldProvenance.stampUser(changedCredits(before, credits)),
            ),
        )
    }

    private suspend fun BookContributorInput.isVirtualVoiceNarrator(): Boolean =
        role == NARRATOR &&
            [name, creditedAs, id?.let { contributorDao.getById(it.value)?.name }]
                .any { it != null && AiNarration.isVirtualVoice(it) }

    /** Which of the narrators and the other credits [after] changes: the rule of `BookServiceImpl.changedCredits`. */
    private fun changedCredits(
        before: List<BookContributorCrossRef>,
        after: List<BookContributorInput>,
    ): Set<BookField> {
        val stored = before.sortedBy { it.ordinal }.map { Triple(it.contributorId, it.role, it.creditedAs) }
        val people = stored.map { it.first }.distinct()
        val [storedNarrators, storedOthers] = stored.partition { it.second == NARRATOR }
        val [regroupedNarrators, regroupedOthers] =
            stored.sortedBy { people.indexOf(it.first) }.partition { it.second == NARRATOR }
        val [editedNarrators, editedOthers] =
            after
                .distinctBy { it.id to it.role }
                .map { Triple(it.id, it.role, it.creditedAs) }
                .partition { it.second == NARRATOR }
        return buildSet {
            if (editedOthers != storedOthers && editedOthers != regroupedOthers) add(BookField.AUTHORS)
            if (editedNarrators != storedNarrators && editedNarrators != regroupedNarrators) add(BookField.NARRATORS)
        }
    }

    /**
     * Replace the book's series junctions — mirrors `BookMirrorApply.applySeries`. Inputs with a known
     * [BookSeriesInput.id] link immediately (a missing series row is bootstrapped); id-null inputs are
     * auto-created server-side and surface via the echo.
     */
    private suspend fun applySeries(
        bookId: BookId,
        series: List<BookSeriesInput>,
    ) {
        bookSeriesDao.deleteSeriesForBook(bookId)
        for (input in series) {
            val seriesId = input.id ?: continue
            seriesEnsureExists(seriesId, input.name)
            bookSeriesDao.insert(
                BookSeriesCrossRef(
                    bookId = bookId,
                    seriesId = seriesId,
                    sequence = input.position,
                ),
            )
        }
    }

    /**
     * Replace the book's genre junctions — mirrors `BookMirrorApply.applyGenres`. Genres are never
     * auto-created, so an id that isn't already a live genre in Room is skipped (the server rejects it
     * too); the book_genres FK stays satisfied.
     */
    private suspend fun applyGenres(
        bookId: BookId,
        genres: List<BookGenreInput>,
    ) {
        genreDao.deleteGenresForBook(bookId)
        val known = genres.filter { genreDao.getById(it.genreId.value) != null }
        if (known.isEmpty()) return
        genreDao.insertAllBookGenres(known.map { BookGenreCrossRef(bookId = bookId, genreId = it.genreId.value) })
    }

    /**
     * Write the book's two tier names — mirrors the server's targeted column update.
     *
     * Both are always written: null IS the "unnamed" value, so a `?: existing` here would make
     * clearing a name impossible offline while it worked perfectly online.
     */
    private suspend fun applyTierLabels(
        bookId: BookId,
        bookTierLabel: String?,
        partTierLabel: String?,
    ) {
        val existing = bookDao.getById(bookId) ?: return
        bookDao.upsert(existing.copy(bookTierLabel = bookTierLabel, partTierLabel = partTierLabel))
    }

    /**
     * Replace the book's chapter rows as `BookMirrorApply.applyChapters` does. What the edit doesn't say about a
     * chapter's `partOpening` stays as it is, by the server's own rule.
     */
    private suspend fun applyChapters(
        bookId: BookId,
        chapters: List<ChapterInput>,
    ) {
        val openings = chapterDao.getChaptersForBook(bookId).associate { it.id.value to it.partOpening }
        chapterDao.deleteChaptersForBook(bookId)
        chapterDao.upsertAll(
            chapters.map { chapter ->
                ChapterEntity(
                    id = ChapterId(chapter.id),
                    bookId = bookId,
                    title = chapter.title,
                    duration = chapter.duration,
                    startTime = chapter.startTime,
                    partTitle = chapter.partTitle,
                    bookTitle = chapter.bookTitle,
                    partOpening = chapter.partOpeningOver(openings),
                )
            },
        )
    }

    /**
     * Set the book's **normal** collection membership to exactly [collectionIds] — mirrors the
     * server's diff (`CollectionService.setBookCollections`): the system memberships (All Books,
     * Inbox) are left out of the diff, normal memberships not in the set are tombstoned, missing ones
     * are added, and then — like the server — the system memberships are re-derived from the result
     * ([SystemMembershipReconciler]). So emptying a book's last collection puts it in All Books
     * locally at once, curating it takes it out, and curating a held book releases it. New rows are
     * written as `revision = 0` stubs; the membership domain's own echo supersedes them with the
     * authoritative revision.
     */
    private suspend fun applyCollections(
        bookId: BookId,
        collectionIds: List<String>,
    ) {
        val now = currentEpochMilliseconds()
        val current = collectionBookDao.liveNormalCollectionIdsForBook(bookId.value).toSet()
        val target = collectionIds.toSet()
        for (collectionId in current - target) {
            collectionBookDao.tombstone(
                collectionId = collectionId,
                bookId = bookId.value,
                deletedAt = now,
                revision = 0,
            )
        }
        for (collectionId in target - current) {
            collectionBookDao.upsert(
                CollectionBookEntity(
                    collectionId = collectionId,
                    bookId = bookId.value,
                    syncId = Uuid.random().toString(),
                    createdAt = now,
                    revision = 0,
                    deletedAt = null,
                ),
            )
        }
        systemMembership.reconcileLocally([bookId.value], now)
    }

    /**
     * Clear the book's cover pointer so the UI hides it immediately — mirrors the end state
     * `BookMirrorApply` reaches for a cover-removal echo (cover hash and local-presence marker both
     * nulled). The on-disk file is left untouched: the echo (or the cover reconciler) self-heals it,
     * so a rolled-back optimistic write never strands a book with a deleted file and no re-download
     * trigger.
     */
    private suspend fun applyDeleteCover(bookId: BookId) {
        val existing = bookDao.getById(bookId) ?: return
        bookDao.upsert(existing.copy(coverHash = null, coverDownloadedAt = null))
    }

    /** Bootstrap a minimal contributor row when it hasn't synced yet, so the junction FK holds. */
    private suspend fun contributorEnsureExists(
        id: ContributorId,
        name: String,
    ) {
        if (contributorDao.getById(id.value) != null) return
        val now = Timestamp(currentEpochMilliseconds())
        contributorDao.upsert(
            ContributorEntity(
                id = id,
                name = name,
                sortName = null,
                description = null,
                imagePath = null,
                revision = 0,
                deletedAt = null,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    /** Bootstrap a minimal series row when it hasn't synced yet, so the junction FK holds. */
    private suspend fun seriesEnsureExists(
        id: SeriesId,
        name: String,
    ) {
        if (seriesDao.getById(id.value) != null) return
        val now = Timestamp(currentEpochMilliseconds())
        seriesDao.upsert(
            SeriesEntity(
                id = id,
                name = name,
                description = null,
                revision = 0,
                deletedAt = null,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }
}

/**
 * The scalar [BookField]s this patch edits — a non-null scalar means the user set it.
 *
 * Mirrors `BookServiceImpl.applyPatch` so the client's optimistic provenance matches what the server
 * records. "Narrated by AI" is an answer to who narrates, so it counts as an edit of the narrators. Other contributor and
 * series provenance is set by their own mutations.
 */
private fun BookUpdate.editedFields(): Set<BookField> =
    buildSet {
        if (title != null) add(BookField.TITLE)
        if (subtitle != null) add(BookField.SUBTITLE)
        if (description != null) add(BookField.DESCRIPTION)
        if (narratedByAi != null) add(BookField.NARRATORS)
    }

/**
 * Overlays [FieldSourceKind.USER] provenance for [fields] onto this map, stamped now — the client's
 * optimistic mirror of the server's user stamp. The server value overwrites it on echo, so the exact
 * timestamp is not load-bearing.
 */
private fun Map<BookField, FieldProvenance>.stampUser(fields: Set<BookField>): Map<BookField, FieldProvenance> {
    if (fields.isEmpty()) return this
    val now = currentEpochMilliseconds()
    return this + fields.associateWith { FieldProvenance(FieldSourceKind.USER, at = now) }
}
