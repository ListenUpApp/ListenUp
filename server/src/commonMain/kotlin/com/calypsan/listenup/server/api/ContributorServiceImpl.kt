package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.ContributorService
import com.calypsan.listenup.api.dto.ContributorUpdate
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.image.contentVersionOf
import com.calypsan.listenup.api.dto.image.isFor
import com.calypsan.listenup.api.dto.image.validate
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.ContributorField
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.api.error.ContributorError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.api.sync.ContributorSyncPayload
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.domain.AiNarration
import com.calypsan.listenup.server.auth.OpenRead
import com.calypsan.listenup.server.media.isManagedImagePath
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.PermissionPolicy
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction as sqlTransaction
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.liveBooksNarratedBy
import com.calypsan.listenup.server.auth.requirePermission
import com.calypsan.listenup.server.services.isNarrator
import com.calypsan.listenup.server.sidecar.SidecarWriter

private val log = loggerFor<ContributorServiceImpl>()

/**
 * Thin [ContributorService] implementation.
 *
 * Translates read requests and user-edit mutations for contributor entities from
 * the wire contract to repository calls.
 *
 * [updateContributor] reads the current row, applies the patch field-by-field
 * (`null` means "don't touch"), and writes it back through the syncable substrate
 * so the revision bumps and the change-bus fires uniformly. The read-then-write
 * runs inside one [suspendTransaction] so concurrent edits can't interleave.
 *
 * [deleteContributor] hard-deletes the junction rows linking the contributor to
 * every book (the canonical mass-removal idiom for many-to-many catalogues), then
 * re-upserts each affected book with the contributor stripped — which bumps each
 * book's revision and publishes the resulting `Updated` events so clients see
 * the contributor disappear from book detail views — and finally soft-deletes
 * the contributor itself.
 *
 * [mergeContributors] folds the [source] contributor into [target]: re-links
 * every `book_contributors` row from source to target while capturing the
 * source's display name into the previously-NULL `credited_as` column (books
 * that already had an explicit override keep it), re-upserts each affected book
 * to bump its revision and publish a `book.Updated` event, transfers source's
 * pre-existing aliases to target's alias set (case-insensitive dedup, target's
 * own name excluded — source's NAME is never manufactured into an alias, since
 * aliases are user-curated facts only), and finally soft-deletes the source
 * while recording the server-only `merged_into` redirect on its row.
 *
 * [unmergeContributor] is the inverse of [mergeContributors]: splits a single
 * alias back into its own fresh contributor row. Resolves-or-creates a contributor
 * whose canonical name IS the alias (dedup-aware via [ContributorRepository.resolveOrCreate]
 * — a pre-existing live row for that normalized name is reused rather than blind-inserted,
 * which would violate the `normalized_name` unique index), re-links only the
 * `book_contributors` rows whose `credited_as` matches the alias and clears
 * that column (the new contributor's canonical name covers it now), re-upserts
 * each affected book to bump revision and publish `book.Updated`, then removes
 * the alias from the target. Returns the new contributor's id so callers can
 * navigate to it.
 *
 * The server keeps no search index (migration V55 dropped them all), so no write here
 * reindexes anything.
 *
 * **Transaction model.** [mergeContributors], [unmergeContributor] and [deleteContributor]
 * are **not** one transaction. Each keeps its snapshot + junction relink/delete in a single
 * [sqlTransaction] (the generated `bookContributorsQueries`); the contributor and book
 * upserts around it are separate writes through the syncable substrate, each atomic on its
 * own. A failure part-way returns the error with the earlier writes already committed.
 * Unmerge's contributor creation is dedup-aware (see above), so re-running it after a partial
 * failure reuses the existing row instead of colliding on `normalized_name`.
 *
 * [getContributor] (contributor metadata) is open to any authenticated user.
 * Edits ([updateContributor]) are gated on [Permission.EDIT_METADATA]; merge, unmerge, delete and what an
 * AI voice's contributor offers ([mergeContributors], [unmergeContributor], [deleteContributor],
 * [countVirtualVoiceBooks], [markVirtualVoiceBooks]) on
 * [Permission.CURATE_LIBRARY] — both via [permissionPolicy]: ROOT/ADMIN pass implicitly, a MEMBER
 * passes iff their flag is set (fresh DB lookup per call). The authenticated caller is
 * resolved from [principal] — route handlers call [copyWith] to bind it per-request; the
 * Koin singleton carries an unscoped placeholder that yields no principal, so an absent
 * principal on a mutation is a wiring bug and is denied.
 */
internal class ContributorServiceImpl(
    private val contributorRepo: ContributorRepository,
    private val bookRepo: BookRepository,
    private val sqlDb: ListenUpDatabase,
    private val permissionPolicy: PermissionPolicy = PermissionPolicy(sqlDb),
    private val principal: PrincipalProvider = PrincipalProvider.None,
    private val sidecarWriter: SidecarWriter? = null,
) : ContributorService {
    /**
     * Returns the [AppError] denial when the caller lacks the edit-metadata permission, or null when
     * the edit is allowed. Exposed as `internal` so the image-upload route can gate before reading the
     * multipart body; the update the route then makes re-gates internally as defense-in-depth.
     */
    internal suspend fun checkCanEdit(): AppError? =
        principal.requirePermission(permissionPolicy, Permission.EDIT_METADATA)

    /** Returns a copy scoped to the given [principal]. Route handlers call this per-request. */
    fun copyWith(principal: PrincipalProvider): ContributorServiceImpl =
        ContributorServiceImpl(
            contributorRepo = contributorRepo,
            bookRepo = bookRepo,
            sqlDb = sqlDb,
            permissionPolicy = permissionPolicy,
            principal = principal,
            sidecarWriter = sidecarWriter,
        )

    @OpenRead(reason = "every member already receives every contributor row through sync")
    override suspend fun getContributor(id: ContributorId): AppResult<ContributorSyncPayload?> =
        AppResult.Success(contributorRepo.findById(id.value))

    override suspend fun updateContributor(
        id: ContributorId,
        patch: ContributorUpdate,
    ): AppResult<Unit> {
        principal.requirePermission(permissionPolicy, Permission.EDIT_METADATA)?.let { return AppResult.Failure(it) }
        patch.imageFrame?.validate()?.let { return AppResult.Failure(it) }
        val photoPath = patch.imagePath
        if (photoPath != null && !isManagedImagePath("contributors", photoPath)) {
            return AppResult.Failure(ValidationError(message = "Choose a photo to upload.", field = "imagePath"))
        }
        val editorId = principal.current()?.run { userId.value }
        return when (
            val patched =
                contributorRepo.patchLive(id) { current ->
                    current.applyPatch(patch).let { applied ->
                        logDroppedFrame(id, patch, applied)
                        applied.copy(
                            fieldProvenance =
                                applied.fieldProvenance.stampUser(
                                    patch.touchedFields(photoFrameChanged = applied.imageFrame != current.imageFrame),
                                    editorId,
                                ),
                        )
                    }
                }
        ) {
            is AppResult.Failure -> AppResult.Failure(patched.error)
            is AppResult.Success -> if (patched.data == null) contributorNotFound(id) else AppResult.Success(Unit)
        }
    }

    override suspend fun mergeContributors(
        source: ContributorId,
        target: ContributorId,
    ): AppResult<Unit> {
        principal.requirePermission(permissionPolicy, Permission.CURATE_LIBRARY)?.let { return AppResult.Failure(it) }
        if (source.value == target.value) {
            return AppResult.Failure(ContributorError.MergeSelfTarget())
        }
        val result = mergeCore(source, target)
        return result
    }

    /**
     * The merge write sequence. Read-consistency checks and the aggregate
     * writes run sequentially over the single SQLDelight connection; the snapshot + junction
     * relink are the one pair that must commit together, kept in a single SQLDelight
     * [sqlTransaction]. Whole-flow atomicity is not guaranteed across the independent
     * aggregate writes — matching the established cutover shape.
     */
    private suspend fun mergeCore(
        source: ContributorId,
        target: ContributorId,
    ): AppResult<Unit> {
        val sourcePayload =
            contributorRepo.findById(source.value)
                ?: return AppResult.Failure(ContributorError.NotFound(debugInfo = "source=${source.value}"))
        val targetPayload =
            contributorRepo.findById(target.value)
                ?: return AppResult.Failure(ContributorError.NotFound(debugInfo = "target=${target.value}"))
        if (sourcePayload.deletedAt != null) {
            return AppResult.Failure(
                ContributorError.NotFound(debugInfo = "source=${source.value} already tombstoned"),
            )
        }

        // Snapshot the affected books, then re-link junction rows source → target — both over
        // the single SQLDelight connection, atomically in one mini-transaction. A book that
        // credits BOTH source and target in the same role (duplicate-author spellings from
        // sloppy embedded metadata) would collide on the composite (book_id, contributor_id,
        // role) PK when the relink re-points the source row onto the target's — so the
        // colliding source rows are dropped first; the target's existing row (and its
        // credited_as) survives untouched. Capturing source.name into credited_as where it was
        // NULL; books with an explicit override keep it (COALESCE).
        val affectedBookIds =
            sqlTransaction(sqlDb) {
                val ids = sqlDb.bookContributorsQueries.bookIdsForContributor(source.value).executeAsList()
                val _ =
                    sqlDb.bookContributorsQueries.deleteCollidingSourceContributorRows(
                        to_id = target.value,
                        from_id = source.value,
                    )
                val _ =
                    sqlDb.bookContributorsQueries.relinkContributorPreservingCredit(
                        source_name = sourcePayload.name,
                        to_id = target.value,
                        from_id = source.value,
                    )
                ids
            }

        // Re-upsert every affected book — bumps revision, publishes book.Updated.
        // One batched read replaces the per-book N+1 lookup.
        for (payload in bookRepo.findAllByIds(affectedBookIds)) {
            when (val upsertResult = bookRepo.upsert(payload)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> return AppResult.Failure(upsertResult.error)
            }
        }

        // Build target's new alias set — source's PRE-EXISTING aliases merged into
        // target.aliases, case-insensitive dedup, target's own name excluded. Source's NAME is
        // never added: aliases are user-curated facts only (pen names entered via the alias
        // panel), and merge durability across rescans belongs to the `merged_into` redirect
        // written below (for scan-time name resolution to follow), not to a manufactured alias.
        val mergedAliases =
            mergeAliasesFor(
                targetAliases = targetPayload.aliases,
                sourceAliases = sourcePayload.aliases,
                targetName = targetPayload.name,
            )

        // Re-upsert target with the new aliases — publishes contributor.Updated(target).
        when (val upsertResult = contributorRepo.upsert(targetPayload.copy(aliases = mergedAliases))) {
            is AppResult.Success -> Unit
            is AppResult.Failure -> return AppResult.Failure(upsertResult.error)
        }

        // Soft-delete source and record the merged_into redirect in the same statement —
        // publishes contributor.Deleted(source).
        return when (val softDeleteResult = contributorRepo.softDeleteMergedInto(source, target)) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> AppResult.Failure(softDeleteResult.error)
        }
    }

    override suspend fun unmergeContributor(
        contributorId: ContributorId,
        aliasName: String,
    ): AppResult<ContributorId> {
        principal.requirePermission(permissionPolicy, Permission.CURATE_LIBRARY)?.let { return AppResult.Failure(it) }
        val result = unmergeCore(contributorId, aliasName)
        return result
    }

    /**
     * The unmerge write sequence. The snapshot + junction relink are the one
     * pair kept in a single SQLDelight [sqlTransaction]; the rest are sequential aggregate
     * writes over the single SQLDelight connection — matching the established cutover shape.
     */
    private suspend fun unmergeCore(
        contributorId: ContributorId,
        aliasName: String,
    ): AppResult<ContributorId> {
        val targetPayload =
            contributorRepo.findById(contributorId.value)
                ?: return AppResult.Failure(ContributorError.NotFound(debugInfo = "target=${contributorId.value}"))
        if (aliasName !in targetPayload.aliases) {
            return AppResult.Failure(
                ContributorError.AliasNotFound(debugInfo = "alias=$aliasName target=${contributorId.value}"),
            )
        }

        // 1. Resolve-or-create the contributor whose canonical name IS the alias. Dedup-aware:
        //    a pre-existing live row with the same normalized name is reused rather than
        //    blind-inserted, which would violate the `normalized_name` unique index. Passing
        //    aliasName as both name and sortName keeps the canonical name free of `Last, First`
        //    reordering, matching the prior blind-insert shape. followIndirection = false is
        //    load-bearing: the alias being split out still sits on the target at this point,
        //    and a tombstoned merge-redirect row for the name (the merge → unmerge loop) points
        //    at the target too — following either would return the target itself and make the
        //    unmerge a no-op. This resolve wants exactly "revive the tombstoned row (revival
        //    nulls its redirect) or create fresh".
        val newId = contributorRepo.resolveOrCreate(name = aliasName, sortName = aliasName, followIndirection = false)

        // 2. Snapshot affected books, then re-link the matching junction rows to newId and clear
        //    credited_as — both over the single SQLDelight connection in one mini-transaction.
        //    Snapshotting BEFORE the relink because afterwards the matching rows no longer carry
        //    credited_as = aliasName.
        val affectedBookIds =
            sqlTransaction(sqlDb) {
                val ids =
                    sqlDb.bookContributorsQueries
                        .bookIdsForContributorWithCreditedAs(
                            contributor_id = contributorId.value,
                            credited_as = aliasName,
                        ).executeAsList()
                val _ =
                    sqlDb.bookContributorsQueries.relinkByCreditedAs(
                        to_id = newId.value,
                        from_id = contributorId.value,
                        alias_name = aliasName,
                    )
                ids
            }

        // 3. Re-upsert each affected book — bumps revision, publishes book.Updated.
        // One batched read replaces the per-book N+1 lookup.
        for (payload in bookRepo.findAllByIds(affectedBookIds)) {
            when (val upsertResult = bookRepo.upsert(payload)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> return AppResult.Failure(upsertResult.error)
            }
        }

        // 4. Remove the alias from target, re-upsert — publishes contributor.Updated(target).
        return when (
            val upsertResult =
                contributorRepo.upsert(targetPayload.copy(aliases = targetPayload.aliases - aliasName))
        ) {
            is AppResult.Success -> AppResult.Success(newId)
            is AppResult.Failure -> AppResult.Failure(upsertResult.error)
        }
    }

    override suspend fun deleteContributor(id: ContributorId): AppResult<Unit> {
        principal.requirePermission(permissionPolicy, Permission.CURATE_LIBRARY)?.let { return AppResult.Failure(it) }
        val result = deleteCore(id)
        return result
    }

    /**
     * The delete write sequence. The snapshot + junction hard-delete are the
     * one pair kept in a single SQLDelight [sqlTransaction]; the per-book re-upserts and the
     * contributor soft-delete are sequential aggregate writes over the single SQLDelight
     * connection — matching the established cutover shape.
     */
    private suspend fun deleteCore(id: ContributorId): AppResult<Unit> {
        if (contributorRepo.findById(id.value) == null) return contributorNotFound(id)
        // Snapshot the affected books, then hard-delete every junction row for the contributor —
        // both over the single SQLDelight connection in one mini-transaction.
        val affectedBookIds =
            sqlTransaction(sqlDb) {
                val ids = sqlDb.bookContributorsQueries.bookIdsForContributor(id.value).executeAsList()
                val _ = sqlDb.bookContributorsQueries.deleteAllForContributor(id.value)
                ids
            }
        for (payload in bookRepo.findAllByIds(affectedBookIds)) {
            val stripped = payload.copy(contributors = payload.contributors.filter { it.id != id.value })
            when (val upsertResult = bookRepo.upsert(stripped)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> return AppResult.Failure(upsertResult.error)
            }
        }
        return when (val softDeleteResult = contributorRepo.softDelete(id)) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> AppResult.Failure(softDeleteResult.error)
        }
    }

    override suspend fun countVirtualVoiceBooks(id: ContributorId): AppResult<Int> {
        principal.requirePermission(permissionPolicy, Permission.CURATE_LIBRARY)?.let { return AppResult.Failure(it) }
        if (!isVirtualVoice(id)) return AppResult.Success(0)
        return AppResult.Success(sqlTransaction(sqlDb) { sqlDb.liveBooksNarratedBy(id).size })
    }

    override suspend fun markVirtualVoiceBooks(id: ContributorId): AppResult<Int> {
        principal.requirePermission(permissionPolicy, Permission.CURATE_LIBRARY)?.let { return AppResult.Failure(it) }
        // The contributor's books are about to lose a narrator nobody could tell from a person: only that voice may.
        if (!isVirtualVoice(id)) return contributorNotFound(id)
        val editorId = principal.current()?.run { userId.value }
        val marked =
            bookRepo.patchBooksNarratedBy(id) { book ->
                val credits = book.contributors.filterNot { it.id == id.value && it.isNarrator }
                book.copy(
                    contributors = credits,
                    narratedByAi = credits.none { it.isNarrator },
                    fieldProvenance = book.fieldProvenance.stampUser(setOf(BookField.NARRATORS), editorId),
                )
            }
        marked.forEach { sidecarWriter?.markDirty(it.value) }
        val creditsLeft =
            sqlTransaction(sqlDb) {
                sqlDb.bookContributorsQueries.liveBookCountForContributor(id.value).executeAsOne()
            }
        if (creditsLeft > 0L) return AppResult.Success(marked.size)
        return contributorRepo.softDelete(id).map { marked.size }
    }

    private suspend fun isVirtualVoice(id: ContributorId): Boolean {
        val contributor = contributorRepo.findById(id.value) ?: return false
        return contributor.deletedAt == null && AiNarration.isVirtualVoice(contributor.name)
    }
}

/**
 * Constructs a [ContributorService] backed by [ContributorServiceImpl]. Public so
 * cross-module test harnesses (e.g. `:app:sharedLogic:jvmTest`'s
 * `WithClientSyncEngineAgainstServer`) can build the service without depending on
 * the Koin graph or piercing the `internal` access on [ContributorServiceImpl].
 * Production wiring continues to construct the impl directly inside the books
 * Koin module.
 */
fun createContributorService(
    contributorRepo: ContributorRepository,
    bookRepo: BookRepository,
    sqlDb: ListenUpDatabase,
): ContributorService =
    ContributorServiceImpl(
        contributorRepo = contributorRepo,
        bookRepo = bookRepo,
        sqlDb = sqlDb,
    )

/**
 * Scopes a [ContributorService] built by [createContributorService] to [principal] for one
 * request. Public so cross-module test harnesses can bind the authenticated caller without
 * piercing the `internal` access on [ContributorServiceImpl.copyWith]. Production wiring calls
 * [ContributorServiceImpl.copyWith] directly in the RPC route.
 */
fun contributorServiceScopedTo(
    service: ContributorService,
    principal: PrincipalProvider,
): ContributorService = (service as ContributorServiceImpl).copyWith(principal)

private fun contributorNotFound(id: ContributorId): AppResult.Failure =
    AppResult.Failure(ContributorError.NotFound(debugInfo = "contributorId=${id.value}"))

/**
 * Builds the target contributor's new alias set after a merge.
 *
 * Concatenates `targetAliases + sourceAliases` — the source's pre-existing, user-curated
 * aliases follow their owner; the source's NAME is deliberately absent (aliases are
 * user-curated facts only; the merge's durability lives in the `merged_into` redirect).
 * Trims each candidate, lowercases it for the dedup key, drops empties and any candidate
 * that case-insensitively equals [targetName] (so the target never aliases itself), and
 * keeps the first occurrence's original case.
 *
 * Order: target's existing aliases come first (preserving their positions),
 * then source's aliases.
 */
private fun mergeAliasesFor(
    targetAliases: List<String>,
    sourceAliases: List<String>,
    targetName: String,
): List<String> {
    val seen = mutableSetOf<String>()
    val out = mutableListOf<String>()
    val excludedKey = targetName.trim().lowercase()
    for (candidate in targetAliases + sourceAliases) {
        val trimmed = candidate.trim()
        val key = trimmed.lowercase()
        if (key.isEmpty() || key == excludedKey) continue
        if (seen.add(key)) out.add(trimmed)
    }
    return out
}

/**
 * The tracked fields [this] patch writes — each becomes a hand edit. [photoFrameChanged] says the patch's frame was
 * actually applied: a frame dropped for belonging to another photo changes nothing and marks nothing.
 */
private fun ContributorUpdate.touchedFields(photoFrameChanged: Boolean): Set<ContributorField> =
    buildSet {
        if (name != null) add(ContributorField.NAME)
        if (sortName != null) add(ContributorField.SORT_NAME)
        if (description != null) add(ContributorField.BIOGRAPHY)
        // Framing is a hand edit of the photo: it protects the photo from a later match, as a hand upload does.
        if (imagePath != null || photoFrameChanged) add(ContributorField.PHOTO)
    }

/**
 * Stamps [fields] as hand-edited by [by], now: `USER` out-ranks a match, so Review leaves them unticked and says
 * whose edit they were. The rest of the map is kept (the max-tier union books use).
 */
private fun Map<ContributorField, FieldProvenance>.stampUser(
    fields: Set<ContributorField>,
    by: String?,
): Map<ContributorField, FieldProvenance> {
    if (fields.isEmpty()) return this
    val now = currentEpochMilliseconds()
    return this + fields.associateWith { FieldProvenance(FieldSourceKind.USER, at = now, by = by) }
}

/**
 * Logs, at INFO, a [patch] frame the write did not keep because it was made for another photo: never an error, since
 * the client converges on the echo.
 */
private fun logDroppedFrame(
    id: ContributorId,
    patch: ContributorUpdate,
    applied: ContributorSyncPayload,
) {
    val dropped = patch.imageFrame ?: return
    if (dropped == applied.imageFrame) return
    val shown = applied.imagePath?.let(::contentVersionOf) ?: "none"
    log.info {
        "Dropped a photo frame for contributor ${id.value}: made for ${dropped.imageVersion}, the photo is $shown"
    }
}

private fun ContributorSyncPayload.applyPatch(patch: ContributorUpdate): ContributorSyncPayload {
    val photo = patch.imagePath ?: imagePath
    return copy(
        name = patch.name ?: name,
        sortName = patch.sortName ?: sortName,
        asin = patch.asin ?: asin,
        description = patch.description ?: description,
        imagePath = photo,
        birthDate = patch.birthDate ?: birthDate,
        deathDate = patch.deathDate ?: deathDate,
        website = patch.website ?: website,
        // A frame made for another photo (the photo changed before this patch landed) is dropped and the photo keeps
        // its own. A new photo with no frame is cleared by the repository, which keeps a frame only for its photo.
        imageFrame = patch.imageFrame?.takeIf { it.isFor(photo) } ?: imageFrame,
    )
}
