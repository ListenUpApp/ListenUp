package com.calypsan.listenup.server.services

/**
 * How a `book_id`-owning table behaves when its parent book is **soft-removed** ([BookRepository.softDelete]).
 *
 * This registry is the declared companion to the removal cascade. `BookRepositorySoftDeleteCascadeTest`
 * proves the *behaviour*; [BookCascadeRegistryParityTest] proves this **map stays complete** — schema
 * introspection fails the build the moment a new `book_id` table is added without a considered
 * disposition here. That parity is the guard that would have caught the moods/collection_books cascade
 * gap directly: a new table can no longer silently escape the removal decision.
 */
internal enum class RemovalDisposition {
    /**
     * A user-facing membership junction whose live rows are **tombstoned** by
     * [BookRepository.softDelete] and **revived** by [BookRepository.reviveByIds] (floored on the
     * removal instant), so clients receive per-row tombstones and a remove-then-rescan restores the
     * membership. The dead book must leave these — visibility, counts, and the access union all key
     * off live rows here. Verified behaviourally per table by [BookCascadeRegistryParityTest].
     */
    CASCADE_TOMBSTONED,

    /**
     * A child owned by the book aggregate (FK `ON DELETE CASCADE`), rewritten wholesale on every
     * rescan. It is **not** an independent soft-delete cascade target: under a tombstoned parent its
     * rows are unreachable (the parent hides them) and they are rebuilt on re-ingest. Adding one of
     * these is a book-aggregate change, not an access change.
     */
    HARD_CHILD,

    /**
     * User-owned data keyed by `book_id` that **deliberately survives** a book removal — playback
     * positions, read history, listening events, activity, shelf placement, active sessions. It is
     * not a cascade target: a re-added book keeps the user's position and history (the never-stranded
     * contract), and a dead book never surfaces because every read path gates on live books.
     */
    USER_DATA,
}

/**
 * The authoritative disposition of **every** table that carries a `book_id` column, keyed by table
 * name. [BookCascadeRegistryParityTest] asserts this key set equals the set discovered by live schema
 * introspection — in **both** directions — so a new `book_id` table forces an explicit entry here (and,
 * if [RemovalDisposition.CASCADE_TOMBSTONED], a wired soft-delete/revive proven by that same test).
 */
internal val bookIdTableDispositions: Map<String, RemovalDisposition> =
    mapOf(
        // ── Membership junctions the removal cascade tombstones + revives ──
        "book_tags" to RemovalDisposition.CASCADE_TOMBSTONED,
        "book_moods" to RemovalDisposition.CASCADE_TOMBSTONED,
        "collection_books" to RemovalDisposition.CASCADE_TOMBSTONED,
        // Story World entities homed on the book (home_book_id): tombstoned with the book, with a history
        // row (no actor), and revived if the book is re-added — the user's curation is never stranded by a
        // rescan. Series-homed entities are untouched by a book removal.
        "entities" to RemovalDisposition.CASCADE_TOMBSTONED,
        // Story World events homed on, or anchored to, the book: tombstoned with it (history row, no actor) and
        // revived if the book is re-added. Events elsewhere in its series are untouched.
        "world_events" to RemovalDisposition.CASCADE_TOMBSTONED,
        // ── Book-aggregate children, rewritten on rescan (FK ON DELETE CASCADE) ──
        "book_audio_files" to RemovalDisposition.HARD_CHILD,
        "book_chapters" to RemovalDisposition.HARD_CHILD,
        "book_contributors" to RemovalDisposition.HARD_CHILD,
        "book_series_memberships" to RemovalDisposition.HARD_CHILD,
        "book_genres" to RemovalDisposition.HARD_CHILD,
        "book_documents" to RemovalDisposition.HARD_CHILD,
        "pending_book_genres" to RemovalDisposition.HARD_CHILD,
        // Sidecar write-state: server-internal round-trip bookkeeping (FK ON DELETE CASCADE),
        // rewritten by the SidecarWriter on every curation flush. Under a tombstoned parent the
        // row is inert (the reader only consults it for hash-skip, and a matching hash on a
        // still-on-disk file is still the truth); a hard delete removes it via the FK.
        "sidecar_write_state" to RemovalDisposition.HARD_CHILD,
        // Merge receipts: server-internal record of what a series/genre merge moved (FK ON DELETE
        // CASCADE). Never rewritten on rescan, but inert under a tombstoned parent the same way —
        // undo restores only LIVE books, so a removed book's receipt row is simply skipped — and a
        // hard delete removes it via the FK.
        "series_merge_receipt_books" to RemovalDisposition.HARD_CHILD,
        "genre_merge_receipt_books" to RemovalDisposition.HARD_CHILD,
        // ── User-owned data that survives removal (never-stranded) ──
        "playback_positions" to RemovalDisposition.USER_DATA,
        "book_reads" to RemovalDisposition.USER_DATA,
        "listening_events" to RemovalDisposition.USER_DATA,
        "activities" to RemovalDisposition.USER_DATA,
        // A sitting is listening history, like the activity row it stands for: it survives the book's removal,
        // is hidden while the book is gone (the access filter only admits live books) and returns with it.
        "sittings" to RemovalDisposition.USER_DATA,
        "shelf_books" to RemovalDisposition.USER_DATA,
        // A book's place in a reading order (#962) follows shelf_books: it survives the book's removal, is hidden
        // while the book is gone (the access filter only admits live books), and the book returns to its place.
        "reading_order_books" to RemovalDisposition.USER_DATA,
        // So does part of a book (#1728).
        "reading_order_parts" to RemovalDisposition.USER_DATA,
        "active_sessions" to RemovalDisposition.USER_DATA,
        // The current listen-through's start and whether its real start was announced — user history
        // like playback_positions: a removed-then-re-added book continues the same listen-through.
        "listen_throughs" to RemovalDisposition.USER_DATA,
        // A listener's rating survives the book's removal and returns with it, like read history; a
        // removed book's ratings are hidden because the access filter only admits live books.
        "book_ratings" to RemovalDisposition.USER_DATA,
        // The enum's wording is about user data, but the behaviour is what's wanted: the rows survive
        // a removal, stay hidden while the book is gone (the access filter only admits live books),
        // and come back with it. The next sweep refreshes them anyway.
        "book_external_ratings" to RemovalDisposition.USER_DATA,
        // Sweep-attempt bookkeeping (FK ON DELETE CASCADE): server-internal memory of the last time
        // ExternalRatingsFetcher looked at a book, kept only so the nightly sweep doesn't re-visit it
        // immediately. Inert under a tombstoned parent — the sweep already excludes non-live books —
        // and a hard delete removes it via the FK, same reasoning as sidecar_write_state.
        "external_rating_attempts" to RemovalDisposition.HARD_CHILD,
        // Hardcover push bookkeeping (FK ON DELETE CASCADE): which Hardcover book this user's copy is
        // matched to, and the pushes still waiting for Hardcover. Inert under a tombstoned parent —
        // nothing new is queued for a book nobody can play — and a hard delete removes both via the FK.
        "hardcover_book_links" to RemovalDisposition.HARD_CHILD,
        "hardcover_outbox" to RemovalDisposition.HARD_CHILD,
        // Every Hardcover read ListenUp opened or continued. Deliberately NOT tied to the book: a book
        // removed and re-added under a new id must still recognise its own pushes when B3 pulls, or
        // ListenUp's reads would come back as "read on Hardcover".
        "hardcover_pushed_reads" to RemovalDisposition.USER_DATA,
        // What Hardcover's Want to Read put on a shelf (FK ON DELETE CASCADE): server-internal provenance.
        // Inert under a tombstoned parent — the access gate keeps a removed book off the shelf and the full
        // pull's sweep takes its record away — and a hard delete removes it via the FK.
        "hardcover_shelf_entries" to RemovalDisposition.HARD_CHILD,
        // The books a listener keeps off Hardcover (#1541): their choice, so it survives a removal and comes
        // back with the book, like a rating. Every query joins to live books, so a removed book is never
        // listed or counted; a hard delete removes the row via the FK.
        "hardcover_book_exclusions" to RemovalDisposition.USER_DATA,
    )
