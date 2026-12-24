package com.calypsan.listenup.server.sync

import com.calypsan.listenup.server.api.SYSTEM_TYPE_ALL_BOOKS
import com.calypsan.listenup.server.api.SYSTEM_TYPE_INBOX
import com.calypsan.listenup.server.services.ActivitySyncRepository
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.GenreRepository
import com.calypsan.listenup.server.services.LibraryFolderRepository
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.services.SittingRepository
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.seedTestUser
import kotlin.random.Random

private const val NORMAL = "NORMAL"
private const val DELETED_AT = 99L
private val SYSTEM_TYPES = setOf(SYSTEM_TYPE_ALL_BOOKS, SYSTEM_TYPE_INBOX)

internal data class SeededBook(
    val id: String,
    val deleted: Boolean = false,
)

internal data class SeededCollection(
    val id: String,
    val ownerId: String,
    val type: String = NORMAL,
    val deleted: Boolean = false,
)

internal data class SeededGrant(
    val id: String,
    val collectionId: String,
    val principalId: String,
    val principalType: String = "USER",
    val deleted: Boolean = false,
)

internal data class SeededMembership(
    val collectionId: String,
    val bookId: String,
    val deleted: Boolean = false,
)

internal data class SeededSeries(
    val id: String,
    val bookIds: List<String>,
    val deleted: Boolean = false,
)

/**
 * One stored row of a gated domain, with the answer the visibility rule gives for it.
 *
 * [bookIds] and [collectionId] are what a targeted match finds the row by. [visibleTo] says whether a member
 * may see the row's content; it is worked out from the seed in Kotlin, never read back from SQL.
 */
internal data class GatedRow(
    val id: String,
    val deleted: Boolean,
    val columns: Map<String, Any?>,
    val bookIds: Set<String> = [],
    val collectionId: String? = null,
    val revision: Long = 0L,
    val visibleTo: (String) -> Boolean,
)

/** Every row of one gated domain, in the [table] that stores it. */
internal data class GatedDomain(
    val name: String,
    val rows: List<GatedRow>,
    val table: String = name,
)

/**
 * A small library whose visibility is stated twice: here as plain Kotlin over the seed, and in the server as
 * SQL. Comparing the two is what makes a filter that shows one member another's private books fail a test.
 */
internal class AccessWorld(
    private val books: List<SeededBook>,
    private val collections: List<SeededCollection>,
    private val grants: List<SeededGrant>,
    private val memberships: List<SeededMembership>,
    private val series: List<SeededSeries>,
) {
    val bookIds: List<String> get() = books.map { it.id }
    val collectionIds: List<String> get() = collections.map { it.id }

    private fun reachesCollection(
        userId: String,
        collectionId: String,
    ): Boolean {
        val collection = collections.single { it.id == collectionId }
        if (collection.deleted) return false
        val granted =
            grants.any {
                it.collectionId == collectionId && it.principalType == "USER" && it.principalId == userId && !it.deleted
            }
        return collection.ownerId == userId || granted
    }

    private fun seesBook(
        userId: String,
        bookId: String,
    ): Boolean =
        books.none { it.id == bookId && it.deleted } &&
            memberships.any { it.bookId == bookId && !it.deleted && reachesCollection(userId, it.collectionId) }

    private fun seesSeries(
        userId: String,
        seriesId: String,
    ): Boolean {
        val home = series.single { it.id == seriesId }
        return !home.deleted && home.bookIds.any { seesBook(userId, it) }
    }

    private fun isLiveSystemCollection(collectionId: String): Boolean =
        collections.any { it.id == collectionId && it.type in SYSTEM_TYPES && !it.deleted }

    private fun seesGrant(
        userId: String,
        grant: SeededGrant,
    ): Boolean {
        val namesThem = grant.principalType == "USER" && grant.principalId == userId
        val ownsCollection = collections.any { it.id == grant.collectionId && it.ownerId == userId && !it.deleted }
        return (namesThem && !isLiveSystemCollection(grant.collectionId)) || ownsCollection
    }

    /** Every gated domain and its rows. The parity spec fails when a domain in [ACCESS_FILTERS] is missing here. */
    val domains: List<GatedDomain> =
        [
            GatedDomain(LIBRARY_FOLDERS_DOMAIN, folderRows()),
            GatedDomain(BOOKS_DOMAIN, bookRows()),
            GatedDomain(COLLECTIONS_DOMAIN, collectionRows()),
            GatedDomain(COLLECTION_SHARES_DOMAIN, grantRows(), table = "collection_grants"),
            GatedDomain(COLLECTION_BOOKS_DOMAIN, membershipRows()),
            GatedDomain(BOOK_TAGS_DOMAIN, bookKeyedRows { mapOf("tag_id" to it) }),
            GatedDomain(BOOK_MOODS_DOMAIN, bookKeyedRows { mapOf("mood_id" to it) }),
            GatedDomain(
                BOOK_RATINGS_DOMAIN,
                bookKeyedRows { variant ->
                    val rater = if (variant == LIVE_VARIANT) "owner" else "granted"
                    mapOf("user_id" to rater, "half_stars" to 5L, "rated_at" to 1L)
                },
            ),
            GatedDomain(
                BOOK_EXTERNAL_RATINGS_DOMAIN,
                bookKeyedRows {
                    mapOf("source" to it, "average" to 4.5, "count" to 3L, "enabled" to 1L, "fetched_at" to 1L)
                },
            ),
            GatedDomain(
                READING_ORDER_BOOKS_DOMAIN,
                bookKeyedRows { mapOf("reading_order_id" to "order", "position" to 0L) },
            ),
            GatedDomain(
                READING_ORDER_PARTS_DOMAIN,
                bookKeyedRows {
                    mapOf(
                        "reading_order_id" to "order",
                        "position" to 0L,
                        "name" to "a part",
                        "first_number" to 1L,
                        "first_title" to "One",
                        "first_start_ms" to 0L,
                        "last_number" to 1L,
                        "last_title" to "One",
                        "last_start_ms" to 0L,
                        "end_ms" to 1L,
                    )
                },
            ),
            GatedDomain(
                SITTINGS_DOMAIN,
                bookKeyedRows {
                    mapOf(
                        "user_id" to "owner",
                        "started_at" to 1L,
                        "ended_at" to 2L,
                        "listened_ms" to 1L,
                        "began_read" to "NONE",
                        "finished_read" to 0L,
                    )
                },
            ),
            GatedDomain(ACTIVITIES_DOMAIN, activityRows()),
            GatedDomain(ENTITIES_DOMAIN, entityRows()),
            GatedDomain(WORLD_EVENTS_DOMAIN, worldEventRows()),
            GatedDomain(ADMIN_USER_ROSTER_DOMAIN, rosterRows()),
        ].map { it.withShuffledRevisions() }

    private fun bookRows(): List<GatedRow> =
        books.map { book ->
            GatedRow(
                id = book.id,
                deleted = book.deleted,
                columns =
                    mapOf(
                        "library_id" to "library",
                        "folder_id" to "folder",
                        "title" to book.id,
                        "total_duration" to 1L,
                        "root_rel_path" to book.id,
                        "scanned_at" to 1L,
                    ),
            ) { userId -> seesBook(userId, book.id) }
        }

    private fun collectionRows(): List<GatedRow> =
        collections.map { collection ->
            GatedRow(
                id = collection.id,
                deleted = collection.deleted,
                columns =
                    mapOf(
                        "library_id" to "library",
                        "owner_id" to collection.ownerId,
                        "name" to collection.id,
                        "type" to collection.type,
                    ),
            ) { userId -> collection.type !in SYSTEM_TYPES && reachesCollection(userId, collection.id) }
        }

    private fun grantRows(): List<GatedRow> =
        grants.map { grant ->
            GatedRow(
                id = grant.id,
                deleted = grant.deleted,
                columns =
                    mapOf(
                        "collection_id" to grant.collectionId,
                        "principal_type" to grant.principalType,
                        "principal_id" to grant.principalId,
                        "granted_by_user_id" to "owner",
                    ),
            ) { userId -> seesGrant(userId, grant) }
        }

    private fun membershipRows(): List<GatedRow> =
        memberships.map { membership ->
            GatedRow(
                id = "${membership.collectionId}:${membership.bookId}",
                deleted = membership.deleted,
                columns = mapOf("collection_id" to membership.collectionId, "book_id" to membership.bookId),
                collectionId = membership.collectionId,
            ) { userId ->
                collections.single { it.id == membership.collectionId }.type !in SYSTEM_TYPES &&
                    reachesCollection(userId, membership.collectionId) &&
                    books.none { it.id == membership.bookId && it.deleted }
            }
        }

    /** A live and a deleted row for every book; [extra] fills the domain's own columns from the row's variant key. */
    private fun bookKeyedRows(extra: (String) -> Map<String, Any?>): List<GatedRow> =
        books.flatMap { book ->
            liveAndDeleted { variant, deleted ->
                GatedRow(
                    id = if (deleted) "${book.id}-gone" else otherBookId(book),
                    deleted = deleted,
                    columns = extra(variant) + ("book_id" to book.id),
                    bookIds = setOf(book.id),
                ) { userId -> seesBook(userId, book.id) }
            }
        }

    private fun activityRows(): List<GatedRow> {
        val common = mapOf("user_id" to "owner", "type" to "STARTED_BOOK")
        val public =
            liveAndDeleted { variant, deleted -> GatedRow("public-$variant", deleted, common) { true } }
        return bookKeyedRows { common } + public
    }

    private fun entityRows(): List<GatedRow> {
        val common = mapOf("kind" to "CHARACTER", "name" to "Someone")
        return homes().flatMap { home ->
            liveAndDeleted { variant, deleted ->
                GatedRow(
                    id = "${home.key}-$variant",
                    deleted = deleted,
                    columns = common + home.columns,
                    bookIds = home.touchedBookIds,
                    visibleTo = home.visibleTo,
                )
            }
        }
    }

    private fun worldEventRows(): List<GatedRow> {
        val common = mapOf("type" to "NOTE", "text" to "Something happened")
        return homes().flatMap { home ->
            val unanchored =
                liveAndDeleted { variant, deleted ->
                    GatedRow(
                        id = "${home.key}-$variant",
                        deleted = deleted,
                        columns = common + home.columns,
                        bookIds = home.touchedBookIds,
                        visibleTo = home.visibleTo,
                    )
                }
            val anchored =
                books.map { anchor ->
                    GatedRow(
                        id = "${home.key}@${anchor.id}",
                        deleted = false,
                        columns = common + home.columns + mapOf("book_id" to anchor.id, "position_ms" to 1L),
                        bookIds = home.touchedBookIds + anchor.id,
                    ) { userId -> home.visibleTo(userId) && seesBook(userId, anchor.id) }
                }
            unanchored + anchored
        }
    }

    private fun folderRows(): List<GatedRow> =
        liveAndDeleted { variant, deleted ->
            GatedRow(
                id = if (deleted) "folder-$variant" else "folder",
                deleted = deleted,
                columns = mapOf("library_id" to "library", "root_path" to "/$variant"),
            ) { false }
        }

    private fun rosterRows(): List<GatedRow> =
        liveAndDeleted { variant, deleted ->
            GatedRow(
                id = "roster-$variant",
                deleted = deleted,
                columns =
                    mapOf(
                        "email" to "$variant@example.com",
                        "display_name" to variant,
                        "role" to "MEMBER",
                        "status" to "ACTIVE",
                        "account_created_at" to 1L,
                    ),
            ) { false }
        }

    /** Where a Story World row lives: on a book, or on a series. */
    private data class Home(
        val key: String,
        val columns: Map<String, Any?>,
        val touchedBookIds: Set<String>,
        val visibleTo: (String) -> Boolean,
    )

    private fun homes(): List<Home> {
        val onBooks =
            books.map { book ->
                Home("on-${book.id}", mapOf("home_book_id" to book.id), setOf(book.id)) {
                    seesBook(it, book.id)
                }
            }
        val onSeries =
            series.map { home ->
                Home("on-${home.id}", mapOf("home_series_id" to home.id), home.bookIds.toSet()) {
                    seesSeries(it, home.id)
                }
            }
        return onBooks + onSeries
    }

    /**
     * The id of the next book along. A live row carries it as its own id, so a filter that reads the row's `id`
     * where it means the row's `book_id` answers for the wrong book and is caught.
     */
    private fun otherBookId(book: SeededBook): String = books[(books.indexOf(book) + 1) % books.size].id

    private fun liveAndDeleted(row: (variant: String, deleted: Boolean) -> GatedRow): List<GatedRow> =
        [row(LIVE_VARIANT, false), row(DELETED_VARIANT, true)]

    /** Writes the whole world through [dbs]. */
    fun seed(dbs: SqlTestDatabases) {
        ACCESS_WORLD_USERS.forEach { dbs.sql.seedTestUser(it) }
        dbs.sql.transaction {
            dbs.insert("libraries", mapOf("id" to "library", "name" to "Library", "created_at" to 1L))
            for (key in [LIVE_VARIANT, DELETED_VARIANT]) {
                dbs.insert("tags", stamped(key) + mapOf("name" to key, "slug" to key))
                dbs.insert("moods", stamped(key) + mapOf("name" to key, "slug" to key))
            }
            for (home in series) {
                dbs.insert(
                    "book_series",
                    stamped(home.id) +
                        mapOf(
                            "name" to home.id,
                            "normalized_name" to home.id,
                            "deleted_at" to DELETED_AT.takeIf { home.deleted },
                        ),
                )
            }
            dbs.insert(
                "reading_orders",
                stamped("order") +
                    mapOf(
                        "series_id" to series.first().id,
                        "name" to "o",
                        "normalized_name" to "o",
                        "created_by" to "owner",
                    ),
            )
            for (domain in domains) {
                domain.rows.forEach { row -> dbs.insert(domain.table, row.stored()) }
                if (domain.name == BOOKS_DOMAIN) dbs.insertSeriesMemberships()
            }
        }
    }

    private fun SqlTestDatabases.insertSeriesMemberships() {
        for (home in series) {
            home.bookIds.forEachIndexed { index, bookId ->
                insert(
                    "book_series_memberships",
                    mapOf("book_id" to bookId, "series_id" to home.id, "ordinal" to index.toLong()),
                )
            }
        }
    }

    companion object {
        const val LIVE_VARIANT = "live"
        const val DELETED_VARIANT = "gone"

        /** One case per way a book, collection or grant can be reachable or not. */
        fun handmade(): AccessWorld =
            AccessWorld(
                books =
                    [
                        SeededBook("b-owned"),
                        SeededBook("b-shared"),
                        SeededBook("b-private-and-shared"),
                        SeededBook("b-stranger"),
                        SeededBook("b-in-deleted-collection"),
                        SeededBook("b-taken-out"),
                        SeededBook("b-uncollected"),
                        SeededBook("b-everyone"),
                        SeededBook("b-inbox"),
                        SeededBook("b-inbox-granted"),
                        SeededBook("b-group-only"),
                        SeededBook("b-deleted", deleted = true),
                    ],
                collections =
                    [
                        SeededCollection("c-owned", "owner"),
                        SeededCollection("c-shared", "owner"),
                        SeededCollection("c-stranger", "stranger"),
                        SeededCollection("c-deleted", "owner", deleted = true),
                        SeededCollection("c-group", "stranger"),
                        SeededCollection("c-all", "admin", SYSTEM_TYPE_ALL_BOOKS),
                        SeededCollection("c-inbox", "admin", SYSTEM_TYPE_INBOX),
                        SeededCollection("c-old-inbox", "admin", SYSTEM_TYPE_INBOX, deleted = true),
                    ],
                grants =
                    [
                        SeededGrant("g-shared", "c-shared", "granted"),
                        SeededGrant("g-shared-revoked", "c-shared", "revoked", deleted = true),
                        SeededGrant("g-deleted-collection", "c-deleted", "granted"),
                        SeededGrant("g-group", "c-group", "outsider", principalType = "GROUP"),
                        SeededGrant("g-all-owner", "c-all", "owner"),
                        SeededGrant("g-all-granted", "c-all", "granted"),
                        SeededGrant("g-all-revoked", "c-all", "revoked"),
                        SeededGrant("g-all-outsider", "c-all", "outsider"),
                        SeededGrant("g-inbox", "c-inbox", "stranger"),
                        SeededGrant("g-old-inbox", "c-old-inbox", "granted"),
                    ],
                memberships =
                    [
                        SeededMembership("c-owned", "b-owned"),
                        SeededMembership("c-shared", "b-shared"),
                        SeededMembership("c-stranger", "b-private-and-shared"),
                        SeededMembership("c-shared", "b-private-and-shared"),
                        SeededMembership("c-stranger", "b-stranger"),
                        SeededMembership("c-deleted", "b-in-deleted-collection"),
                        SeededMembership("c-shared", "b-taken-out", deleted = true),
                        SeededMembership("c-all", "b-everyone"),
                        SeededMembership("c-inbox", "b-inbox"),
                        SeededMembership("c-old-inbox", "b-inbox-granted"),
                        SeededMembership("c-group", "b-group-only"),
                        SeededMembership("c-shared", "b-deleted"),
                        SeededMembership("c-all", "b-deleted"),
                    ],
                series =
                    [
                        SeededSeries("s-mixed", ["b-stranger", "b-shared", "b-owned"]),
                        SeededSeries("s-hidden", ["b-stranger", "b-uncollected"]),
                        SeededSeries("s-everyone", ["b-everyone"]),
                        SeededSeries("s-only-deleted-book", ["b-deleted"]),
                        SeededSeries("s-empty", []),
                        SeededSeries("s-deleted", ["b-everyone", "b-shared"], deleted = true),
                    ],
            )

        /** A world nobody chose, so combinations the handmade one never pairs up are compared too. */
        fun random(seed: Int): AccessWorld {
            val random = Random(seed)
            val books = List(8) { SeededBook("b$it", deleted = random.nextInt(5) == 0) }
            // At most one live collection of each system type may exist per library.
            val systemTypes = listOf(SYSTEM_TYPE_ALL_BOOKS, SYSTEM_TYPE_INBOX)
            val collections =
                List(7) { index ->
                    SeededCollection(
                        id = "c$index",
                        ownerId = ACCESS_WORLD_USERS.random(random),
                        type = systemTypes.getOrElse(index) { NORMAL },
                        deleted = random.nextInt(4) == 0,
                    )
                }
            val grants =
                collections.flatMap { collection ->
                    ACCESS_WORLD_USERS.filter { random.nextInt(3) == 0 }.map { userId ->
                        SeededGrant(
                            id = "g-${collection.id}-$userId",
                            collectionId = collection.id,
                            principalId = userId,
                            principalType = if (random.nextInt(5) == 0) "GROUP" else "USER",
                            deleted = random.nextInt(4) == 0,
                        )
                    }
                }
            val memberships =
                collections.flatMap { collection ->
                    books.filter { random.nextInt(4) == 0 }.map {
                        SeededMembership(collection.id, it.id, deleted = random.nextInt(4) == 0)
                    }
                }
            val series =
                List(4) { index ->
                    SeededSeries(
                        id = "s$index",
                        bookIds = books.map { book -> book.id }.filter { random.nextInt(3) == 0 },
                        deleted = random.nextInt(4) == 0,
                    )
                }
            return AccessWorld(books, collections, grants, memberships, series)
        }
    }
}

/** The members of an [AccessWorld], plus `admin`, who owns its system collections. */
internal val ACCESS_WORLD_USERS: List<String> =
    ["owner", "granted", "revoked", "outsider", "stranger", "newcomer", "admin"]

/** Every gated domain's repository, by wire name. */
internal fun SqlTestDatabases.gatedRepositories(): Map<String, SyncableRepo<*>> {
    val bus = ChangeBus()
    val registry = SyncRegistry()
    val repositories: List<SyncableRepo<*>> =
        [
            BookRepository(
                db = sql,
                bus = bus,
                registry = registry,
                driver = driver,
                contributorRepository = ContributorRepository(db = sql, bus = bus, registry = registry),
                seriesRepository = SeriesRepository(db = sql, bus = bus, registry = registry),
                genreRepository = GenreRepository(db = sql, bus = bus, registry = registry),
            ),
            ActivitySyncRepository(db = sql, bus = bus, registry = registry, driver = driver),
            CollectionRepository(db = sql, bus = bus, registry = registry, driver = driver),
            CollectionGrantRepository(db = sql, bus = bus, registry = registry, driver = driver),
            CollectionBookRepository(db = sql, bus = bus, registry = registry, driver = driver),
            BookTagRepository(db = sql, bus = bus, registry = registry, driver = driver),
            BookMoodRepository(db = sql, bus = bus, registry = registry, driver = driver),
            BookRatingRepository(db = sql, bus = bus, registry = registry, driver = driver),
            BookExternalRatingRepository(db = sql, bus = bus, registry = registry, driver = driver),
            EntityRepository(db = sql, bus = bus, registry = registry, driver = driver),
            WorldEventRepository(db = sql, bus = bus, registry = registry, driver = driver),
            ReadingOrderBookRepository(db = sql, bus = bus, registry = registry, driver = driver),
            ReadingOrderPartRepository(db = sql, bus = bus, registry = registry, driver = driver),
            SittingRepository(db = sql, bus = bus, registry = registry, driver = driver),
            LibraryFolderRepository(db = sql, bus = bus, registry = registry, driver = driver),
            AdminUserRosterRepository(db = sql, bus = bus, registry = registry, driver = driver),
        ]
    return repositories.associateBy { it.domainName }
}

/** Revisions in a fixed but arbitrary order, so visible, hidden and deleted rows share pages. */
private fun GatedDomain.withShuffledRevisions(): GatedDomain =
    copy(rows = rows.shuffled(Random(rows.size)).mapIndexed { index, row -> row.copy(revision = index + 1L) })

private fun GatedRow.stored(): Map<String, Any?> =
    stamped(id) + columns + mapOf("revision" to revision, "deleted_at" to DELETED_AT.takeIf { deleted })

private fun stamped(id: String): Map<String, Any?> =
    mapOf("id" to id, "revision" to 1L, "created_at" to 1L, "updated_at" to 1L)

private fun SqlTestDatabases.insert(
    table: String,
    row: Map<String, Any?>,
) {
    val values = row.values.toList()
    driver.execute(
        identifier = null,
        sql = "INSERT INTO $table (${row.keys.joinToString()}) VALUES (${values.joinToString { "?" }})",
        parameters = values.size,
        binders = { values.forEachIndexed { index, value -> bindRaw(index, value) } },
    )
}
