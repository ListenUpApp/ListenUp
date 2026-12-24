package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.api.sync.ReadingOrderPartSyncPayload
import com.calypsan.listenup.api.sync.SyncPage
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.PermissionPolicy
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.sync.ReadingOrderBookRepository
import com.calypsan.listenup.server.sync.ReadingOrderFollowRepository
import com.calypsan.listenup.server.sync.ReadingOrderPartMarkRepository
import com.calypsan.listenup.server.sync.ReadingOrderPartRepository
import com.calypsan.listenup.server.sync.ReadingOrderRepository
import com.calypsan.listenup.server.sync.SyncStreamServiceImpl
import com.calypsan.listenup.server.testing.SqlTestDatabases
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Clock

/** Everything a reading-order service test needs, over one test database and one change bus. */
internal data class ReadingOrderDeps(
    val dbs: SqlTestDatabases,
    val orders: ReadingOrderRepository,
    val members: ReadingOrderBookRepository,
    val parts: ReadingOrderPartRepository,
    val marks: ReadingOrderPartMarkRepository,
    val follows: ReadingOrderFollowRepository,
    val hierarchy: HierarchyDeps,
    /** What the service reads through when it edits entries; a test swaps in one that something lands before. */
    val serviceDb: ListenUpDatabase = dbs.sql,
    val clock: Clock = Clock.System,
) {
    /** The service as [userId] with [role]. */
    fun serviceAs(
        userId: String,
        role: UserRole = UserRole.MEMBER,
    ): ReadingOrderServiceImpl =
        ReadingOrderServiceImpl(
            orders = orders,
            members = members,
            parts = parts,
            marks = marks,
            follows = follows,
            seriesRepo = hierarchy.seriesRepo,
            sqlDb = serviceDb,
            accessPolicy = BookAccessPolicy(dbs.sql, dbs.driver),
            permissionPolicy = PermissionPolicy(dbs.sql),
            principal = PrincipalProvider { UserPrincipal(UserId(userId), SessionId("s-$userId"), role) },
            clock = clock,
        )

    /** Live member book ids of [orderId], first to last. */
    suspend fun bookIdsOf(orderId: String): List<String> = members.liveMembers(orderId).map { it.bookId }
}

internal fun makeReadingOrderDeps(dbs: SqlTestDatabases): ReadingOrderDeps {
    val hierarchy = makeHierarchyDeps(dbs)
    val registry = hierarchy.registry
    return ReadingOrderDeps(
        dbs = dbs,
        orders = hierarchy.readingOrders,
        members = ReadingOrderBookRepository(dbs.sql, hierarchy.bus, registry, dbs.driver),
        parts = hierarchy.readingOrderParts,
        marks = ReadingOrderPartMarkRepository(dbs.sql, hierarchy.bus, registry),
        follows = ReadingOrderFollowRepository(dbs.sql, hierarchy.bus, registry),
        hierarchy = hierarchy,
    )
}

/** Cosmere > Mistborn. */
internal data class CosmereIds(
    val cosmere: SeriesId,
    val mistborn: SeriesId,
    val discworld: SeriesId,
)

/**
 * Cosmere > Mistborn (books `tfe`, `woa`), Cosmere's own book `elantris`, and Discworld (book `cog`)
 * outside it. The caller seeds the library and folder first (`sql.seedTestLibraryAndFolder()`).
 */
internal suspend fun ReadingOrderDeps.seedCosmere(): CosmereIds {
    val cosmere = hierarchy.seriesRepo.resolveOrCreate("Cosmere")
    val mistborn = hierarchy.seriesRepo.resolveOrCreate("Mistborn")
    val discworld = hierarchy.seriesRepo.resolveOrCreate("Discworld")
    hierarchy.place(mistborn, parent = cosmere, position = 0)
    [
        bookInSeries("tfe", mistborn, 1.0),
        bookInSeries("woa", mistborn, 2.0),
        bookInSeries("elantris", cosmere, 1.0),
        bookInSeries("cog", discworld, 1.0),
    ].forEach { hierarchy.bookRepo.upsert(it).shouldBeInstanceOf<AppResult.Success<*>>() }
    return CosmereIds(cosmere, mistborn, discworld)
}

/** Lantern Coast, its sub-series, and a series outside it. */
internal data class LanternCoastIds(
    val coast: SeriesId,
    val harbour: SeriesId,
)

/**
 * The series the tests about parts use: Lantern Coast > Harbour Lights (books `harbour`, `beacon`), Lantern Coast's own
 * book `tides`, and Far Shelves (book `guest`) outside it. The caller seeds the library and folder first.
 */
internal suspend fun ReadingOrderDeps.seedLanternCoast(): LanternCoastIds {
    val coast = hierarchy.seriesRepo.resolveOrCreate("Lantern Coast")
    val harbour = hierarchy.seriesRepo.resolveOrCreate("Harbour Lights")
    hierarchy.place(harbour, parent = coast, position = 0)
    [
        bookInSeries("harbour", harbour, 1.0),
        bookInSeries("beacon", harbour, 2.0),
        bookInSeries("tides", coast, 1.0),
        bookInSeries("guest", hierarchy.seriesRepo.resolveOrCreate("Far Shelves"), 1.0),
    ].forEach { hierarchy.bookRepo.upsert(it).shouldBeInstanceOf<AppResult.Success<*>>() }
    return LanternCoastIds(coast, harbour)
}

/** One minute, the length most chapters have in the tests about parts. */
internal const val MINUTE = 60_000L

/** The collection the tests take parts from: six chapters of ten minutes in `tales`, one of Lantern Coast's own books. */
internal val STORIES = ["The Clockmaker", "Glass Harbour 1", "Glass Harbour 2", "Glass Harbour 3", "Winter Bees", "The Last Lamp"]

/** [titles] one after the other from [startMs], ten minutes each. */
internal fun chaptersNamed(
    titles: List<String>,
    startMs: Long = 0,
): List<BookChapterPayload> =
    titles.mapIndexed { i, title ->
        BookChapterPayload(id = "", title = title, duration = 10 * MINUTE, startTime = startMs + i * 10 * MINUTE)
    }

/** [STORIES] after a new preface of five minutes, so that each starts later and has the next number. */
internal fun storiesAfterAPreface(): List<BookChapterPayload> =
    [BookChapterPayload(id = "", title = "Preface", duration = 5 * MINUTE, startTime = 0)] +
        chaptersNamed(STORIES, startMs = 5 * MINUTE)

/** Stores [book] with [chapters], as a scan or a chapter edit would. */
internal suspend fun ReadingOrderDeps.scanStories(
    series: SeriesId,
    chapters: List<BookChapterPayload> = chaptersNamed(STORIES),
    book: String = "tales",
) {
    val end = chapters.lastOrNull()?.let { it.startTime + it.duration } ?: MINUTE
    hierarchy.bookRepo
        .upsert(bookInSeries(book, series, 9.0).copy(chapters = chapters, totalDuration = end))
        .shouldBeInstanceOf<AppResult.Success<*>>()
}

/** The chapter [number] of `tales` as [scanStories] first stored it. */
internal fun storyChapter(number: Int) =
    ReadingOrderPartChapter(number, STORIES[number - 1], (number - 1) * 10 * MINUTE)

/** Chapters [first] to [last] of `tales`. */
internal fun stories(
    first: Int,
    last: Int = first,
    name: String = "Part $first-$last",
) = ReadingOrderPart(BookId("tales"), name, storyChapter(first), storyChapter(last))

/** The order the tests about parts edit. */
internal val PARTED = ReadingOrderId("ro")

/** Makes [PARTED] on Lantern Coast, with `tales` scanned, and returns the maker's service. */
internal suspend fun ReadingOrderDeps.partedOrder(): ReadingOrderServiceImpl {
    val ids = seedLanternCoast()
    scanStories(ids.coast)
    val svc = serviceAs("simon", UserRole.ADMIN)
    svc.createReadingOrder(PARTED, ids.coast, "The Long Way Round").shouldBeInstanceOf<AppResult.Success<Unit>>()
    return svc
}

/** Adds the whole book [book] as [entry]. */
internal suspend fun ReadingOrderServiceImpl.add(
    entry: String,
    book: String,
) {
    addBookToReadingOrder(PARTED, BookId(book), ReadingOrderEntryId(entry))
        .shouldBeInstanceOf<AppResult.Success<Unit>>()
}

/** Adds [part] as [entry]. */
internal suspend fun ReadingOrderServiceImpl.add(
    entry: String,
    part: ReadingOrderPart,
) {
    addReadingOrderPart(PARTED, ReadingOrderEntryId(entry), part).shouldBeInstanceOf<AppResult.Success<Unit>>()
}

/** Every live entry id of [PARTED], whole books and parts together, first to last. */
internal suspend fun ReadingOrderDeps.sequence(): List<String> =
    (
        members.liveMembers(PARTED.value).map { it.id to it.position } +
            parts.liveParts(PARTED.value).map { it.id to it.position }
    ).sortedBy { [_, position] -> position }
        .map { [id, _] -> id }

/** What a device of [userId] can pull: production's own sync service over the test's repositories. */
internal fun ReadingOrderDeps.syncAs(
    userId: String,
    role: UserRole = UserRole.MEMBER,
) = SyncStreamServiceImpl(
    bus = hierarchy.bus,
    registry = hierarchy.registry,
    bookAccessPolicy = { BookAccessPolicy(dbs.sql, dbs.driver) },
    principal = PrincipalProvider { UserPrincipal(UserId(userId), SessionId("s-$userId"), role) },
)

/** Everything in [domain] a device of this service gets from the very start, two rows to a page, as it is on the wire. */
internal suspend fun SyncStreamServiceImpl.pullAll(domain: String): List<String> {
    val rows = mutableListOf<String>()
    var since = 0L
    do {
        val page = pullDomain(domain, since, limit = 2).shouldBeInstanceOf<AppResult.Success<SyncPage>>().data
        rows += page.items
        since = page.nextCursor ?: since
    } while (page.hasMore)
    return rows
}

/** The ids of the live parts [userId] receives. */
internal suspend fun ReadingOrderDeps.partsSeenBy(
    userId: String,
    role: UserRole = UserRole.MEMBER,
): List<String> =
    syncAs(userId, role)
        .pullAll("reading_order_parts")
        .map { contractJson.decodeFromString<ReadingOrderPartSyncPayload>(it) }
        .filter { it.deletedAt == null }
        .map { it.id }
