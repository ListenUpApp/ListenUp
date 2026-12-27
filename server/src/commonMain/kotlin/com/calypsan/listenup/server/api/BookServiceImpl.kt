package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.BookService
import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookGenreInput
import com.calypsan.listenup.api.dto.BookSeriesInput
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.ChapterInput
import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.api.dto.partOpeningOver
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.LibraryWriteError
import com.calypsan.listenup.api.error.SyncError
import com.calypsan.listenup.server.services.BookDeleter
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.flatMap
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.TierLabelLimits
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.api.sync.BookSeriesPayload
import com.calypsan.listenup.api.sync.ChapterSource
import com.calypsan.listenup.api.error.CoverError
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.organize.OrganizeOnEditRelocator
import com.calypsan.listenup.server.auth.PermissionPolicy
import com.calypsan.listenup.api.sync.CoverSource
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.server.cover.CoverImageStore
import com.calypsan.listenup.server.cover.CoverInfo
import com.calypsan.listenup.server.cover.CoverStorage
import com.calypsan.listenup.server.db.sqldelight.TransactionLocal
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.isUnresolvedVirtualVoice
import com.calypsan.listenup.server.services.isVirtualVoiceNarrator
import com.calypsan.listenup.server.sidecar.SidecarWriter
import com.calypsan.listenup.server.services.BookWriteExtras
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.services.contributorDedupKey
import com.calypsan.listenup.server.services.isNarrator
import com.calypsan.listenup.server.services.normalizeForDedup
import kotlinx.coroutines.withContext
import com.calypsan.listenup.server.auth.requirePermission
import com.calypsan.listenup.server.auth.requireAdmin

private const val MAX_CONTRIBUTORS_PER_BOOK = 200
private const val MAX_SERIES_PER_BOOK = 200
private const val MAX_GENRES_PER_BOOK = 200
private const val MAX_CHAPTERS_PER_BOOK = 5000

/**
 * Thin [BookService] implementation. The work lives in [BookRepository]; this
 * class translates between the wire contract and the repository's public API.
 *
 * Every metadata edit takes the same path, [editBook]: the patch is applied to the live book and written back in
 * one transaction, so an edit never overwrites a change that landed since the book was read, and a write that
 * fails leaves nothing behind. [updateBook] patches field by field (null means "don't touch").
 *
 * [setBookContributors] and [setBookSeries] first resolve each input row to a stable child id, creating the
 * missing ones. That happens before the patch, because creating a child is a syncable write of its own; a child
 * created for an edit that then fails stays, unlinked. List position carries on the list index:
 * `BookRepository` stamps `ordinal` from it, so callers sort by [BookSeriesInput.position] before mapping to the
 * wire payload.
 *
 * [deleteBookCover] is a content edit (gated on `canEdit` like the other
 * mutations) and the one mutation that touches the filesystem.
 * It resolves the cover file path via [BookRepository.coverInfo] up front,
 * nullifies the book's cover columns in one transaction (the
 * revision-bump and change-bus fire atomically with the row update), then
 * delegates the file delete to [CoverStorage] **after** the transaction
 * commits — the DB row is the source of truth, and a flaky filesystem can't
 * roll back a successful nullify. Embedded covers carry no file of their own
 * (the artwork lives inside the audio file), so the post-commit delete is a
 * no-op for them.
 *
 * [getBook] is gated through [BookAccessPolicy]: the authenticated caller is
 * resolved from [principal] (never from request fields — prevents spoofing),
 * and a book the caller can't reach is reported as `SyncError.NotFound`, the
 * same shape as an absent book, so the gate never leaks the existence of a
 * book in a collection the caller can't see. Route handlers call [copyWith] to
 * bind each request to the authenticated [UserPrincipal][com.calypsan.listenup.server.auth.UserPrincipal];
 * the Koin singleton carries an unscoped placeholder that throws on
 * [PrincipalProvider.current] to catch misuse early.
 */
internal class BookServiceImpl(
    private val repo: BookRepository,
    private val contributorRepo: ContributorRepository,
    private val seriesRepo: SeriesRepository,
    private val coverStorage: CoverStorage,
    private val genreRepo: com.calypsan.listenup.server.services.GenreRepository,
    private val accessPolicy: BookAccessPolicy,
    private val permissionPolicy: PermissionPolicy,
    private val principal: PrincipalProvider,
    private val coverImageStore: CoverImageStore? = null,
    private val sidecarWriter: SidecarWriter? = null,
    private val organizeRelocator: OrganizeOnEditRelocator? = null,
    private val bookDeleter: BookDeleter? = null,
) : BookService {
    /** The signed-in editor's user id, recorded on every hand-edit stamp; null only for an unbound principal. */
    private fun editorId(): String? = principal.current()?.run { userId.value }

    override suspend fun getBook(id: BookId): AppResult<BookSyncPayload> {
        val p =
            principal.current()
                ?: return AppResult.Failure(SyncError.NotFound(domain = "book", entityId = id.value))
        val payload =
            repo.findById(id)
                ?: return AppResult.Failure(SyncError.NotFound(domain = "book", entityId = id.value))
        if (!accessPolicy.canAccess(p.userId.value, p.role, id.value)) {
            // Report a denied book as absent — never leak its existence.
            return AppResult.Failure(SyncError.NotFound(domain = "book", entityId = id.value))
        }
        return AppResult.Success(payload)
    }

    /**
     * Returns the [AppError] denial when the caller lacks the `canEdit` permission, or null when
     * the edit is allowed. Exposed as `internal` so the cover-upload route can gate before buffering
     * the multipart body — `setBookCover` also re-gates internally as defense-in-depth, and that inner
     * gate additionally requires the caller to be able to see the book.
     */
    internal suspend fun checkCanEdit(): AppError? =
        principal.requirePermission(permissionPolicy, Permission.EDIT_METADATA)

    /** Returns a copy scoped to the given [principal]. Route handlers call this per-request. */
    fun copyWith(principal: PrincipalProvider): BookServiceImpl =
        BookServiceImpl(
            repo = repo,
            contributorRepo = contributorRepo,
            seriesRepo = seriesRepo,
            coverStorage = coverStorage,
            genreRepo = genreRepo,
            accessPolicy = accessPolicy,
            permissionPolicy = permissionPolicy,
            principal = principal,
            coverImageStore = coverImageStore,
            sidecarWriter = sidecarWriter,
            organizeRelocator = organizeRelocator,
            bookDeleter = bookDeleter,
        )

    /**
     * The gate every content mutation runs: the caller must hold `canEdit` **and** be able to
     * see the book. `canEdit` defaults to true for every account, so it is a permission, not an
     * access decision — without the visibility half, a member could rewrite (and delete the
     * cover of) a book they cannot see, and probe which ids exist from the reply.
     *
     * An access denial is reported as [BookError.NotFound], identical to the absent-book answer
     * the same method already returns, so the two are indistinguishable to the caller.
     * Returns null when the edit is permitted; the denial to surface otherwise.
     */
    private suspend fun requireEditableBook(id: BookId): AppError? {
        principal.requirePermission(permissionPolicy, Permission.EDIT_METADATA)?.let { return it }
        val p = principal.current() ?: return AuthError.PermissionDenied()
        if (!accessPolicy.canAccess(p.userId.value, p.role, id.value)) {
            return BookError.NotFound(debugInfo = "bookId=${id.value}")
        }
        return null
    }

    /**
     * Deletes the book's directory and everything in it, then tombstones the row — see
     * [BookService.deleteBook] for the contract and [BookDeleter] for the guards.
     *
     * Admin-gated here, before [BookDeleter] is reached, so a non-admin request never touches the
     * filesystem at all. A container wired without [bookDeleter] (a books slice loaded without the
     * library-write slice) reports the capability as unavailable rather than pretending to delete.
     */
    override suspend fun deleteBook(id: BookId): AppResult<Unit> {
        principal.requireAdmin()?.let { return AppResult.Failure(it) }
        val deleter =
            bookDeleter
                ?: return AppResult.Failure(
                    LibraryWriteError.Unavailable(debugInfo = "BookDeleter not wired — library-write slice absent"),
                )
        return deleter.delete(id)
    }

    /**
     * The one path a metadata edit takes, once its gate has passed: [patchBook], then the follow-ups an edit
     * owes. The book's `listenup.json` is scheduled for a rewrite, and when the edited fields are part of the
     * folder's name ([movesFolder]) the organizer replans the folder, judging by the book as [patch] saw it.
     */
    private suspend fun editBook(
        id: BookId,
        movesFolder: Boolean = false,
        extras: BookWriteExtras = BookWriteExtras(),
        patch: (BookSyncPayload) -> BookSyncPayload,
    ): AppResult<Unit> =
        patchBook(id, extras, patch).map { before ->
            sidecarWriter?.markDirty(id.value)
            if (movesFolder) organizeRelocator?.onBookEdited(id, before)
        }

    /**
     * Applies [patch] to the live book and writes it back in one transaction, with [extras] in force. Returns the
     * book as [patch] saw it. [patch] refuses the edit by throwing [EditRefused], which undoes the transaction
     * and becomes the answer; it runs inside the transaction, so it must not suspend or have side effects.
     */
    private suspend fun patchBook(
        id: BookId,
        extras: BookWriteExtras = BookWriteExtras(),
        patch: (BookSyncPayload) -> BookSyncPayload,
    ): AppResult<BookSyncPayload> =
        try {
            withContext(TransactionLocal(extras)) { repo.patchLive(id, patch = patch) }
                .flatMap { written -> written?.let { AppResult.Success(it.first) } ?: bookNotFound(id) }
        } catch (refused: EditRefused) {
            AppResult.Failure(refused.error)
        }

    override suspend fun updateBook(
        id: BookId,
        patch: BookUpdate,
    ): AppResult<Unit> {
        requireEditableBook(id)?.let { return AppResult.Failure(it) }
        val editor = editorId()
        // The added date is stored as createdAt, which only this override writes: a rescan carries a
        // placeholder createdAt and must not move it.
        return editBook(id, movesFolder = true, extras = BookWriteExtras(createdAtOverride = patch.addedAt)) { book ->
            book.applyPatch(patch, editor)
        }
    }

    override suspend fun setBookContributors(
        id: BookId,
        contributors: List<BookContributorInput>,
    ): AppResult<Unit> {
        requireEditableBook(id)?.let { return AppResult.Failure(it) }
        if (contributors.size > MAX_CONTRIBUTORS_PER_BOOK) {
            return AppResult.Failure(
                BookError.InvalidInput(
                    debugInfo = "contributors: size ${contributors.size} exceeds max $MAX_CONTRIBUTORS_PER_BOOK",
                ),
            )
        }
        // Resolving the AI voice's name brings its contributor back, which a book that AI reads has no use for.
        val isReadByAi = repo.findById(id)?.narratedByAi == true
        val sorted =
            contributors
                .filterNot { isReadByAi && it.isUnresolvedVirtualVoice }
                .sortedBy { it.position }
        // Resolve every id-less contributor in ONE bulk SELECT (creating the missing rows through the
        // same resolveOrCreate the scanner uses), then look each input's id up by its dedup key —
        // identical ids, order, duplicate-collapse, and sync events to the prior per-item path.
        val resolvedByKey = contributorRepo.resolveOrCreateAll(sorted.filter { it.id == null }.map { it.name to null })
        val resolved =
            sorted.map { input ->
                val resolvedId =
                    input.id?.value
                        ?: resolvedByKey.getValue(contributorDedupKey(input.name, null)).value
                BookContributorPayload(
                    id = resolvedId,
                    name = input.name,
                    sortName = null,
                    role = input.role,
                    creditedAs = input.creditedAs,
                )
            }
        val voices = contributorRepo.virtualVoicesAmong(resolved.filter { it.isNarrator }.map { it.id })
        val editor = editorId()
        return editBook(id, movesFolder = true) { book ->
            // An edit made before the book was marked still lists the AI voice, which names nobody.
            val credits =
                if (book.narratedByAi) {
                    resolved.filterNot { it.isVirtualVoiceNarrator || (it.isNarrator && it.id in voices) }
                } else {
                    resolved
                }
            book.copy(
                contributors = credits,
                // Naming a narrator says a person reads the book after all.
                narratedByAi = book.narratedByAi && credits.none { it.isNarrator },
                // USER provenance keeps an edit through a rescan. Only the credits that changed get it: every save
                // sends the whole list, and a changed author says nothing about the narrators.
                fieldProvenance = book.fieldProvenance.stampUser(changedCredits(book.contributors, credits), editor),
            )
        }
    }

    override suspend fun setBookChapters(
        id: BookId,
        chapters: List<ChapterInput>,
    ): AppResult<Unit> {
        requireEditableBook(id)?.let { return AppResult.Failure(it) }
        if (chapters.size > MAX_CHAPTERS_PER_BOOK) {
            return AppResult.Failure(
                BookError.InvalidInput(
                    debugInfo = "chapters: size ${chapters.size} exceeds max $MAX_CHAPTERS_PER_BOOK",
                ),
            )
        }
        return editBook(id) { book ->
            validateChapterSet(chapters, book.totalDuration)?.let { throw EditRefused(it) }
            val stored = book.chapters.associate { it.id to it.partOpening }
            book.copy(chapters = chapters.map { it.toPayload(stored) }, chapterSource = ChapterSource.USER)
        }
    }

    override suspend fun setBookTierLabels(
        id: BookId,
        bookTierLabel: String?,
        partTierLabel: String?,
    ): AppResult<Unit> {
        requireEditableBook(id)?.let { return AppResult.Failure(it) }
        validateTierLabel("bookTierLabel", bookTierLabel)?.let { return AppResult.Failure(it) }
        validateTierLabel("partTierLabel", partTierLabel)?.let { return AppResult.Failure(it) }
        // No aggregate write touches the tier columns, which is what keeps them through a rescan. This writes just
        // those two, so there is no other edit it could overwrite; it fails only for a book that is gone.
        return when (repo.setTierLabels(id, bookTierLabel, partTierLabel)) {
            is AppResult.Success -> {
                sidecarWriter?.markDirty(id.value)
                AppResult.Success(Unit)
            }

            is AppResult.Failure -> {
                bookNotFound(id)
            }
        }
    }

    /**
     * Shape check for one tier name. Null is valid — it means the tier is unnamed. Blank is not:
     * the editor normalizes a cleared field to null before sending, so blank arriving here is a
     * caller bug, and storing it would leave a tier that claims a name and renders as nothing.
     */
    private fun validateTierLabel(
        field: String,
        label: String?,
    ): AppError? {
        if (label == null) return null
        if (label.isBlank()) {
            return BookError.InvalidInput(debugInfo = "$field must be null rather than blank")
        }
        if (label.length > TierLabelLimits.MAX_LENGTH) {
            return BookError.InvalidInput(
                debugInfo = "$field: length ${label.length} exceeds max ${TierLabelLimits.MAX_LENGTH}",
            )
        }
        return null
    }

    /** Set-level invariants (per-row shape is already checked by ChapterInput.init). Null = valid. */
    private fun validateChapterSet(
        chapters: List<ChapterInput>,
        bookDurationMs: Long,
    ): AppError? {
        if (chapters.isEmpty()) return null
        val starts = chapters.map { it.startTime }
        if (starts != starts.sorted() || starts.toSet().size != starts.size) {
            return BookError.InvalidInput(debugInfo = "chapter starts must be strictly increasing")
        }
        if (chapters.any { it.startTime >= bookDurationMs }) {
            return BookError.InvalidInput(debugInfo = "chapter start beyond book duration")
        }
        return null
    }

    override suspend fun setBookSeries(
        id: BookId,
        series: List<BookSeriesInput>,
    ): AppResult<Unit> {
        requireEditableBook(id)?.let { return AppResult.Failure(it) }
        if (series.size > MAX_SERIES_PER_BOOK) {
            return AppResult.Failure(
                BookError.InvalidInput(
                    debugInfo = "series: size ${series.size} exceeds max $MAX_SERIES_PER_BOOK",
                ),
            )
        }
        val sorted = series.sortedWith(compareBy(nullsLast()) { it.position })
        // Resolve every id-less series in ONE bulk SELECT, then look each input's id up by its
        // normalized key — identical ids, order, and sync events to the prior per-item path.
        val resolvedByKey = seriesRepo.resolveOrCreateAll(sorted.filter { it.id == null }.map { it.name })
        val resolved =
            sorted.map { input ->
                val resolvedId =
                    input.id?.value
                        ?: resolvedByKey.getValue(normalizeForDedup(input.name)).value
                BookSeriesPayload(
                    id = resolvedId,
                    name = input.name,
                    // No conversion left to do: the input has always been a Double and the payload
                    // is one now. The `?.toString()` that used to sit here rendered a number as
                    // text purely so the column could hold it, and every reader cast it straight
                    // back — a round trip that could only lose precision, never add anything.
                    sequence = input.position,
                )
            }
        // Record USER provenance for SERIES so a later rescan preserves this edit (the merge in
        // BookRepository skips replaceSeries while the field out-ranks a scan).
        val editor = editorId()
        return editBook(id, movesFolder = true) { book ->
            book.copy(
                series = resolved,
                fieldProvenance = book.fieldProvenance.stampUser(setOf(BookField.SERIES), editor),
            )
        }
    }

    override suspend fun setBookGenres(
        id: BookId,
        genres: List<BookGenreInput>,
    ): AppResult<Unit> {
        requireEditableBook(id)?.let { return AppResult.Failure(it) }
        if (genres.size > MAX_GENRES_PER_BOOK) {
            return AppResult.Failure(
                BookError.InvalidInput(
                    debugInfo = "genres: size ${genres.size} exceeds max $MAX_GENRES_PER_BOOK",
                ),
            )
        }
        val genreIds = genres.map { it.genreId.value }
        val editor = editorId()
        return editBook(id, extras = BookWriteExtras(genreIds = genreIds)) { book ->
            // Only live genres can be linked; the first unknown one, in input order, is the answer.
            val liveIds = genreRepo.liveIdsInTransaction(genreIds)
            genreIds.firstOrNull { it !in liveIds }?.let { unknown ->
                throw EditRefused(BookError.InvalidInput(debugInfo = "unknownGenre=$unknown"))
            }
            // The links ride along in `extras`. The stamp is what keeps a rescan from putting the file's genres back.
            book.copy(fieldProvenance = book.fieldProvenance.stampUser(setOf(BookField.GENRES), editor))
        }
    }

    /**
     * Validates and stores [bytes] as the book's managed cover, then records the path + hash in
     * [BookRepository.setManagedCover] with [CoverSource.UPLOADED].
     *
     * Gated on [requirePermission] — only ROOT/ADMIN or a MEMBER with the `canEdit` flag may
     * upload a cover. Returns [AppResult.Failure] with [AuthError.PermissionDenied] when denied.
     *
     * The stored relative path follows the shape `covers/<bookId>.<ext>` (e.g. `covers/abc123.png`),
     * which matches the sandbox the cover-serving route resolves under [homeDir].
     *
     * Note: this method is **not** on the [BookService] @Rpc interface — cover bytes are binary,
     * so the upload goes through a dedicated multipart REST route rather than the RPC surface.
     *
     * @throws IllegalStateException when [coverImageStore] is not wired (library not configured).
     */
    internal suspend fun setBookCover(
        id: BookId,
        bytes: ByteArray,
        contentType: String,
    ): AppResult<Unit> {
        requireEditableBook(id)?.let { return AppResult.Failure(it) }
        val store = coverImageStore ?: error("CoverImageStore not wired — library must be configured")
        val stored = store.store.store(id.value, bytes, contentType)
        // Derive the repo-relative path from the stored absolute path's filename only.
        // stored.path lives under homeDir/covers/<bookId>.<ext>; the repo stores covers/<filename>.
        val relPath = "covers/${stored.path.name}"
        return repo.setManagedCover(
            id = id,
            relPath = relPath,
            hash = stored.sha256,
            source = CoverSource.UPLOADED,
            provenance = FieldProvenance(FieldSourceKind.USER, at = currentEpochMilliseconds(), by = editorId()),
        )
    }

    override suspend fun deleteBookCover(id: BookId): AppResult<Unit> {
        requireEditableBook(id)?.let { return AppResult.Failure(it) }
        // Validate the book exists and has a cover before touching anything.
        // Read the payload first to determine the cover source (authoritative) and
        // whether the cover is managed (UPLOADED/ENRICHED) or filesystem-side.
        val current = repo.findById(id) ?: return bookNotFound(id)
        val currentCover =
            current.cover
                ?: return AppResult.Failure(CoverError.NotPresent(debugInfo = "bookId=${id.value}"))

        val coverSource = currentCover.source
        // Managed covers live in $LISTENUP_HOME/covers/ — determined by cover source,
        // not by whether coverInfo() resolves (which depends on homeDir being configured).
        val isManagedCover = coverSource == CoverSource.UPLOADED || coverSource == CoverSource.ENRICHED

        // Resolve the filesystem path for non-managed covers BEFORE the transaction.
        // Embedded covers have no standalone file; Filesystem covers do.
        val filesystemPath =
            ifOrNull(!isManagedCover) {
                (repo.coverInfo(id) as? CoverInfo.Filesystem)?.path
            }
        // The managed file the row names — `covers/<bookId>.<ext>`, or a matched cover's content-named
        // `covers/<bookId>-<sha>.<ext>` (decision D1) — resolved before the row forgets it.
        val managedKey =
            ifOrNull(isManagedCover) {
                (repo.coverInfo(id) as? CoverInfo.Managed)?.run { path.name.substringBeforeLast('.') }
            }

        val result: AppResult<Unit> =
            if (isManagedCover) {
                // Managed covers (UPLOADED, ENRICHED): use clearManagedCover which bypasses
                // the sticky-upload guard in writePayload — the guard prevents re-scan from
                // clobbering a user-uploaded cover, but an explicit delete must always win.
                repo.clearManagedCover(id)
            } else {
                // Filesystem / Embedded covers: writing cover = null clears the source column.
                patchBook(id) { it.copy(cover = null) }.map { }
            }
        if (result is AppResult.Success) {
            // Delete the standalone file — after the DB commit so a failed file delete
            // never rolls back a successful nullify.
            if (filesystemPath != null) {
                coverStorage.delete(filesystemPath)
            }
            // Remove the managed file the row named from $LISTENUP_HOME/covers/ — ImageStore.delete probes
            // all extensions (jpg, png, webp). A file it couldn't resolve is left to the orphan sweep.
            if (managedKey != null) {
                coverImageStore?.run { store.delete(managedKey) }
            }
        }
        return result
    }
}

/**
 * Constructs a [BookService] backed by [BookServiceImpl]. Public so cross-module
 * test harnesses (e.g. `:app:sharedLogic:jvmTest`'s `WithClientSyncEngineAgainstServer`)
 * can build the service without depending on the Koin graph or piercing the
 * `internal` access on [BookServiceImpl]. Production wiring continues to construct
 * the impl directly inside the books Koin module.
 */
fun createBookService(
    repo: BookRepository,
    contributorRepo: ContributorRepository,
    seriesRepo: SeriesRepository,
    coverStorage: CoverStorage,
    sql: com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase,
    driver: app.cash.sqldelight.db.SqlDriver,
    genreRepo: com.calypsan.listenup.server.services.GenreRepository,
    principal: PrincipalProvider =
        PrincipalProvider { error("Unscoped BookService — call bookServiceScopedTo at the route") },
): BookService =
    BookServiceImpl(
        repo = repo,
        contributorRepo = contributorRepo,
        seriesRepo = seriesRepo,
        coverStorage = coverStorage,
        genreRepo = genreRepo,
        accessPolicy = BookAccessPolicy(db = sql, driver = driver),
        permissionPolicy = PermissionPolicy(sql),
        principal = principal,
    )

/**
 * Scopes a [BookService] built by [createBookService] to [principal] for one request.
 * Public so cross-module test harnesses can bind the authenticated caller without
 * piercing the `internal` access on [BookServiceImpl] or its [BookServiceImpl.copyWith].
 * Production wiring calls [BookServiceImpl.copyWith] directly in the RPC route.
 */
fun bookServiceScopedTo(
    service: BookService,
    principal: PrincipalProvider,
): BookService = (service as BookServiceImpl).copyWith(principal)

/** Thrown by an edit's patch to refuse the edit with [error]: leaving the transaction this way undoes it. */
private class EditRefused(
    val error: AppError,
) : Exception(error.message)

private fun bookNotFound(id: BookId): AppResult.Failure =
    AppResult.Failure(BookError.NotFound(debugInfo = "bookId=${id.value}"))

/**
 * Overlays [FieldSourceKind.USER] provenance for [fields] onto this map, stamped at the current wall
 * clock. A hand edit is the top tier, so this pins the field against any later rescan or provider
 * apply (per the tier rule in `BookRepository.mergeByProvenance`); the max-tier union makes it sticky.
 * [by] is the editor's user id — Match details shows "Edited by you".
 */
internal fun Map<BookField, FieldProvenance>.stampUser(
    fields: Set<BookField>,
    by: String?,
): Map<BookField, FieldProvenance> {
    if (fields.isEmpty()) return this
    val now = currentEpochMilliseconds()
    return this + fields.associateWith { FieldProvenance(FieldSourceKind.USER, at = now, by = by) }
}

/**
 * Which of the narrators and the other credits differ between [stored] and [edited], their order included. An editor
 * lists each person once with all their roles, so the order that alone gives is no edit.
 */
private fun changedCredits(
    stored: List<BookContributorPayload>,
    edited: List<BookContributorPayload>,
): Set<BookField> {
    // As the aggregate write stores them: one row for each person and role.
    fun List<BookContributorPayload>.credits() =
        distinctBy { it.id to it.role }
            .partition { it.isNarrator }
            .let { [narrators, others] ->
                narrators.map { Triple(it.id, it.role, it.creditedAs) } to
                    others.map { Triple(it.id, it.role, it.creditedAs) }
            }
    val people = stored.map { it.id }.distinct()
    val [storedNarrators, storedOthers] = stored.credits()
    val [regroupedNarrators, regroupedOthers] = stored.sortedBy { people.indexOf(it.id) }.credits()
    val [editedNarrators, editedOthers] = edited.credits()
    return buildSet {
        if (editedOthers != storedOthers && editedOthers != regroupedOthers) add(BookField.AUTHORS)
        if (editedNarrators != storedNarrators && editedNarrators != regroupedNarrators) add(BookField.NARRATORS)
    }
}

private fun BookSyncPayload.applyPatch(
    patch: BookUpdate,
    editorId: String?,
): BookSyncPayload =
    copy(
        title = patch.title ?: title,
        sortTitle = patch.sortTitle ?: sortTitle,
        subtitle = patch.subtitle ?: subtitle,
        description = patch.description ?: description,
        publisher = patch.publisher ?: publisher,
        publishYear = patch.publishYear ?: publishYear,
        language = patch.language ?: language,
        isbn = patch.isbn ?: isbn,
        asin = patch.asin ?: asin,
        abridged = patch.abridged ?: abridged,
        // The aggregate write takes the narrators off a book that AI reads.
        narratedByAi = patch.narratedByAi ?: narratedByAi,
        // The added date is stored as createdAt; null leaves it untouched. The DB write is gated by
        // BookWriteExtras.createdAtOverride in writePayload so only this edit path can move it.
        createdAt = patch.addedAt ?: createdAt,
        // Record USER provenance so a later rescan preserves these hand-edits instead of re-deriving
        // them from the files. Each edited scalar is stamped USER (top tier); the max-tier union in
        // BookRepository keeps it protected from then on.
        fieldProvenance =
            fieldProvenance.stampUser(
                fields =
                    buildSet {
                        if (patch.title != null) add(BookField.TITLE)
                        if (patch.sortTitle != null) add(BookField.SORT_TITLE)
                        if (patch.subtitle != null) add(BookField.SUBTITLE)
                        if (patch.description != null) add(BookField.DESCRIPTION)
                        if (patch.publisher != null) add(BookField.PUBLISHER)
                        if (patch.publishYear != null) add(BookField.PUBLISH_YEAR)
                        if (patch.language != null) add(BookField.LANGUAGE)
                        if (patch.isbn != null) add(BookField.ISBN)
                        if (patch.asin != null) add(BookField.ASIN)
                        if (patch.abridged != null) add(BookField.ABRIDGED)
                        if (patch.narratedByAi != null) add(BookField.NARRATORS)
                    },
                by = editorId,
            ),
    )

/** This chapter as the book stores it, over the [PartOpening]s it has [stored] by chapter id. */
private fun ChapterInput.toPayload(stored: Map<String, PartOpening>): BookChapterPayload =
    BookChapterPayload(
        id = id,
        title = title,
        duration = duration,
        startTime = startTime,
        partTitle = partTitle,
        bookTitle = bookTitle,
        partOpening = partOpeningOver(stored),
    )
