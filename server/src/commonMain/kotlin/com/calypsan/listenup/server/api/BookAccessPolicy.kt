package com.calypsan.listenup.server.api

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.server.auth.isAdmin
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.sync.SqlFragment
import com.calypsan.listenup.server.sync.bindRaw

/**
 * The single source of truth for **book-level** visibility: the set of book ids a
 * `(userId, role)` may see. Every seam that scopes books to a viewer — `BookService`,
 * `SearchService`, the sync firehose — derives from this one definition rather than
 * re-deriving the rule, so the access boundary can never drift between surfaces.
 *
 * The rule is **pure union**: a book is visible to a non-admin member when it is live
 * (`deleted_at IS NULL`) **and** it is in **at least one** live collection the member can
 * reach — one they own, or one granted to them via a live
 * [grant][com.calypsan.listenup.server.db.CollectionGrantsTable]. There is no
 * "uncollected is public by default" branch and no global-access branch: a book in **no**
 * reachable collection is invisible, period.
 *
 * A book in a private collection with no reachable relationship is denied; a book in both
 * a private and a reachable collection is allowed (≥1 reachable wins); a book in no live
 * collection at all is denied. ROOT and ADMIN bypass the filter entirely — every live book,
 * including inbox and private ones.
 *
 * Public visibility is expressed structurally: every member holds a default `ALL_BOOKS` grant and
 * every **uncollected** book sits in `ALL_BOOKS`. `ALL_BOOKS` is **exclusive** — a book leaves it
 * the moment it is curated into a real collection and returns when its last real membership is
 * removed (the invariant maintained by `CollectionServiceImpl.reconcileSystemMembership`). So the
 * pure-union rule reaches exactly the set the old "uncollected = public" branch used to — a curated
 * book is visible only to its collection's audience, not to everyone — without the special case.
 *
 * **System collections and book-level visibility:** `ALL_BOOKS` and `INBOX` are
 * server-managed substrate collections. They are excluded from the COLLECTION-domain sync
 * fragments ([accessibleCollectionIdsSql], [accessibleCollectionBookIdsSql],
 * [visibleCollectionGrantIdsSql]) via an explicit `type NOT IN ('ALL_BOOKS','INBOX')`
 * clause, so members never receive these rows in their collection sync. Book-level
 * visibility ([accessibleBookIdsSql]) is deliberately **unchanged**: a book stored in
 * `ALL_BOOKS` remains visible to a member via the grant branch of that fragment — the
 * system collection provides visibility at the book level even though the collection row
 * itself never appears in a member's collection sync.
 *
 * **Engine-neutral.** The visibility [SqlFragment]s carry plain raw bind values (the user id
 * strings), so the access filter splices into either engine. The single-row probe methods
 * ([canAccess], [accessibleBookIds], [canAccessCollection], [ownsCollection]) run over the
 * SQLDelight [SqlDriver] within a [suspendTransaction], the same engine that backs every other
 * read on the migrated db file.
 *
 * Sibling to [CollectionAccessPolicy], which owns the collection-level *mutation* decision
 * (a repository-backed [CollectionAccessPolicy.Decision] used to gate writes); this owns the
 * raw-SQL *visibility* definitions consumed by the sync seams. Both the book-visibility rule
 * ([accessibleBookIdsSql]) and its collection-id analogs ([accessibleCollectionIdsSql],
 * [visibleCollectionGrantIdsSql], [accessibleCollectionBookIdsSql]) live here because they
 * share the identical `owner / active-grant` predicate, the same [db] handle, and the same
 * [SqlFragment] splicing contract — keeping them together means the access boundary is one
 * definition, spliced into every sync domain that scopes to a viewer.
 */
class BookAccessPolicy(
    private val db: ListenUpDatabase,
    private val driver: SqlDriver,
) {
    // system-collection type discriminators, single-sourced from SystemCollectionType to avoid SQL/enum drift
    private val systemTypeList = "'$SYSTEM_TYPE_ALL_BOOKS','$SYSTEM_TYPE_INBOX'"

    /**
     * The shared `(owner OR active-grant)` collection-id subquery with an explicit
     * `type NOT IN ('ALL_BOOKS','INBOX')` guard, bound to two positional `?` placeholders
     * (both the user id: owner check, then grant check). Reused by [accessibleCollectionIdsSql]
     * and embedded in [accessibleCollectionBookIdsSql] — both inherit the system-collection
     * exclusion, as does [canAccessCollection] which probes this subquery directly.
     */
    private val accessibleCollectionIdsSubquery: String =
        """
        SELECT c.id FROM collections c
        WHERE c.deleted_at IS NULL AND c.type NOT IN ($systemTypeList) AND (
          c.owner_id = ?
          OR EXISTS (
            SELECT 1 FROM collection_grants g
            WHERE g.collection_id = c.id AND g.principal_type = 'USER'
              AND g.principal_id = ? AND g.deleted_at IS NULL
          )
        )
        """.trimIndent()

    /**
     * Visible-book-id rows for a member, as a bindable subquery.
     *
     * Extracted so [accessibleBookIdsSql] and the book-junction fragments
     * ([accessibleBookTagIdsSql], [accessibleBookMoodIdsSql]) share ONE definition of the rule.
     * A junction domain that restated it would be a second place for the boundary to drift, which
     * is the exact failure this class exists to prevent — and the failure that let tag and mood
     * rows leak in the first place.
     *
     * Takes two `?` binds, both the user id (owner check, then grant check).
     */
    private val accessibleBookIdsSubquery: String =
        """
        SELECT b2.id FROM books b2
        WHERE b2.deleted_at IS NULL AND EXISTS (
          SELECT 1 FROM collection_books cb
          JOIN collections c ON c.id = cb.collection_id AND c.deleted_at IS NULL
          WHERE cb.book_id = b2.id AND cb.deleted_at IS NULL AND (
            c.owner_id = ?
            OR EXISTS (
              SELECT 1 FROM collection_grants g
              WHERE g.collection_id = c.id AND g.principal_type = 'USER'
                AND g.principal_id = ? AND g.deleted_at IS NULL
            )
          )
        )
        """.trimIndent()

    /**
     * The WHERE-ready subquery selecting the ids of every book visible to `(userId, role)`,
     * with its positional args — or `null` for ROOT/ADMIN, who see all live books (an
     * unconstrained filter). The single owned definition; [accessibleBookIds] and
     * [canAccess] both build on it.
     *
     * The rule is **pure union**: a live book is visible iff it is in at least one live
     * collection the member owns or holds a live USER grant on. There is no uncollected→public
     * branch and no global-access branch — a book in no reachable collection is invisible.
     *
     * The returned [SqlFragment.sql] is a complete `SELECT b2.id FROM books b2 …` subquery,
     * so callers can wrap it (`SELECT 1 FROM ($sql) acc WHERE acc.id = ?`) or run it directly.
     */
    fun accessibleBookIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        if (role.isAdmin()) return null
        return SqlFragment(sql = accessibleBookIdsSubquery, args = [userId, userId])
    }

    /**
     * Visible `book_tags` junction-row ids for `(userId, role)`, or null for ROOT/ADMIN.
     *
     * A junction row carries `(bookId, tagId)` — precisely the pair
     * [com.calypsan.listenup.server.sync.BookTagRepository.minimizeTombstone] strips from
     * tombstones, because "a member who never had access to bookId would otherwise learn the
     * association from the tombstone alone". Until this fragment existed, the LIVE row leaked that
     * same pair first, which made the tombstone protection moot.
     */
    fun accessibleBookTagIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? = junctionIdsSql("book_tags", userId, role)

    /** Visible `book_moods` junction-row ids — see [accessibleBookTagIdsSql]. */
    fun accessibleBookMoodIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? = junctionIdsSql("book_moods", userId, role)

    /** Visible `book_ratings` row ids — a rating is visible iff its book is. */
    fun accessibleBookRatingIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? = junctionIdsSql("book_ratings", userId, role)

    /** Visible `book_external_ratings` row ids — an outside rating is visible iff its book is. */
    fun accessibleBookExternalRatingIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? = junctionIdsSql("book_external_ratings", userId, role)

    /** Visible `reading_order_books` row ids (#962) — a membership is visible iff its book is. */
    fun accessibleReadingOrderBookIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? = junctionIdsSql("reading_order_books", userId, role)

    /** Visible `reading_order_parts` row ids (#1728) — a part is visible iff its book is. */
    fun accessibleReadingOrderPartIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? = junctionIdsSql("reading_order_parts", userId, role)

    /** Visible `sittings` row ids — a sitting is visible iff its book is, exactly like the activity feed. */
    fun accessibleSittingIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? = junctionIdsSql("sittings", userId, role)

    /**
     * Visible `entities` row ids for `(userId, role)`, or null for ROOT/ADMIN. A book-homed entity is
     * visible iff its book is; a series-homed entity iff its series is live and at least one of its books is
     * visible (the same rule as [canAccessSeries], so the pull and the firehose agree) — both built
     * on [accessibleBookIdsSubquery], so the entity rule can never drift from the book rule.
     */
    fun accessibleEntityIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        if (role.isAdmin()) return null
        val sql =
            """
            SELECT e.id FROM entities e
            WHERE e.home_book_id IN ($accessibleBookIdsSubquery)
               OR e.home_series_id IN (
                 SELECT m.series_id FROM book_series_memberships m
                 JOIN book_series s ON s.id = m.series_id AND s.deleted_at IS NULL
                 WHERE m.book_id IN ($accessibleBookIdsSubquery)
               )
            """.trimIndent()
        return SqlFragment(sql = sql, args = [userId, userId, userId, userId])
    }

    /**
     * True when `(userId, role)` may see series [seriesId]: ROOT/ADMIN see any live series; a member sees
     * a live series when at least one of its books is visible to them.
     */
    suspend fun canAccessSeries(
        userId: String,
        role: UserRole,
        seriesId: String,
    ): Boolean =
        suspendTransaction(db) {
            if (role.isAdmin()) {
                existsRow(
                    sql = "SELECT 1 FROM book_series WHERE id = ? AND deleted_at IS NULL LIMIT 1",
                    args = [seriesId],
                )
            } else {
                existsRow(
                    sql =
                        "SELECT 1 FROM book_series_memberships m " +
                            "JOIN book_series s ON s.id = m.series_id AND s.deleted_at IS NULL " +
                            "WHERE m.series_id = ? AND m.book_id IN ($accessibleBookIdsSubquery) LIMIT 1",
                    args = [seriesId, userId, userId],
                )
            }
        }

    /** True when `(userId, role)` may see a Story World entity homed on [homeBookId] or [homeSeriesId]. */
    suspend fun canSeeEntityHome(
        userId: String,
        role: UserRole,
        homeSeriesId: String?,
        homeBookId: String?,
    ): Boolean =
        when {
            homeBookId != null -> canAccess(userId, role, homeBookId)
            homeSeriesId != null -> canAccessSeries(userId, role, homeSeriesId)
            else -> false
        }

    /**
     * Visible `world_events` row ids for `(userId, role)`, or null for ROOT/ADMIN. An event is visible iff its
     * home is (the [accessibleEntityIdsSql] rule) and, when it is anchored, its anchor book is — all three
     * clauses built on [accessibleBookIdsSubquery], so the event rule can never drift from the book rule.
     */
    fun accessibleWorldEventIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        if (role.isAdmin()) return null
        val sql =
            """
            SELECT w.id FROM world_events w
            WHERE (w.home_book_id IN ($accessibleBookIdsSubquery)
                   OR w.home_series_id IN (
                     SELECT m.series_id FROM book_series_memberships m
                     JOIN book_series s ON s.id = m.series_id AND s.deleted_at IS NULL
                     WHERE m.book_id IN ($accessibleBookIdsSubquery)
                   ))
              AND (w.book_id IS NULL OR w.book_id IN ($accessibleBookIdsSubquery))
            """.trimIndent()
        return SqlFragment(sql = sql, args = List(ACCESSIBLE_BOOK_SUBQUERIES_IN_EVENT_SQL * 2) { userId })
    }

    /**
     * True when `(userId, role)` may see a Story World event homed on [homeSeriesId] or [homeBookId] and anchored
     * to [anchorBookId] (null: not anchored). ROOT/ADMIN see an anchored event while its anchor book is live.
     */
    suspend fun canSeeWorldEvent(
        userId: String,
        role: UserRole,
        homeSeriesId: String?,
        homeBookId: String?,
        anchorBookId: String?,
    ): Boolean =
        canSeeEntityHome(userId = userId, role = role, homeSeriesId = homeSeriesId, homeBookId = homeBookId) &&
            (anchorBookId == null || canAccess(userId, role, anchorBookId))

    /**
     * Shared shape for a book-keyed junction table: its row is visible iff its book is.
     *
     * [table] is a compile-time constant supplied by this class only — never caller input — so the
     * interpolation cannot carry untrusted text. The user ids still bind as parameters.
     */
    private fun junctionIdsSql(
        table: String,
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        if (role.isAdmin()) return null
        val sql =
            """
            SELECT j.id FROM $table j
            WHERE j.book_id IN ($accessibleBookIdsSubquery)
            """.trimIndent()
        return SqlFragment(sql = sql, args = [userId, userId])
    }

    /**
     * Materialises [accessibleBookIdsSql] into the set of visible book ids.
     *
     * Returns `null` for ROOT/ADMIN — the unconstrained "all live books" case — so callers
     * can distinguish "no filter" from "an empty visible set". Provided for seams that need
     * the id set in memory (e.g. firehose scoping); [canAccess] is the cheaper single-book path.
     */
    suspend fun accessibleBookIds(
        userId: String,
        role: UserRole,
    ): Set<String>? {
        val frag = accessibleBookIdsSql(userId, role) ?: return null
        return suspendTransaction(db) {
            queryStrings(frag.sql, frag.args).toSet()
        }
    }

    /**
     * True when `(userId, role)` may see [bookId]. ROOT/ADMIN see any live book; everyone
     * else is gated by [accessibleBookIdsSql], probed for this one id so no full id set is
     * materialised.
     */
    suspend fun canAccess(
        userId: String,
        role: UserRole,
        bookId: String,
    ): Boolean =
        suspendTransaction(db) {
            val frag =
                accessibleBookIdsSql(userId, role)
                    ?: return@suspendTransaction bookExists(bookId)
            existsRow(
                sql = "SELECT 1 FROM (${frag.sql}) acc WHERE acc.id = ? LIMIT 1",
                args = frag.args + bookId,
            )
        }

    /** True when a live (non-tombstoned) book row with [bookId] exists — the ROOT/ADMIN check. */
    private fun bookExists(bookId: String): Boolean =
        existsRow(
            sql = "SELECT 1 FROM books WHERE id = ? AND deleted_at IS NULL LIMIT 1",
            args = [bookId],
        )

    /**
     * The WHERE-ready subquery selecting the ids of every live collection visible to
     * `(userId, role)` — the collection-id analog of [accessibleBookIdsSql] — or `null` for
     * ROOT/ADMIN, who see every collection (including system ones and private ones).
     *
     * A non-admin member sees a live collection (`deleted_at IS NULL`) they own or one shared
     * with them via a live share, **excluding** system collections (`ALL_BOOKS`, `INBOX`) which
     * are filtered by an explicit `type NOT IN ('ALL_BOOKS','INBOX')` clause. System collections
     * are server-managed substrate and must never appear in a member's COLLECTION-domain sync —
     * they are excluded here rather than relying on ownership or sharing: `ALL_BOOKS` in
     * particular is reachable by every member via a default grant and would appear without this
     * clause.
     *
     * The returned [SqlFragment.sql] is a complete `SELECT c.id FROM collections c …` subquery,
     * spliced by the sync substrate as `collections.id IN (<sql>)`.
     */
    fun accessibleCollectionIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        if (role.isAdmin()) return null
        return SqlFragment(sql = accessibleCollectionIdsSubquery, args = [userId, userId])
    }

    /**
     * The WHERE-ready subquery selecting the ids of every `collection_grants` row visible to
     * `(userId, role)` — or `null` for ROOT/ADMIN, who see every grant. A non-admin sees a
     * USER grant that names them (`principal_id = ?`), **excluding grants on system collections**
     * (`ALL_BOOKS`, `INBOX`), or a grant on a live collection they own.
     *
     * The system-collection exclusion on the `principal_id = ?` branch is required because every
     * member holds a default `ALL_BOOKS` grant issued at registration. Without the exclusion that
     * grant row would appear in the member's `collection_shares` sync, leaking a system-collection
     * id to the client. Grants on collections the member *owns* are never system collections
     * (members cannot own system collections), so the owner branch needs no exclusion.
     *
     * Distinct from [accessibleCollectionIdsSql]: a member sees the grants granting *them*
     * access even when the collection itself reaches them only via that grant, and sees every
     * grant on collections they own (so the owner's client can reconcile its grant list).
     *
     * The wire domain is still `collection_shares` (a USER grant is a share on the wire), so the
     * sync substrate splices this as `collection_shares.id IN (<sql>)` against the renamed table.
     */
    fun visibleCollectionGrantIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        if (role.isAdmin()) return null
        val sql =
            """
            SELECT g.id FROM collection_grants g
            WHERE (
                g.principal_type = 'USER' AND g.principal_id = ?
                AND g.collection_id NOT IN (SELECT id FROM collections WHERE type IN ($systemTypeList) AND deleted_at IS NULL)
              )
              OR g.collection_id IN (
                SELECT c.id FROM collections c WHERE c.deleted_at IS NULL AND c.owner_id = ?
              )
            """.trimIndent()
        return SqlFragment(sql = sql, args = [userId, userId])
    }

    /**
     * The WHERE-ready subquery selecting the synthetic ids (`"$collectionId:$bookId"`) of every
     * `collection_books` junction row whose collection is visible to `(userId, role)` — or `null`
     * for ROOT/ADMIN, who see every membership.
     *
     * The selected `cb.id` matches the synthetic key the junction's
     * [com.calypsan.listenup.server.sync.SqlSyncableRepository] stores, so the substrate's
     * `collection_books.id IN (<sql>)` splice lines up exactly.
     *
     * **Book-liveness-aware (belt-and-suspenders).** A junction pointing at a tombstoned book is
     * excluded (`books.deleted_at IS NULL`), so even if the book-removal cascade somehow missed a
     * junction it never surfaces a dead book to a member's collection view — the removal cascade
     * tombstones the junction directly, and the client's `collection_books` access-gate prunes any
     * that slip past. Redundant with the cascade by design, cheap to enforce here.
     */
    fun accessibleCollectionBookIdsSql(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        if (role.isAdmin()) return null
        val sql =
            """
            SELECT cb.id FROM collection_books cb
            WHERE cb.collection_id IN ($accessibleCollectionIdsSubquery)
              AND EXISTS (SELECT 1 FROM books b WHERE b.id = cb.book_id AND b.deleted_at IS NULL)
            """.trimIndent()
        return SqlFragment(sql = sql, args = [userId, userId])
    }

    /**
     * True when `(userId, role)` may see collection [collectionId]. ROOT/ADMIN see any live
     * collection; everyone else is gated by [accessibleCollectionIdsSql], probed for this one
     * id. The single-collection probe behind the firehose gate for collection-domain events.
     */
    suspend fun canAccessCollection(
        userId: String,
        role: UserRole,
        collectionId: String,
    ): Boolean =
        suspendTransaction(db) {
            val frag =
                accessibleCollectionIdsSql(userId, role)
                    ?: return@suspendTransaction collectionExists(collectionId)
            existsRow(
                sql = "SELECT 1 FROM (${frag.sql}) acc WHERE acc.id = ? LIMIT 1",
                args = frag.args + collectionId,
            )
        }

    /**
     * True when [userId] owns the live collection [collectionId]. The owner-only branch behind
     * the `collection_shares` firehose gate — a member sees grant events on collections they own
     * (matching [visibleCollectionGrantIdsSql]), independent of grant reach.
     */
    suspend fun ownsCollection(
        userId: String,
        collectionId: String,
    ): Boolean =
        suspendTransaction(db) {
            existsRow(
                sql = "SELECT 1 FROM collections WHERE id = ? AND owner_id = ? AND deleted_at IS NULL LIMIT 1",
                args = [collectionId, userId],
            )
        }

    /** True when a live (non-tombstoned) collection row with [collectionId] exists — the ROOT/ADMIN check. */
    private fun collectionExists(collectionId: String): Boolean =
        existsRow(
            sql = "SELECT 1 FROM collections WHERE id = ? AND deleted_at IS NULL LIMIT 1",
            args = [collectionId],
        )

    /**
     * Runs [sql] (carrying [args] in `?` order) over the SQLDelight [driver] and returns the
     * single string column of every row. Called inside the open [suspendTransaction], so the
     * raw query runs on the surrounding transaction's connection.
     */
    private fun queryStrings(
        sql: String,
        args: List<Any?>,
    ): List<String> =
        driver
            .executeQuery(
                identifier = null,
                sql = sql,
                mapper = { cursor ->
                    val out = mutableListOf<String>()
                    while (cursor.next().value) {
                        out += checkNotNull(cursor.getString(0)) { "book id column is NOT NULL" }
                    }
                    QueryResult.Value(out.toList())
                },
                parameters = args.size,
                binders = {
                    args.forEachIndexed { index, arg -> bindRaw(index, arg) }
                },
            ).value

    /**
     * True when [sql] (a `… LIMIT 1` existence probe carrying [args] in `?` order) returns at
     * least one row. The engine-neutral twin of the prior `rs.next()` check.
     */
    private fun existsRow(
        sql: String,
        args: List<Any?>,
    ): Boolean =
        driver
            .executeQuery(
                identifier = null,
                sql = sql,
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = args.size,
                binders = {
                    args.forEachIndexed { index, arg -> bindRaw(index, arg) }
                },
            ).value

    private companion object {
        /** [accessibleWorldEventIdsSql] embeds the accessible-books subquery three times, each binding the user twice. */
        const val ACCESSIBLE_BOOK_SUBQUERIES_IN_EVENT_SQL = 3
    }
}
