package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.ShelfService
import com.calypsan.listenup.api.dto.shelf.DiscoveredShelf
import com.calypsan.listenup.api.dto.shelf.ShelfDetail as ShelfDetailDto
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.api.dto.ShelfBookMutation
import com.calypsan.listenup.api.dto.ShelfMutation
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.client.data.local.db.CollectionBookDao
import com.calypsan.listenup.client.data.local.db.ShelfBookDao
import com.calypsan.listenup.client.data.local.db.ShelfBookEntity
import com.calypsan.listenup.client.data.local.db.ShelfCoverRow
import com.calypsan.listenup.client.data.local.db.ShelfDao
import com.calypsan.listenup.client.data.local.db.ShelfEntity
import com.calypsan.listenup.client.data.local.db.ShelfWithBookCount
import com.calypsan.listenup.client.data.local.db.UserDao
import com.calypsan.listenup.client.data.local.db.UserEntity
import com.calypsan.listenup.client.data.local.db.coverPathFor
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.domains.junctionOutboxKey
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.ShelfBook
import com.calypsan.listenup.client.domain.model.ShelfCover
import com.calypsan.listenup.client.domain.model.ShelfDetail
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ShelfId
import com.calypsan.listenup.core.currentEpochMilliseconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Shelf repository — substrate-Room-backed reads, [com.calypsan.listenup.api.ShelfService]
 * RPC-dispatched mutations (Shelves — Room v26).
 *
 * Own-shelf reads (`observeMyShelves`, `observeById`, `getById`) come from the local Room
 * mirror, which the sync engine populates via the substrate firehose stream and the shelf sync
 * handlers. `bookCount` is JOIN-derived; `covers` and `totalDurationSeconds` are derived
 * from the shelf's member books present in the local `books` mirror; owner fields are filled
 * from the current user (the local mirror holds only the caller's own shelves).
 *
 * Discovery ([discoverShelves]) is **not** own-data — other users' shelves never enter the
 * substrate. It is served on demand by [com.calypsan.listenup.api.ShelfService.discoverShelves].
 *
 * **Mutation:** offline-first where it can be mirrored, online where it can't.
 * - `updateShelf`, `deleteShelf`, `addBooksToShelf`, `removeBookFromShelf` write Room optimistically
 *   and enqueue a durable op (via [OfflineEditor.edit]) — lifecycle edits on the `shelves` channel
 *   keyed by shelf id, junction edits on the `shelf_books` channel keyed by the `"$shelfId:$bookId"`
 *   pair — so an edit made offline persists and replays on reconnect rather than failing with
 *   a [com.calypsan.listenup.api.error.ServerConnectError]. The entity-level in-flight shield defers
 *   each row's own echo until its op drains.
 * - `createShelf` stays online (the server mints the shelf's id); `reorderBooks`, `getUserShelves`,
 *   `discoverShelves`, and `getShelfDetail` stay online (whole-shelf reconcile / on-demand reads).
 *
 * @property dao Substrate shelf DAO (own-shelf reads + derived cover/duration queries).
 * @property shelfBookDao Substrate junction DAO (optimistic membership writes + cascade tombstone).
 * @property userDao Current-user lookup for owner fields on own shelves.
 * @property channel Dispatches [com.calypsan.listenup.api.ShelfService] RPCs through the seam.
 * @property offlineEditor Composes the optimistic Room merge and the durable outbox enqueue into a
 *   single transaction for the offline-first surfaces.
 * @property collectionBookDao The held-for-review set, kept out of the shelf detail on an admin's device.
 * @property imageStorage Resolves the local cover path of each book a discovered shelf names.
 */
internal class ShelfRepositoryImpl(
    private val dao: ShelfDao,
    private val shelfBookDao: ShelfBookDao,
    private val userDao: UserDao,
    private val channel: RpcChannel<ShelfService>,
    private val offlineEditor: OfflineEditor,
    private val collectionBookDao: CollectionBookDao,
    private val imageStorage: ImageStorage,
) : ShelfRepository {
    // ── Own-shelf observation (Room) ──────────────────────────────────────────────

    override fun observeMyShelves(userId: String): Flow<List<Shelf>> =
        combine(dao.observeMyShelvesWithBookCount(), dao.observeShelfBookFacts()) { rows, facts ->
            val factsByShelf = facts.groupBy { it.shelfId }
            val owner = userDao.getCurrentUser()
            rows.map { row ->
                row.shelf.toDomain(
                    owner = owner,
                    tiles = shelfTileFactsOf(factsByShelf[row.shelf.id].orEmpty()),
                    bookCount = row.bookCount,
                )
            }
        }

    override fun observeShelvesContainingBook(bookId: BookId): Flow<List<Shelf>> =
        dao.observeShelvesContainingBookWithBookCount(bookId.value).map { rows -> rows.map { it.toDomain() } }

    override fun observeById(id: ShelfId): Flow<Shelf?> =
        combine(dao.observeById(id.value), dao.observeShelfBookFactsFor(id.value)) { entity, facts ->
            entity?.toDomain(
                owner = userDao.getCurrentUser(),
                tiles = shelfTileFactsOf(facts),
                bookCount = dao.bookCountFor(entity.id),
            )
        }

    override suspend fun getById(id: ShelfId): Shelf? = dao.getById(id.value)?.let { deriveShelf(it) }

    // ── Discovery (on-demand RPC) ─────────────────────────────────────────────────

    override suspend fun getUserShelves(userId: String): AppResult<List<Shelf>> =
        channel
            .call(idempotent = true) { it.getUserShelves(UserId(userId)) }
            .map { shelves -> shelves.map { it.toDomain() } }

    override suspend fun discoverShelves(): AppResult<List<Shelf>> =
        channel
            .call(idempotent = true) { it.discoverShelves() }
            .map { discovered ->
                val ids = discovered.flatMap { it.coverBookIds }.distinct()
                val rows = if (ids.isEmpty()) emptyMap() else dao.coverRowsFor(ids).associateBy { it.bookId }
                discovered.map { shelf ->
                    shelf.toDomain(covers = shelf.coverBookIds.mapNotNull { id -> rows[id]?.toShelfCover() })
                }
            }

    /** A cover row as the tile every shelf card draws: the local file when there is one, the hash either way. */
    private fun ShelfCoverRow.toShelfCover(): ShelfCover =
        ShelfCover(
            bookId = bookId,
            coverPath = imageStorage.coverPathFor(BookId(bookId), coverDownloadedAt),
            coverHash = coverHash,
        )

    /** An own shelf with the [tiles] its card draws, from the reactive book facts. */
    private fun ShelfEntity.toDomain(
        owner: UserEntity?,
        tiles: ShelfTileFacts,
        bookCount: Int,
    ): Shelf =
        toDomain(
            owner = owner,
            covers = tiles.covers.map { it.toShelfCover() },
            totalDurationMs = tiles.totalDurationMs,
            bookCount = bookCount,
        )

    // ── Detail (on-demand RPC) ────────────────────────────────────────────────────

    override suspend fun getShelfDetail(shelfId: ShelfId): AppResult<ShelfDetail> =
        channel
            .call(idempotent = true) { it.getShelf(shelfId) }
            .map { detail ->
                val coverHashByBook = dao.coverHashesByBookFor(shelfId.value).associate { it.bookId to it.coverHash }
                detail.withoutHeldBooks().toDomain(coverHashByBook)
            }

    /**
     * Drops the books held for review from a server-built shelf detail and takes them out of its
     * count and length, so the header agrees with the list — as the shelf card's Room aggregates do.
     * On a member's device the held set is empty and the detail passes through untouched (the server
     * never shows a member a held book in the first place).
     */
    private suspend fun ShelfDetailDto.withoutHeldBooks(): ShelfDetailDto {
        val held = collectionBookDao.heldBookIds().toSet()
        val heldHere = books.map { it.bookId }.filter { it in held }
        if (heldHere.isEmpty()) return this
        return copy(
            books = books.filterNot { it.bookId in held },
            bookCount = (bookCount - heldHere.size).coerceAtLeast(0),
            totalDurationMs = (totalDurationMs - dao.totalDurationMsOfBooks(heldHere)).coerceAtLeast(0L),
        )
    }

    // ── Mutation (RPC) ────────────────────────────────────────────────────────────

    override suspend fun createShelf(
        name: String,
        description: String?,
        isPrivate: Boolean,
    ): AppResult<Shelf> =
        channel
            .call { service ->
                service.createShelf(
                    name = name,
                    description = description.orEmpty(),
                    isPrivate = isPrivate,
                )
            }.also { if (it is AppResult.Success) mirrorCreatedShelf(it.data) }
            .map { it.toDomain() }

    /**
     * Offline-first: apply the new name, description, and privacy flag to Room and enqueue a durable
     * op on the `shelves` channel keyed by the shelf id. Returns the optimistic aggregate (derived
     * cover/duration/count are unaffected by this edit); [ShelfError.NotFound] when the shelf isn't
     * in Room. The shelf's own echo (deferred by the in-flight shield) is the final word.
     */
    override suspend fun updateShelf(
        shelfId: ShelfId,
        name: String,
        description: String?,
        isPrivate: Boolean,
    ): AppResult<Shelf> {
        val existing = dao.getById(shelfId.value) ?: return AppResult.Failure(ShelfError.NotFound())
        val updated =
            existing.copy(
                name = name,
                description = description.orEmpty(),
                isPrivate = isPrivate,
                updatedAt = currentEpochMilliseconds(),
            )
        val domain =
            deriveShelf(updated)
        return offlineEditor
            .edit(OutboxChannels.Shelves, shelfId.value, ShelfMutation.Update(name, description.orEmpty(), isPrivate)) {
                dao.upsert(updated)
            }.map { domain }
    }

    /**
     * Offline-first: soft-delete the shelf and cascade-tombstone its `shelf_books` junctions (mirroring
     * the server's `deleteShelf` cascade), then enqueue a durable op on the `shelves` channel keyed by
     * the shelf id. The shelf's revision is preserved so its own echo (deferred by the in-flight shield)
     * re-applies the authoritative tombstone on drain; the junction echoes flow through their own domain.
     */
    override suspend fun deleteShelf(shelfId: ShelfId): AppResult<Unit> {
        val now = currentEpochMilliseconds()
        return offlineEditor.edit(
            channel = OutboxChannels.Shelves,
            entityId = shelfId.value,
            patch = ShelfMutation.Delete,
            op = OpKind.Delete,
        ) {
            dao
                .getById(
                    shelfId.value,
                )?.let { dao.softDelete(id = shelfId.value, deletedAt = now, revision = it.revision) }
            shelfBookDao.tombstoneAllForShelf(shelfId = shelfId.value, deletedAt = now)
        }
    }

    /**
     * Offline-first: enqueue ONE add op per book on the `shelf_books` channel, each keyed by the
     * stable `"$shelfId:$bookId"` outbox key (per-junction in-flight-shield dedup — a LOCAL
     * bookkeeping concept, unrelated to the wire row identity), and upsert each junction
     * optimistically (revision-0 stub, appended after the current max sort order). The optimistic
     * row mints its own opaque wire id (SERVER-SYNC-04) via [Uuid.random] — never the natural pair
     * — since a server round-trip hasn't happened yet; [ShelfBookMirrorApply.upsert] reconciles it
     * with the server's own id when the Created echo arrives (see its KDoc). Adds a book mints no
     * server id (the book already exists). Fails fast on the first enqueue failure.
     *
     * Putting a removed book back takes its old row again: a second row for the pair would outlive the
     * next removal, which takes one row away.
     *
     * A book already on the shelf is skipped, not re-appended: re-upserting it would move it to the
     * end of the order and enqueue an op with nothing to say. The returned count is what the shelf
     * actually gained, so a caller can confirm the write honestly rather than echoing the selection.
     *
     * Refuses with [BookError.HeldForReview], adding nothing, when any requested book is held for review.
     */
    override suspend fun addBooksToShelf(
        shelfId: ShelfId,
        bookIds: List<BookId>,
    ): AppResult<Int> {
        // A held book is triage-only (spec §8). Refuse the whole request rather than add part of it,
        // so the returned count always describes the action that was asked for.
        val held = collectionBookDao.heldBookIds().toSet()
        val refused = bookIds.filter { it.value in held }
        if (refused.isNotEmpty()) {
            return AppResult.Failure(BookError.HeldForReview(debugInfo = "held=${refused.joinToString { it.value }}"))
        }
        var added = 0
        bookIds.forEach { bookId ->
            val existing = shelfBookDao.findByShelfAndBook(shelfId.value, bookId.value)
            if (existing != null && existing.deletedAt == null) return@forEach
            val outboxKey = junctionOutboxKey(shelfId.value, bookId.value)
            val result =
                offlineEditor.edit(
                    channel = OutboxChannels.ShelfBooks,
                    entityId = outboxKey,
                    patch = ShelfBookMutation.Add(shelfId = shelfId.value, bookId = bookId.value),
                    op = OpKind.Create,
                ) {
                    val now = currentEpochMilliseconds()
                    val nextSort = (shelfBookDao.maxSortOrderForShelf(shelfId.value) ?: -1) + 1
                    shelfBookDao.upsert(
                        ShelfBookEntity(
                            id = existing?.id ?: Uuid.random().toString(),
                            shelfId = shelfId.value,
                            bookId = bookId.value,
                            sortOrder = nextSort,
                            revision = 0,
                            deletedAt = null,
                            updatedAt = now,
                            createdAt = now,
                        ),
                    )
                }
            if (result is AppResult.Failure) return result
            added++
        }
        return AppResult.Success(added)
    }

    /**
     * Offline-first: tombstone the junction optimistically (preserving its revision) and enqueue a durable op
     * on the `shelf_books` channel, keyed by the `"$shelfId:$bookId"` pair — not the row's wire id; the
     * domain's `OutboxKeying` maps echoes and drained ops onto it. Idempotent server-side.
     */
    override suspend fun removeBookFromShelf(
        shelfId: ShelfId,
        bookId: BookId,
    ): AppResult<Unit> {
        val outboxKey = junctionOutboxKey(shelfId.value, bookId.value)
        return offlineEditor.edit(
            channel = OutboxChannels.ShelfBooks,
            entityId = outboxKey,
            patch = ShelfBookMutation.Remove(shelfId = shelfId.value, bookId = bookId.value),
            op = OpKind.Delete,
        ) {
            // Looked up by the natural pair, not by a guessed id: the row's opaque wire id
            // (SERVER-SYNC-04) is minted client-side on add and may since have been reconciled to
            // the server's own id by ShelfBookMirrorApply.upsert — see its KDoc.
            shelfBookDao.findByShelfAndBook(shelfId.value, bookId.value)?.let {
                shelfBookDao.softDelete(id = it.id, deletedAt = currentEpochMilliseconds(), revision = it.revision)
            }
        }
    }

    /**
     * Offline-first: rewrite the shelf's local sort orders optimistically and enqueue ONE durable
     * permutation on the `shelf_books` channel.
     *
     * ## Keyed by the shelf, not by a junction
     *
     * Add and remove are keyed `"$shelfId:$bookId"` — one op per junction. A reorder is not about a
     * junction; it is the whole shelf's order, so its outbox key is the bare shelf id. That cannot
     * collide with a junction key, which always carries a colon, and it is what makes [coalesce]
     * meaningful: ten drags while offline are one permutation and nine round-trips nobody needs.
     *
     * ## What that costs, and why it is affordable
     *
     * Per-entity FIFO holds within a key, not across them, so a reorder can reach the server either
     * side of an add or a removal it was composed against. The server absorbs both directions: ids
     * no longer on the shelf are skipped, and books on the shelf but absent from the list keep the
     * position they had. So the worst case is a shelf whose newest book sits at the end rather than
     * where a stale permutation imagined it — which the next reorder fixes, and which no amount of
     * cross-key ordering could have prevented on a client that was offline for both.
     *
     * The local rewrite only touches books named in [orderedBookIds], mirroring the server rule
     * rather than restating it: a list that has drifted must not silently renumber the rest.
     */
    override suspend fun reorderBooks(
        shelfId: ShelfId,
        orderedBookIds: List<BookId>,
    ): AppResult<Unit> =
        offlineEditor.edit(
            channel = OutboxChannels.ShelfBooks,
            entityId = shelfId.value,
            patch =
                ShelfBookMutation.Reorder(
                    shelfId = shelfId.value,
                    orderedBookIds = orderedBookIds.map { it.value },
                ),
            op = OpKind.Update,
            coalesce = true,
        ) {
            val live = shelfBookDao.liveForShelf(shelfId.value).associateBy { it.bookId }
            val now = currentEpochMilliseconds()
            val rewritten =
                orderedBookIds.mapIndexedNotNull { index, bookId ->
                    val row = live[bookId.value] ?: return@mapIndexedNotNull null
                    if (row.sortOrder == index) null else row.copy(sortOrder = index, updatedAt = now)
                }
            if (rewritten.isNotEmpty()) {
                shelfBookDao.upsertAll(rewritten)
            }
        }

    // ── Mapping ───────────────────────────────────────────────────────────────────

    /**
     * Map a JOIN-projected shelf row to the domain model. The row already carries the book count;
     * covers, duration and the owner are gathered by [deriveShelf].
     */
    private suspend fun ShelfWithBookCount.toDomain(): Shelf = deriveShelf(shelf, bookCount = bookCount)

    /**
     * Gather everything the domain needs that is not on the row — covers and duration from the
     * shelf's member books in the local mirror, the owner from the current user (the local mirror
     * holds only the caller's own shelves) — then map. This is the ONE place those DAO reads live.
     *
     * Deliberately a plain function taking the entity as a parameter, not a suspend extension on
     * it: mappers on entities stay pure ([NoSuspendExtensionOnRoomEntityRule]), and Kotlin/Native
     * 2.4.20 cannot lower a suspend extension whose receiver carries `@Entity(indices = [...])`.
     */
    private suspend fun deriveShelf(
        entity: ShelfEntity,
        bookCount: Int? = null,
    ): Shelf =
        entity.toDomain(
            owner = userDao.getCurrentUser(),
            covers = dao.coverRowsForShelf(entity.id).map { it.toShelfCover() },
            totalDurationMs = dao.totalDurationMsFor(entity.id),
            bookCount = bookCount ?: dao.bookCountFor(entity.id),
        )

    /**
     * Optimistically mirror a just-created shelf into Room so it appears immediately, without waiting
     * for the firehose echo (offline-first / never-stranded). Insert-if-absent at revision 0: the
     * authoritative echo (revision >= 1) always wins via the domain's ServerWins/RevisionGuard, and a
     * digest reconcile self-heals if the echo landed first — so this never overwrites an echoed row.
     */
    private suspend fun mirrorCreatedShelf(shelf: com.calypsan.listenup.api.dto.shelf.Shelf) {
        if (dao.revisionOf(shelf.id.value) != null) return
        dao.upsert(
            ShelfEntity(
                id = shelf.id.value,
                name = shelf.name,
                description = shelf.description,
                isPrivate = shelf.isPrivate,
                revision = 0,
                deletedAt = null,
                updatedAt = shelf.updatedAt,
                createdAt = shelf.updatedAt,
            ),
        )
    }
}

/** Pure entity -> domain mapping; every fact not on the row arrives as a parameter. */
private fun ShelfEntity.toDomain(
    owner: UserEntity?,
    covers: List<ShelfCover>,
    totalDurationMs: Long,
    bookCount: Int,
): Shelf =
    Shelf(
        id = ShelfId(id),
        name = name,
        description = description.ifEmpty { null },
        isPrivate = isPrivate,
        ownerId = owner?.run { id.value }.orEmpty(),
        ownerDisplayName = owner?.displayName.orEmpty(),
        bookCount = bookCount,
        totalDurationSeconds = totalDurationMs / 1000,
        createdAtMs = createdAt,
        updatedAtMs = updatedAt,
        covers = covers,
    )

private fun com.calypsan.listenup.api.dto.shelf.Shelf.toDomain(): Shelf =
    Shelf(
        id = id,
        name = name,
        description = description.ifEmpty { null },
        isPrivate = isPrivate,
        ownerId = "",
        ownerDisplayName = "",
        bookCount = bookCount,
        totalDurationSeconds = 0,
        createdAtMs = updatedAt,
        updatedAtMs = updatedAt,
    )

private fun DiscoveredShelf.toDomain(covers: List<ShelfCover>): Shelf =
    Shelf(
        id = shelf.id,
        name = shelf.name,
        description = shelf.description.ifEmpty { null },
        isPrivate = shelf.isPrivate,
        ownerId = ownerId,
        ownerDisplayName = ownerDisplayName,
        bookCount = shelf.bookCount,
        totalDurationSeconds = 0,
        createdAtMs = shelf.updatedAt,
        updatedAtMs = shelf.updatedAt,
        covers = covers,
    )

private fun ShelfDetailDto.toDomain(coverHashByBook: Map<String, String?>): ShelfDetail =
    ShelfDetail(
        id = id,
        name = name,
        description = description.ifEmpty { null },
        isPrivate = isPrivate,
        isOwner = isOwner,
        bookCount = bookCount,
        totalDurationSeconds = totalDurationMs / 1000,
        books =
            books.map { book ->
                ShelfBook(
                    id = BookId(book.bookId),
                    title = book.title,
                    authorNames = book.authors,
                    coverPath = null,
                    coverHash = coverHashByBook[book.bookId],
                )
            },
    )
