package com.calypsan.listenup.server.api

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.server.auth.isAdmin
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.sync.GATED_ROW
import com.calypsan.listenup.server.sync.SqlFragment
import com.calypsan.listenup.server.sync.bindRaw

/**
 * The single source of truth for **book-level** visibility: which books a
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
 * filters ([collectionRowFilter], [collectionBookRowFilter],
 * [collectionGrantRowFilter]) via an explicit `type NOT IN ('ALL_BOOKS','INBOX')`
 * clause, so members never receive these rows in their collection sync. Book-level
 * visibility ([bookRowFilter]) is deliberately **unchanged**: a book stored in
 * `ALL_BOOKS` remains visible to a member via the grant branch of that rule — the
 * system collection provides visibility at the book level even though the collection row
 * itself never appears in a member's collection sync.
 *
 * **One rule, asked two ways.** [visibleBooks] states the book rule and [visibleCollections] the collection
 * rule. The sync reads ask it of one row at a time (`…RowFilter`, a [SqlFragment] about [GATED_ROW]), so a page
 * costs the same however large the library is; [accessibleBookIds] runs it as a list for the few callers that
 * need the whole set. The single-row probes ([canAccess], [canAccessCollection], [ownsCollection]) run over the
 * SQLDelight [SqlDriver] within a [suspendTransaction].
 *
 * Sibling to [CollectionAccessPolicy], which owns the collection-level *mutation* decision
 * (a repository-backed [CollectionAccessPolicy.Decision] used to gate writes); this owns the
 * raw-SQL *visibility* definitions consumed by the sync seams. The book and collection rules live together
 * because they share the identical `owner / active-grant` condition, so the access boundary is one
 * definition, applied in every sync domain that scopes to a viewer.
 */
class BookAccessPolicy(
    private val db: ListenUpDatabase,
    private val driver: SqlDriver,
) {
    // system-collection type discriminators, single-sourced from SystemCollectionType to avoid SQL/enum drift
    private val systemTypeList = "'$SYSTEM_TYPE_ALL_BOOKS','$SYSTEM_TYPE_INBOX'"

    /**
     * The live collections a member can reach: owned, or held through a live USER grant, never a system
     * collection. Every `?` is the member's id. [canSeeCollection] narrows it by appending a condition on `c`,
     * so it must stay a plain conjunction.
     */
    private val visibleCollections: String =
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
     * The books a member can see: live, and in at least one live collection they own or hold a live USER grant
     * on. Every `?` is the member's id. [canSeeBook] narrows it by appending a condition on `b`, so it must stay
     * a plain conjunction.
     *
     * Everything else about books is derived from this one statement. A domain that restated it would be a second
     * place for the boundary to drift — the failure that let tag and mood rows leak in the first place.
     */
    private val visibleBooks: String =
        """
        SELECT b.id FROM books b
        WHERE b.deleted_at IS NULL AND EXISTS (
          SELECT 1 FROM collection_books cb
          JOIN collections c ON c.id = cb.collection_id AND c.deleted_at IS NULL
          WHERE cb.book_id = b.id AND cb.deleted_at IS NULL AND (
            c.owner_id = ?
            OR EXISTS (
              SELECT 1 FROM collection_grants g
              WHERE g.collection_id = c.id AND g.principal_type = 'USER'
                AND g.principal_id = ? AND g.deleted_at IS NULL
            )
          )
        )
        """.trimIndent()

    // The conditions below take [column], the qualified SQL expression naming the book, collection or series asked
    // about. It is always a constant written in this class, never caller input.

    private fun canSeeCollection(column: String): String = "EXISTS ($visibleCollections AND c.id = $column)"

    private fun canSeeBook(column: String): String = "EXISTS ($visibleBooks AND b.id = $column)"

    /** A series is visible when it is live and at least one of its books is visible. */
    private fun canSeeSeries(column: String): String =
        """
        EXISTS (
          SELECT 1 FROM book_series_memberships m
          JOIN book_series s ON s.id = m.series_id AND s.deleted_at IS NULL
          WHERE m.series_id = $column AND ${canSeeBook("m.book_id")}
        )
        """.trimIndent()

    /** A Story World row lives on a book or on a series, and is visible when that home is. */
    private val canSeeHome: String =
        "(${canSeeBook("$GATED_ROW.home_book_id")} OR ${canSeeSeries("$GATED_ROW.home_series_id")})"

    /**
     * [condition] as a filter for `(userId, role)`, or `null` for ROOT/ADMIN, who are unconstrained. Every
     * placeholder in this class's conditions is the member's id, so the arguments follow from the text.
     */
    private fun rowFilter(
        userId: String,
        role: UserRole,
        condition: String,
    ): SqlFragment? {
        if (role.isAdmin()) return null
        return SqlFragment(sql = condition, args = List(condition.count { it == '?' }) { userId })
    }

    /** Which `books` rows `(userId, role)` may see, or `null` for ROOT/ADMIN. */
    fun bookRowFilter(
        userId: String,
        role: UserRole,
    ): SqlFragment? = rowFilter(userId, role, canSeeBook("$GATED_ROW.id"))

    /**
     * Which rows of a table keyed by `book_id` (tags, moods, ratings, reading-order entries, sittings)
     * `(userId, role)` may see, or `null` for ROOT/ADMIN: a row is visible iff its book is.
     *
     * Such a row pairs a book with something else — precisely the pair
     * [com.calypsan.listenup.server.sync.BookTagRepository.minimizeTombstone] strips from tombstones, because a
     * member who never had access to the book would otherwise learn the association from it.
     */
    fun bookKeyedRowFilter(
        userId: String,
        role: UserRole,
    ): SqlFragment? = rowFilter(userId, role, canSeeBook("$GATED_ROW.book_id"))

    /**
     * Which `entities` rows `(userId, role)` may see, or `null` for ROOT/ADMIN: a book-homed entity follows its
     * book, a series-homed one its series, by the same rule as [canAccessSeries], so the pull and the firehose agree.
     */
    fun entityRowFilter(
        userId: String,
        role: UserRole,
    ): SqlFragment? = rowFilter(userId, role, canSeeHome)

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
                    sql = "SELECT 1 WHERE ${canSeeSeries("?")}",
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
     * Which `world_events` rows `(userId, role)` may see, or `null` for ROOT/ADMIN. An event is visible iff its
     * home is (the [entityRowFilter] rule) and, when it is anchored, its anchor book is.
     */
    fun worldEventRowFilter(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        val canSeeAnchor = "($GATED_ROW.book_id IS NULL OR ${canSeeBook("$GATED_ROW.book_id")})"
        return rowFilter(userId, role, "$canSeeHome AND $canSeeAnchor")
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
     * The ids of every book `(userId, role)` may see.
     *
     * Returns `null` for ROOT/ADMIN — the unconstrained "all live books" case — so callers
     * can distinguish "no filter" from "an empty visible set". Provided for seams that need
     * the id set in memory; [canAccess] is the cheaper single-book path.
     */
    suspend fun accessibleBookIds(
        userId: String,
        role: UserRole,
    ): Set<String>? {
        if (role.isAdmin()) return null
        return suspendTransaction(db) {
            queryStrings(visibleBooks, [userId, userId]).toSet()
        }
    }

    /** True when `(userId, role)` may see [bookId]. ROOT/ADMIN see any live book; everyone else by [visibleBooks]. */
    suspend fun canAccess(
        userId: String,
        role: UserRole,
        bookId: String,
    ): Boolean =
        suspendTransaction(db) {
            if (role.isAdmin()) {
                bookExists(bookId)
            } else {
                existsRow(sql = "SELECT 1 WHERE ${canSeeBook("?")}", args = [userId, userId, bookId])
            }
        }

    /** True when a live (non-tombstoned) book row with [bookId] exists — the ROOT/ADMIN check. */
    private fun bookExists(bookId: String): Boolean =
        existsRow(
            sql = "SELECT 1 FROM books WHERE id = ? AND deleted_at IS NULL LIMIT 1",
            args = [bookId],
        )

    /**
     * Which `collections` rows `(userId, role)` may see, or `null` for ROOT/ADMIN, who see every collection
     * (including system ones and private ones).
     *
     * System collections (`ALL_BOOKS`, `INBOX`) are server-managed substrate and must never appear in a member's
     * collection sync. They are excluded by type rather than by reach: `ALL_BOOKS` is reachable by every member
     * through a default grant and would appear without that clause.
     */
    fun collectionRowFilter(
        userId: String,
        role: UserRole,
    ): SqlFragment? = rowFilter(userId, role, canSeeCollection("$GATED_ROW.id"))

    /**
     * Which `collection_grants` rows `(userId, role)` may see, or `null` for ROOT/ADMIN, who see every grant. A
     * member sees a USER grant that names them, **excluding grants on system collections**, and every grant on a
     * live collection they own (so the owner's client can reconcile its grant list).
     *
     * The exclusion is required because every member holds a default `ALL_BOOKS` grant issued at registration;
     * without it that row would leak a system-collection id to the client. Members cannot own system
     * collections, so the owner branch needs no exclusion.
     *
     * The wire domain is `collection_shares`: a USER grant is a share on the wire.
     */
    fun collectionGrantRowFilter(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        val namesThem =
            """
            $GATED_ROW.principal_type = 'USER' AND $GATED_ROW.principal_id = ? AND NOT EXISTS (
              SELECT 1 FROM collections c
              WHERE c.id = $GATED_ROW.collection_id AND c.type IN ($systemTypeList) AND c.deleted_at IS NULL
            )
            """.trimIndent()
        val ownsCollection =
            """
            EXISTS (
              SELECT 1 FROM collections c
              WHERE c.id = $GATED_ROW.collection_id AND c.deleted_at IS NULL AND c.owner_id = ?
            )
            """.trimIndent()
        return rowFilter(userId, role, "($namesThem) OR $ownsCollection")
    }

    /**
     * Which `collection_books` rows `(userId, role)` may see, or `null` for ROOT/ADMIN, who see every
     * membership: those whose collection is visible by the [collectionRowFilter] rule.
     *
     * **Book-liveness-aware (belt-and-suspenders).** A junction pointing at a tombstoned book is
     * excluded, so even if the book-removal cascade somehow missed a
     * junction it never surfaces a dead book to a member's collection view — the removal cascade
     * tombstones the junction directly, and the client's `collection_books` access-gate prunes any
     * that slip past. Redundant with the cascade by design, cheap to enforce here.
     */
    fun collectionBookRowFilter(
        userId: String,
        role: UserRole,
    ): SqlFragment? {
        val bookIsLive = "EXISTS (SELECT 1 FROM books b WHERE b.id = $GATED_ROW.book_id AND b.deleted_at IS NULL)"
        return rowFilter(userId, role, "${canSeeCollection("$GATED_ROW.collection_id")} AND $bookIsLive")
    }

    /**
     * True when `(userId, role)` may see collection [collectionId]. ROOT/ADMIN see any live
     * collection; everyone else by [visibleCollections]. The single-collection probe behind the firehose
     * gate for collection-domain events.
     */
    suspend fun canAccessCollection(
        userId: String,
        role: UserRole,
        collectionId: String,
    ): Boolean =
        suspendTransaction(db) {
            if (role.isAdmin()) {
                collectionExists(collectionId)
            } else {
                existsRow(sql = "SELECT 1 WHERE ${canSeeCollection("?")}", args = [userId, userId, collectionId])
            }
        }

    /**
     * True when [userId] owns the live collection [collectionId]. The owner-only branch behind
     * the `collection_shares` firehose gate — a member sees grant events on collections they own
     * (matching [collectionGrantRowFilter]), independent of grant reach.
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
}
