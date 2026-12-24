package com.calypsan.listenup.server.sync

import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.server.api.BookAccessPolicy
import com.calypsan.listenup.api.sync.TargetedMatch
import com.calypsan.listenup.server.auth.isAdmin

/*
 * Shared read-side support for sync pulls: the per-domain access filters, the page-size bounds,
 * and the targeted-fetch caps and column allowlists.
 *
 * These lived in `SyncRoutes.kt` while catch-up was a REST surface. That surface is retired —
 * the pull now rides `SyncStreamService` over the same RPC socket as the firehose — so the
 * rules moved here rather than dying with the routes. Access filtering is the security-relevant
 * half: it applies per-domain at read time, so a member never receives rows for content outside
 * their grants, on either transport.
 */

// Cap on a single targeted fetch ([TargetedMatch], the scoped AccessChanged delta). The client
// chunks larger scopes into ≤ this many ids per request; the server rejects an over-cap request
// rather than silently truncating — a truncated response would look to the client like "these ids
// are no longer accessible" and wrongly tombstone them.
internal const val MAX_TARGETED_IDS = 100

// Domains whose rows carry a `book_id` column, so [TargetedMatch.BOOK_ID] (the activities half of
// the scoped AccessChanged delta) can match on it. The match column is code-controlled, never user
// input — and matching BOOK_ID against a domain WITHOUT a `book_id` column would be a SQL error —
// so a request naming any other domain fails with SyncError.UnsupportedMatch rather than querying
// a phantom column.
internal val BOOK_ID_MATCH_DOMAINS =
    setOf(
        ACTIVITIES_DOMAIN,
        BOOK_TAGS_DOMAIN,
        BOOK_MOODS_DOMAIN,
        BOOK_RATINGS_DOMAIN,
        BOOK_EXTERNAL_RATINGS_DOMAIN,
        // entities have no book_id column; EntityRepository.pullByIds resolves the book ids itself.
        ENTITIES_DOMAIN,
        // world_events' own book_id is only the anchor; WorldEventRepository.pullByIds resolves homes too.
        WORLD_EVENTS_DOMAIN,
        READING_ORDER_BOOKS_DOMAIN,
        READING_ORDER_PARTS_DOMAIN,
        SITTINGS_DOMAIN,
    )

// Domains whose rows carry a `collection_id` column, so [TargetedMatch.COLLECTION_ID] (the
// collection-membership half of the scoped AccessChanged delta) can match on it — the sibling
// allowlist to BOOK_ID_MATCH_DOMAINS above. `collection_grants` (wire "collection_shares") also has
// a `collection_id` column and a wired driver, so it would not SQL-error, but no client caller
// targets it today, so the allowlist stays scoped to `collection_books` rather than growing to
// match every column that happens to exist.
internal val COLLECTION_ID_MATCH_DOMAINS = setOf(COLLECTION_BOOKS_DOMAIN)

// True of no row: hides a whole admin-only domain (library folders, the user roster) from non-admins.
internal val HIDE_EVERY_ROW = SqlFragment(sql = "1 = 0", args = [])

/**
 * How a wire domain's sync catch-up/digest is access-filtered — declared **data**, not control
 * flow. [ACCESS_FILTERS] maps each gated domain to its spec and [accessFilterFor] is a lookup, so
 * the per-row-vs-role-gated classification is a value a test can read directly (via
 * [perRowAccessGatedSyncDomains] / [roleGatedSyncDomains]) rather than parse out of a `when`.
 */
internal sealed interface AccessFilterSpec {
    /**
     * `true` when a member sees a *subset* of the domain's rows through a per-row [BookAccessPolicy]
     * gate — the domains that oblige a matching client `AccessGate`. `false` for a whole-domain
     * role gate, whose members hold no rows at all and so need no client gate.
     */
    val perRowGated: Boolean

    /** The condition a row must meet to reach the caller, or `null` when the caller is unconstrained (admin / sees-all). */
    fun fragment(
        userId: String,
        role: UserRole,
        policy: () -> BookAccessPolicy,
    ): SqlFragment?

    /**
     * A per-row gate: [produce] takes the condition on a row from [BookAccessPolicy] — the
     * domain's single visibility rule. The [policy] thunk is resolved here (only for a gated
     * domain), never for an ungated one.
     */
    class PerRow(
        private val produce: (BookAccessPolicy, String, UserRole) -> SqlFragment?,
    ) : AccessFilterSpec {
        override val perRowGated: Boolean = true

        override fun fragment(
            userId: String,
            role: UserRole,
            policy: () -> BookAccessPolicy,
        ): SqlFragment? = produce(policy(), userId, role)
    }

    /**
     * A whole-domain role gate: non-admins get [HIDE_EVERY_ROW], admins get
     * `null` (no filter). Never touches [BookAccessPolicy] — the row content, not the caller's
     * access, is what makes it admin-only.
     */
    data object RoleGatedHide : AccessFilterSpec {
        override val perRowGated: Boolean = false

        override fun fragment(
            userId: String,
            role: UserRole,
            policy: () -> BookAccessPolicy,
        ): SqlFragment? = if (role.isAdmin()) null else HIDE_EVERY_ROW
    }
}

/**
 * The declared access-filter catalog: every gated wire domain → how its catch-up/digest filter is
 * produced. A field rename in any visibility predicate ripples through this single map, not
 * per-route. An ungated domain is simply absent — the lookup returns `null` (no filter).
 */
internal val ACCESS_FILTERS: Map<String, AccessFilterSpec> =
    mapOf(
        BOOKS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::bookRowFilter),
        ACTIVITIES_DOMAIN to AccessFilterSpec.PerRow(::activitiesAccessFilter),
        COLLECTIONS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::collectionRowFilter),
        COLLECTION_SHARES_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::collectionGrantRowFilter),
        COLLECTION_BOOKS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::collectionBookRowFilter),
        BOOK_TAGS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::bookKeyedRowFilter),
        BOOK_MOODS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::bookKeyedRowFilter),
        BOOK_RATINGS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::bookKeyedRowFilter),
        BOOK_EXTERNAL_RATINGS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::bookKeyedRowFilter),
        ENTITIES_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::entityRowFilter),
        WORLD_EVENTS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::worldEventRowFilter),
        READING_ORDER_BOOKS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::bookKeyedRowFilter),
        READING_ORDER_PARTS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::bookKeyedRowFilter),
        SITTINGS_DOMAIN to AccessFilterSpec.PerRow(BookAccessPolicy::bookKeyedRowFilter),
        LIBRARY_FOLDERS_DOMAIN to AccessFilterSpec.RoleGatedHide,
        ADMIN_USER_ROSTER_DOMAIN to AccessFilterSpec.RoleGatedHide,
    )

/**
 * The wire domain names whose sync catch-up/digest is access-filtered **per row** — exactly the
 * domains that oblige a client-side `AccessGate`. Read at runtime by `AccessGateParitySpec`, which
 * asserts this set equals the client catalog's gated domains — a data comparison, no source parsing.
 */
val perRowAccessGatedSyncDomains: Set<String>
    get() = ACCESS_FILTERS.filterValues { it.perRowGated }.keys

/**
 * The wire domain names hidden wholesale from non-admins by role — whole-domain gates that hold
 * no member rows and so need no client `AccessGate` (`AccessGateParitySpec`'s conscious-edit
 * exempt set).
 */
val roleGatedSyncDomains: Set<String>
    get() = ACCESS_FILTERS.filterValues { !it.perRowGated }.keys

/**
 * The access filter for [domainName]'s catch-up/digest, scoped to `(userId, role)` — or `null`
 * for an ungated domain (or an admin, who sees all). A pure lookup into [ACCESS_FILTERS].
 *
 * [policy] is a thunk, resolved only for a per-row gated domain: an ungated (absent) or role-gated
 * domain never touches it, so harnesses that drive only such domains need not register a
 * [BookAccessPolicy] (mirrors the firehose thunk).
 */
internal fun accessFilterFor(
    domainName: String,
    userId: String,
    role: UserRole,
    policy: () -> BookAccessPolicy,
): SqlFragment? = ACCESS_FILTERS[domainName]?.fragment(userId, role, policy)

/**
 * The `activities` access condition: a row is visible iff its `book_id` is null (public) or its book is
 * visible. Returns null for ROOT/ADMIN (unconstrained). Extracted so the catch-up/digest read, the firehose
 * gate's sibling logic, and their tests all share one visibility definition.
 */
internal fun activitiesAccessFilter(
    policy: BookAccessPolicy,
    userId: String,
    role: UserRole,
): SqlFragment? =
    policy.bookKeyedRowFilter(userId, role)?.let { onVisibleBook ->
        SqlFragment(
            sql = "$GATED_ROW.book_id IS NULL OR (${onVisibleBook.sql})",
            args = onVisibleBook.args,
        )
    }

/** Page-size bounds for a catch-up pull; the client's requested limit is clamped into this range. */
internal const val MIN_PAGE_LIMIT = 1
internal const val MAX_PAGE_LIMIT = 5000

/**
 * The storage column a [TargetedMatch] resolves to.
 *
 * The mapping lives server-side on purpose: the wire carries the contract enum, never a column
 * name, so storage identifiers stay out of the permanent client-facing API.
 */
internal val TargetedMatch.column: String
    get() =
        when (this) {
            TargetedMatch.ID -> "id"
            TargetedMatch.COLLECTION_ID -> "collection_id"
            TargetedMatch.BOOK_ID -> "book_id"
        }

/**
 * Whether [domain] rows actually carry this match's column.
 *
 * Honouring a match against a column a domain does not have would be a SQL error, so the
 * allowlists are the guard — and they stay deliberately narrow: a domain is listed only when a
 * real caller targets it, not merely because the column happens to exist.
 */
internal fun TargetedMatch.isSupportedFor(domain: String): Boolean =
    when (this) {
        TargetedMatch.ID -> true
        TargetedMatch.COLLECTION_ID -> domain in COLLECTION_ID_MATCH_DOMAINS
        TargetedMatch.BOOK_ID -> domain in BOOK_ID_MATCH_DOMAINS
    }
