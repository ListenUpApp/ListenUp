package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.client.test.db.passThroughTransactionRunner
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.SyncError
import com.calypsan.listenup.client.data.auth.invalidatesSession
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.api.sync.SyncPage
import com.calypsan.listenup.api.sync.Tag
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.SyncCursorDao
import com.calypsan.listenup.client.data.local.db.SyncCursorEntity
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/**
 * Verifies [SyncCatchUpClient] drains RPC catch-up pages until `hasMore == false`,
 * advances the per-domain cursor incrementally, routes tombstones via [Tombstoned],
 * and iterates every domain in [ClientSyncDomainRegistry] for `catchUpAll`.
 *
 * Uses a [FakeSyncStreamService] over `RpcChannel.forTest` and a fake `SyncCursorDao`
 * so the test runs in commonTest with no Room dependency.
 */
class SyncCatchUpClientTest :
    FunSpec({

        fun tagHandler(seenItems: MutableList<Pair<Tag, Boolean>>): SyncDomainHandler<Tag> =
            object : SyncDomainHandler<Tag> {
                override val domainName = "tags"
                override val payloadSerializer = Tag.serializer()

                override fun syncId(item: Tag): String = item.id

                override suspend fun onEvent(event: SyncEvent<Tag>): AppResult<Unit> = AppResult.Success(Unit)

                override suspend fun onCatchUpItem(
                    item: Tag,
                    isTombstone: Boolean,
                ): AppResult<Unit> {
                    seenItems += item to isTombstone
                    return AppResult.Success(Unit)
                }

                override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>> = []
            }

        test("catchUp drains all pages until hasMore is false; cursor advances per page") {
            runTest {
                val seenItems = mutableListOf<Pair<Tag, Boolean>>()
                val handler = tagHandler(seenItems)
                val store = SyncCursorStore(InMemorySyncCursorDao())
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> =
                            when (since) {
                                0L -> {
                                    AppResult.Success(
                                        syncPageOf(
                                            domain = "tags",
                                            serializer = Tag.serializer(),
                                            items =
                                                [
                                                    Tag("a", "alpha", "alpha", 1L, 100L),
                                                    Tag("b", "beta", "beta", 2L, 200L),
                                                ],
                                            nextCursor = 2L,
                                            hasMore = true,
                                        ),
                                    )
                                }

                                2L -> {
                                    AppResult.Success(
                                        syncPageOf(
                                            domain = "tags",
                                            serializer = Tag.serializer(),
                                            items = [Tag("c", "gamma", "gamma", 3L, 300L, deletedAt = 300L)],
                                            nextCursor = 3L,
                                            hasMore = false,
                                        ),
                                    )
                                }

                                else -> {
                                    error("unexpected since=$since")
                                }
                            }
                    }
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )

                val result = catchUp.catchUp(handler)

                result.shouldBeInstanceOf<AppResult.Success<Unit>>()
                seenItems.map { it.first.id } shouldContainExactly ["a", "b", "c"]
                seenItems.last().second shouldBe true
                store.getCursor("tags") shouldBe 3L
            }
        }

        fun emptyPullService(): FakeSyncStreamService =
            object : FakeSyncStreamService() {
                override suspend fun pullDomain(
                    domain: String,
                    since: Long,
                    limit: Int,
                ): AppResult<SyncPage> =
                    AppResult.Success(
                        syncPageOf(
                            domain = "tags",
                            serializer = Tag.serializer(),
                            items = [],
                            nextCursor = null,
                            hasMore = false,
                        ),
                    )
            }

        test("a completed pull of an empty domain creates its cursor at the starting point") {
            runTest {
                val store = SyncCursorStore(InMemorySyncCursorDao())
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(emptyPullService()),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )

                catchUp.catchUp(tagHandler(mutableListOf())).shouldBeInstanceOf<AppResult.Success<Unit>>()

                store.getCursor("tags") shouldBe 0L
            }
        }

        test("a failed first pull creates no cursor") {
            runTest {
                val store = SyncCursorStore(InMemorySyncCursorDao())
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> = AppResult.Failure(TransportError.NetworkUnavailable())
                    }
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )

                catchUp.catchUp(tagHandler(mutableListOf())).shouldBeInstanceOf<AppResult.Failure>()

                store.getCursor("tags") shouldBe null
            }
        }

        test("a live frame then advances the cursor an empty pull created") {
            runTest {
                val store = SyncCursorStore(InMemorySyncCursorDao())
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(emptyPullService()),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )
                catchUp.catchUp(tagHandler(mutableListOf()))

                liveFrameCursorAdvance(store)("tags", 7L)

                store.getCursor("tags") shouldBe 7L
            }
        }

        test("catchUp stops instead of looping forever when the server returns hasMore=true with nextCursor=null") {
            runTest {
                val seenItems = mutableListOf<Pair<Tag, Boolean>>()
                val handler = tagHandler(seenItems)
                val store = SyncCursorStore(InMemorySyncCursorDao())
                var requestCount = 0
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> {
                            requestCount++
                            // Cap the loop so a REGRESSION fails cleanly (returns Failure) instead of
                            // hanging the suite. With the fix, only the first request is ever made.
                            check(requestCount <= 3) { "paging did not terminate: made $requestCount identical requests" }
                            return AppResult.Success(
                                syncPageOf(
                                    domain = "tags",
                                    serializer = Tag.serializer(),
                                    items = [Tag("a", "alpha", "alpha", 1L, 100L)],
                                    // No cursor to advance to, yet the server claims more pages — the
                                    // malformed contract that made `since` never move and spun the loop.
                                    nextCursor = null,
                                    hasMore = true,
                                ),
                            )
                        }
                    }
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )

                val result = catchUp.catchUp(handler)

                result.shouldBeInstanceOf<AppResult.Success<Unit>>()
                requestCount shouldBe 1 // broke after the first page instead of re-fetching forever
            }
        }

        test("catchUpTransient fails rather than looping, or passing part of a domain off as all of it, on that page") {
            runTest {
                var requestCount = 0
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> {
                            requestCount++
                            // Capped so that a regression ends instead of hanging the suite.
                            check(requestCount <= 3) { "paging did not terminate: made $requestCount identical requests" }
                            return AppResult.Success(
                                syncPageOf(
                                    domain = "tags",
                                    serializer = Tag.serializer(),
                                    items = [Tag("a", "alpha", "alpha", 1L, 100L)],
                                    nextCursor = null,
                                    hasMore = true,
                                ),
                            )
                        }
                    }
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = SyncCursorStore(InMemorySyncCursorDao()),
                        transactionRunner = passThroughTransactionRunner(),
                    )

                val result = catchUp.catchUpTransient(tagHandler(mutableListOf()))

                // Its callers remove every local row it doesn't name.
                result
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<TransportError.DataMalformed>()
                requestCount shouldBe 1
            }
        }

        test("tombstone item triggers handler.onCatchUpItem with isTombstone = true") {
            runTest {
                val seenItems = mutableListOf<Pair<Tag, Boolean>>()
                val handler = tagHandler(seenItems)
                val store = SyncCursorStore(InMemorySyncCursorDao())
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> =
                            AppResult.Success(
                                syncPageOf(
                                    domain = "tags",
                                    serializer = Tag.serializer(),
                                    items =
                                        [
                                            Tag("alive", "current", "current", 10L, 1000L, deletedAt = null),
                                            Tag("dead", "removed", "removed", 11L, 1100L, deletedAt = 1100L),
                                        ],
                                    nextCursor = 11L,
                                    hasMore = false,
                                ),
                            )
                    }
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )

                catchUp.catchUp(handler).shouldBeInstanceOf<AppResult.Success<Unit>>()

                seenItems.map { it.second } shouldContainExactly [false, true]
            }
        }

        test("domains() returns the server's domain list") {
            runTest {
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun listDomains(): AppResult<List<String>> = AppResult.Success(["books", "tags"])
                    }
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = SyncCursorStore(InMemorySyncCursorDao()),
                        transactionRunner = passThroughTransactionRunner(),
                    )

                val result = catchUp.domains()

                result.shouldBeInstanceOf<AppResult.Success<List<String>>>()
                result.data shouldContainExactly ["books", "tags"]
            }
        }

        test("catchUpAll iterates every registered domain") {
            runTest {
                val seenDomains = mutableListOf<String>()
                val tagsHandler =
                    object : SyncDomainHandler<Tag> {
                        override val domainName = "tags"
                        override val payloadSerializer = Tag.serializer()

                        override fun syncId(item: Tag): String = item.id

                        override suspend fun onEvent(event: SyncEvent<Tag>): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun onCatchUpItem(
                            item: Tag,
                            isTombstone: Boolean,
                        ): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>> = []
                    }
                val booksHandler =
                    object : SyncDomainHandler<Tag> {
                        override val domainName = "books"
                        override val payloadSerializer = Tag.serializer()

                        override fun syncId(item: Tag): String = item.id

                        override suspend fun onEvent(event: SyncEvent<Tag>): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun onCatchUpItem(
                            item: Tag,
                            isTombstone: Boolean,
                        ): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>> = []
                    }
                val registry = ClientSyncDomainRegistry()
                registry.register(tagsHandler)
                registry.register(booksHandler)

                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> {
                            seenDomains += domain
                            return AppResult.Success(
                                syncPageOf(domain, Tag.serializer(), [], nextCursor = null, hasMore = false),
                            )
                        }
                    }
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = SyncCursorStore(InMemorySyncCursorDao()),
                        transactionRunner = passThroughTransactionRunner(),
                    )

                catchUp.catchUpAll(registry).shouldBeInstanceOf<AppResult.Success<Unit>>()

                // Registry sorts domain names alphabetically.
                seenDomains shouldContainExactly ["books", "tags"]
            }
        }

        test("catchUpAll keeps going past a domain an older server does not have, and nothing session-shaped is reported") {
            // A client that knows the reading-order domains (#962) against a server that predates them:
            // every pull of those domains is UnknownDomain. The rest of the library must still sync, and
            // the failure must never read as a lost session.
            runTest {
                fun handler(name: String) =
                    object : SyncDomainHandler<Tag> {
                        override val domainName = name
                        override val payloadSerializer = Tag.serializer()

                        override fun syncId(item: Tag): String = item.id

                        override suspend fun onEvent(event: SyncEvent<Tag>): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun onCatchUpItem(
                            item: Tag,
                            isTombstone: Boolean,
                        ): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>> = []
                    }
                val registry = ClientSyncDomainRegistry()
                ["reading_order_books", "reading_order_follows", "reading_orders", "tags"].forEach {
                    registry.register(handler(it))
                }
                val pulled = mutableListOf<String>()
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> {
                            if (domain.startsWith("reading_order")) {
                                return AppResult.Failure(SyncError.UnknownDomain(domain = domain))
                            }
                            pulled += domain
                            return AppResult.Success(
                                syncPageOf(domain, Tag.serializer(), [], nextCursor = null, hasMore = false),
                            )
                        }
                    }
                val reported = mutableListOf<AppError>()
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = SyncCursorStore(InMemorySyncCursorDao()),
                        transactionRunner = passThroughTransactionRunner(),
                        reportConnectionIssue = { reported += it },
                    )

                catchUp.catchUpAll(registry).shouldBeInstanceOf<AppResult.Success<Unit>>()

                pulled shouldContainExactly ["tags"]
                reported.size shouldBe 3
                reported.none { it.invalidatesSession() } shouldBe true
            }
        }

        // A handler that fails onCatchUpItem for any item whose id is in [failIds]. [hasBackstop]
        // toggles digest participation — the sole lever the cursor-advance sites read to decide
        // whether a failed item may be skipped (digest reconcile re-pulls) or must be redelivered
        // via the cursor (OptOut domain: cursor is the only backstop).
        fun failingHandler(
            failIds: Set<String>,
            hasBackstop: Boolean,
        ): SyncDomainHandler<Tag> =
            object : SyncDomainHandler<Tag> {
                override val domainName = "tags"
                override val payloadSerializer = Tag.serializer()
                override val hasDigestBackstop = hasBackstop

                override fun syncId(item: Tag): String = item.id

                override suspend fun onEvent(event: SyncEvent<Tag>): AppResult<Unit> = AppResult.Success(Unit)

                override suspend fun onCatchUpItem(
                    item: Tag,
                    isTombstone: Boolean,
                ): AppResult<Unit> =
                    if (item.id in failIds) {
                        AppResult.Failure(
                            com.calypsan.listenup.api.error.SyncError
                                .SyncFailed(),
                        )
                    } else {
                        AppResult.Success(Unit)
                    }

                override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>>? = if (hasBackstop) [] else null
            }

        test("OptOut domain: a failed item holds the cursor at the last safe revision and stops paging") {
            runTest {
                val requestedSince = mutableListOf<Long>()
                // Rev 1 applies, rev 2 fails, rev 3 would apply — for an OptOut domain the cursor
                // must hold at rev 1 (last success before the hole) so pullSince(1) redelivers rev 2.
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> {
                            requestedSince += since
                            if (since != 0L) {
                                error("OptOut domain must NOT page past the hole (requested since=$since)")
                            }
                            return AppResult.Success(
                                syncPageOf(
                                    domain = "tags",
                                    serializer = Tag.serializer(),
                                    items =
                                        [
                                            Tag("a", "alpha", "alpha", 1L, 100L),
                                            Tag("fail", "beta", "beta", 2L, 200L),
                                            Tag("c", "gamma", "gamma", 3L, 300L),
                                        ],
                                    nextCursor = 3L,
                                    hasMore = true,
                                ),
                            )
                        }
                    }
                val store = SyncCursorStore(InMemorySyncCursorDao())
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )

                catchUp.catchUp(failingHandler(failIds = setOf("fail"), hasBackstop = false))

                // Cursor held at rev 1 (NOT advanced to nextCursor 3), and only page one was fetched.
                store.getCursor("tags") shouldBe 1L
                requestedSince shouldContainExactly [0L]
            }
        }

        test("OptOut domain: a first pull whose first item fails creates no cursor") {
            runTest {
                // Nothing applied, so nothing was pulled: a cursor here would claim the domain had synced.
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> =
                            AppResult.Success(
                                syncPageOf(
                                    domain = "tags",
                                    serializer = Tag.serializer(),
                                    items =
                                        [
                                            Tag("fail", "alpha", "alpha", 1L, 100L),
                                            Tag("b", "beta", "beta", 2L, 200L),
                                        ],
                                    nextCursor = 2L,
                                    hasMore = false,
                                ),
                            )
                    }
                val store = SyncCursorStore(InMemorySyncCursorDao())
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )

                catchUp.catchUp(failingHandler(failIds = setOf("fail"), hasBackstop = false))

                store.getCursor("tags") shouldBe null
            }
        }

        test("digest-participating domain: a failed item still advances the cursor past it (unchanged)") {
            runTest {
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> {
                            if (since != 0L) error("unexpected since=$since")
                            return AppResult.Success(
                                syncPageOf(
                                    domain = "tags",
                                    serializer = Tag.serializer(),
                                    items =
                                        [
                                            Tag("a", "alpha", "alpha", 1L, 100L),
                                            Tag("fail", "beta", "beta", 2L, 200L),
                                            Tag("c", "gamma", "gamma", 3L, 300L),
                                        ],
                                    nextCursor = 3L,
                                    hasMore = false,
                                ),
                            )
                        }
                    }
                val store = SyncCursorStore(InMemorySyncCursorDao())
                val catchUp =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = store,
                        transactionRunner = passThroughTransactionRunner(),
                    )

                catchUp.catchUp(failingHandler(failIds = setOf("fail"), hasBackstop = true))

                // Digest backstop present: cursor advances to nextCursor; reconcile re-pulls the drift.
                store.getCursor("tags") shouldBe 3L
            }
        }

        test("catchUpAll forwards each domain's typed failure to the report seam and completes every domain") {
            runTest {
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> = AppResult.Failure(AuthError.SessionExpired())
                    }

                fun minimalHandler(name: String): SyncDomainHandler<Tag> =
                    object : SyncDomainHandler<Tag> {
                        override val domainName = name
                        override val payloadSerializer = Tag.serializer()

                        override fun syncId(item: Tag): String = item.id

                        override suspend fun onEvent(event: SyncEvent<Tag>): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun onCatchUpItem(
                            item: Tag,
                            isTombstone: Boolean,
                        ): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>>? = null
                    }

                val registry = ClientSyncDomainRegistry()
                registry.register(minimalHandler("tags"))
                registry.register(minimalHandler("genres"))
                val reported = mutableListOf<AppError>()
                val client =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = SyncCursorStore(InMemorySyncCursorDao()),
                        transactionRunner = passThroughTransactionRunner(),
                        reportConnectionIssue = { reported += it },
                    )

                client.catchUpAll(registry)

                // Both domains were attempted (loop never aborts) and both failures surfaced typed.
                reported.map { it.code } shouldContainExactly ["AUTH_SESSION_EXPIRED", "AUTH_SESSION_EXPIRED"]
            }
        }

        test("catchUpAll reports a failed domain that has no digest backstop, and only that kind") {
            runTest {
                val service =
                    object : FakeSyncStreamService() {
                        override suspend fun pullDomain(
                            domain: String,
                            since: Long,
                            limit: Int,
                        ): AppResult<SyncPage> = AppResult.Failure(SyncError.SyncFailed())
                    }

                fun handlerNamed(
                    name: String,
                    backstop: Boolean,
                ): SyncDomainHandler<Tag> =
                    object : SyncDomainHandler<Tag> {
                        override val domainName = name
                        override val payloadSerializer = Tag.serializer()
                        override val hasDigestBackstop = backstop

                        override fun syncId(item: Tag): String = item.id

                        override suspend fun onEvent(event: SyncEvent<Tag>): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun onCatchUpItem(
                            item: Tag,
                            isTombstone: Boolean,
                        ): AppResult<Unit> = AppResult.Success(Unit)

                        override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>>? = if (backstop) [] else null
                    }

                val registry = ClientSyncDomainRegistry()
                registry.register(handlerNamed("positions", backstop = false))
                registry.register(handlerNamed("tags", backstop = true))
                val unbacked = mutableListOf<String>()
                val client =
                    SyncCatchUpClient(
                        channel = RpcChannel.forTest(service),
                        store = SyncCursorStore(InMemorySyncCursorDao()),
                        transactionRunner = passThroughTransactionRunner(),
                        onUnbackedDomainFailed = { unbacked += it },
                    )

                client.catchUpAll(registry)

                unbacked shouldContainExactly ["positions"]
            }
        }
    })

/**
 * In-memory [SyncCursorDao] for tests — sidesteps Room so the suite runs in
 * commonTest. Mirrors the DAO contract's behavior: get returns null for
 * unknown domains, set is upsert.
 */
private class InMemorySyncCursorDao : SyncCursorDao {
    private val cursors = mutableMapOf<String, Long>()

    override suspend fun getCursor(domainName: String): Long? = cursors[domainName]

    override suspend fun setCursor(entity: SyncCursorEntity) {
        cursors[entity.domainName] = entity.revision
    }

    override suspend fun setCursorMonotonic(
        domainName: String,
        revision: Long,
    ) {
        val current = cursors[domainName]
        if (current == null || revision > current) cursors[domainName] = revision
    }

    override suspend fun advanceExistingCursor(
        domainName: String,
        revision: Long,
    ) {
        val current = cursors[domainName] ?: return
        if (revision > current) cursors[domainName] = revision
    }

    override fun observeCursor(domainName: String): Flow<Long?> = flowOf(cursors[domainName])

    override suspend fun all(): List<SyncCursorEntity> =
        cursors.map {
            [
                domain,
                rev,
            ],
            ->
            SyncCursorEntity(
                domainName = domain,
                revision = rev,
            )
        }

    override suspend fun deleteAll() {
        cursors.clear()
    }
}
