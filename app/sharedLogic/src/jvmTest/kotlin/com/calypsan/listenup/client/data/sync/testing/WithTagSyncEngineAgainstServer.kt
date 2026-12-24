package com.calypsan.listenup.client.data.sync.testing

import kotlinx.coroutines.flow.emptyFlow
import com.calypsan.listenup.client.data.sync.liveFrameCursorAdvance
import com.calypsan.listenup.api.SyncStreamService
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.ClientSyncDomainRegistry
import com.calypsan.listenup.client.data.sync.DomainDigestClient
import com.calypsan.listenup.client.data.sync.DomainPendingOperationSender
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.SyncCatchUpClient
import com.calypsan.listenup.client.data.sync.SyncCursorStore
import com.calypsan.listenup.client.data.sync.SyncEngine
import com.calypsan.listenup.client.data.sync.PresenceRefreshSignal
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.data.sync.SyncEventDispatcher
import com.calypsan.listenup.client.data.sync.SyncReconciler
import com.calypsan.listenup.client.data.sync.RpcSyncStreamClient
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.OutboxOpSender
import com.calypsan.listenup.client.data.sync.orSuccessIfNotFound
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.repository.TagRepositoryImpl
import com.calypsan.listenup.client.domain.repository.TagRepository as ClientTagRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.api.dto.TagMutation
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.core.TagId
import com.calypsan.listenup.server.api.createTagService
import com.calypsan.listenup.server.api.tagServiceScopedTo
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.server.db.DatabaseConfig
import com.calypsan.listenup.server.db.DatabaseFactory
import com.calypsan.listenup.server.db.sqldelight.DriverFactory
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase as ServerSqlDatabase
import com.calypsan.listenup.server.plugins.JWT_PROVIDER
import com.calypsan.listenup.server.plugins.userPrincipalOrNull
import com.calypsan.listenup.server.rpcguard.guard
import com.calypsan.listenup.server.sync.BookTagRepository
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.sync.TagRepository
import com.calypsan.listenup.server.sync.createSyncStreamService
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.rpc.krpc.ktor.client.installKrpc
import kotlinx.rpc.krpc.ktor.client.rpc
import kotlinx.rpc.krpc.ktor.client.rpcConfig
import kotlinx.rpc.krpc.ktor.server.Krpc as ServerKrpc
import kotlinx.rpc.krpc.ktor.server.rpc as serverRpc
import kotlinx.rpc.krpc.serialization.json.json as krpcJson
import kotlinx.rpc.withService
import org.koin.core.context.GlobalContext
import org.koin.dsl.module
import org.koin.ktor.plugin.Koin
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation as ServerContentNegotiation

/**
 * Test scope for [TagSyncE2ETest][com.calypsan.listenup.client.data.sync.TagSyncE2ETest].
 *
 * Exposes the real server-side [TagRepository] and [BookTagRepository] for
 * triggering writes that publish firehose events, and the client [ListenUpDatabase]
 * for asserting that events landed in Room.
 */
internal data class TagSyncEngineScope(
    val engine: SyncEngine,
    val tagRepo: TagRepository,
    val bookTagRepo: BookTagRepository,
    val clientDatabase: ListenUpDatabase,
    /**
     * Client-side [ClientTagRepository] wired for the offline optimistic-edit → outbox → server
     * path (DRIFT-1 dead-letter scenarios). `renameTag`/`deleteTag` write Room optimistically and
     * enqueue a `tags` op that the engine drains through a real in-process [createTagService] call,
     * so a server rejection (e.g. `TagError.InvalidName`) dead-letters exactly as in production.
     */
    val clientTagRepo: ClientTagRepository,
    /** The outbox queue, exposed so tests can await a dead-letter via [PendingOperationQueue.observeDeadLetterCount]. */
    val queue: PendingOperationQueue,
)

/**
 * Boots a real `:server` test application AND the client engine in one process,
 * with a real in-memory Room DB on the client side.
 *
 * Unlike [withClientSyncEngineAgainstServer], this harness registers the real
 * [com.calypsan.listenup.client.data.sync.domains.tagsDomain] handler and
 * [com.calypsan.listenup.client.data.sync.domains.bookTagsDomain] instead of
 * [RecordingTagSyncDomainHandler]. This lets
 * tests assert that tag and book_tag
 * firehose events land directly in Room rather than being captured in a recording
 * buffer. The two harnesses cannot be combined because [ClientSyncDomainRegistry]
 * enforces a single handler per domain name.
 *
 * Pre-seeds two book rows (`book-a`, `book-b`) and the required library/folder
 * rows so `book_tags` FK constraints are satisfied throughout the test session.
 */
internal fun withTagSyncEngineAgainstServer(block: suspend TagSyncEngineScope.() -> Unit) {
    testApplication {
        // ---- Server side: temp-file SQLite + tag domains ----
        val tmp = Files.createTempFile("listenup-tags-e2e-", ".db").toFile().apply { deleteOnExit() }
        // DatabaseFactory.init runs the migrations; the repos read/write through a SQLDelight driver
        // opened over that same already-migrated file.
        val _ = DatabaseFactory.init(DatabaseConfig(jdbcUrl = "jdbc:sqlite:${tmp.absolutePath}"))
        val serverDriver = DriverFactory().createDriver(tmp.absolutePath)
        val serverSqlDb = ServerSqlDatabase(serverDriver)
        val bus = ChangeBus()
        val syncRegistry = SyncRegistry()

        val now = System.currentTimeMillis()
        serverDriver.execute(
            null,
            "INSERT INTO libraries(id, name, created_at, updated_at, revision) " +
                "VALUES ('test-library', 'Test Library', $now, $now, 0)",
            0,
        )
        serverDriver.execute(
            null,
            "INSERT INTO library_folders(id, library_id, root_path, created_at, updated_at, revision) " +
                "VALUES ('test-folder', 'test-library', '/tmp/test-library', $now, $now, 0)",
            0,
        )
        // Seed book rows so book_tags FK constraints are satisfied.
        serverDriver.execute(
            null,
            "INSERT INTO books(id, library_id, title, total_duration, root_rel_path, scanned_at, " +
                "revision, created_at, updated_at) VALUES " +
                "('book-a', 'test-library', 'Test Book A', 0, 'book-a', $now, 0, $now, $now)",
            0,
        )
        serverDriver.execute(
            null,
            "INSERT INTO books(id, library_id, title, total_duration, root_rel_path, scanned_at, " +
                "revision, created_at, updated_at) VALUES " +
                "('book-b', 'test-library', 'Test Book B', 0, 'book-b', $now, 0, $now, $now)",
            0,
        )

        val tagRepo = TagRepository(serverSqlDb, bus, syncRegistry)
        val bookTagRepo = BookTagRepository(serverSqlDb, bus, syncRegistry, driver = serverDriver)
        // Real in-process TagService so the client tags outbox sender exercises the genuine
        // server rename/delete path — including its non-retryable rejections (TagError.InvalidName /
        // NameTooLong / NotFound) that drive the DRIFT-1 dead-letter.
        val tagService = createTagService(tagRepo, bookTagRepo, serverSqlDb, serverDriver)
        val rootPrincipal = UserPrincipal(UserId("u1"), SessionId("test-session-u1"), UserRole.ROOT)

        application {
            install(ServerContentNegotiation) { json(contractJson) }
            // Install the kotlinx.rpc application plugin before any `rpc(...)` route is
            // declared — the server DSL errors otherwise. Matches production wiring.
            install(ServerKrpc)
            install(Authentication) { testAuth(defaultUserId = "u1") }
            install(Koin) {
                modules(
                    module {
                        single { bus }
                        single { syncRegistry }
                        single(createdAtStart = true) { tagRepo }
                        single(createdAtStart = true) { bookTagRepo }
                    },
                )
            }
            routing {
                authenticate(JWT_PROVIDER) {
                    // The RPC sync surface — firehose AND catch-up pull, the same per-connection
                    // principal scoping production uses, over the harness's shared ChangeBus and
                    // registry. Tags/book_tags are ungated, so no BookAccessPolicy is wired; the
                    // thunk resolves only for book-gated content, which this harness never publishes.
                    serverRpc("/api/rpc/authed") {
                        rpcConfig { serialization { krpcJson(contractJson) } }
                        registerService<SyncStreamService> {
                            val p =
                                call.userPrincipalOrNull()
                                    ?: error("authed RPC mount reached without a principal")
                            guard(
                                createSyncStreamService(
                                    bus,
                                    syncRegistry,
                                    { error("no book-gated domain in this harness") },
                                    PrincipalProvider { p },
                                ),
                            )
                        }
                    }
                }
            }
        }

        // ---- Client side ----
        val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val clientDb = createInMemoryTestDatabase()
        val testClient: HttpClient =
            createClient {
                install(ContentNegotiation) { json(contractJson) }
                // installKrpc() adds WebSockets + kotlinx.rpc plumbing so the firehose
                // client can open `.rpc("/api/rpc/authed")` against the in-process server.
                installKrpc()
            }

        try {
            val registry = ClientSyncDomainRegistry()

            // Register the real production catalog's handlers — including the real tag
            // handlers (no recording fixture here), so SSE events on every domain land in
            // Room and none get logged as "unhandled" warnings during the test.
            registerTestSyncDomains(db = clientDb, registry = registry)

            val state = SyncEngineState()
            val store = SyncCursorStore(clientDb.syncCursorDao())
            // Client tags channel over the real in-process TagService, scoped to the ROOT test
            // principal — mirrors production's `rpcChannel<TagService>()` outbox binding, but calls
            // the service directly (no WebSocket) exactly like the sibling Direct* senders.
            val tagChannel = RpcChannel.forTest(tagServiceScopedTo(tagService, PrincipalProvider { rootPrincipal }))
            val queue =
                PendingOperationQueue(
                    dao = clientDb.pendingOperationV2Dao(),
                    sender =
                        DomainPendingOperationSender(
                            mapOf(
                                OutboxChannels.Tags.name to
                                    OutboxOpSender(OutboxChannels.Tags) { id, mutation ->
                                        when (mutation) {
                                            is TagMutation.Rename -> {
                                                tagChannel.call { it.renameTag(TagId(id), mutation.newName) }
                                            }

                                            is TagMutation.Delete -> {
                                                tagChannel.call { it.deleteTag(TagId(id)) }.orSuccessIfNotFound()
                                            }
                                        }
                                    },
                            ),
                        ),
                )
            val offlineEditor =
                OfflineEditor(
                    pendingQueue = queue,
                    transactionRunner = RoomTransactionRunner(clientDb),
                    authSession = FakeAuthSession(userId = "u1"),
                )
            // Offline-first client tag repo: renameTag/deleteTag write Room optimistically and
            // enqueue a `tags` op the engine drains through the outbox sender above.
            val clientTagRepo: ClientTagRepository =
                TagRepositoryImpl(
                    channel = tagChannel,
                    tagDao = clientDb.tagDao(),
                    bookTagDao = clientDb.bookTagDao(),
                    offlineEditor = offlineEditor,
                )

            // One real kotlinx.rpc proxy into the harness's in-process server, shared by the
            // firehose, the catch-up pull and the digest — the same one-socket shape production
            // DI wires, where all three ride a single `rpcChannel<SyncStreamService>()`.
            val syncStreamServiceProxy =
                testClient
                    .rpc("ws://localhost/api/rpc/authed") {
                        rpcConfig { serialization { krpcJson(contractJson) } }
                    }.withService<SyncStreamService>()
            val syncChannel = RpcChannel.forTest(syncStreamServiceProxy)

            val catchUp =
                SyncCatchUpClient(
                    channel = syncChannel,
                    store = store,
                    transactionRunner = RoomTransactionRunner(clientDb),
                )

            val syncStreamClient =
                RpcSyncStreamClient(
                    channel = syncChannel,
                    state = state,
                    scope = clientScope,
                )

            var engineRef: SyncEngine? = null
            val dispatcher =
                SyncEventDispatcher(
                    registry = registry,
                    state = state,
                    cursorAdvance = liveFrameCursorAdvance(store),
                    onCursorStale = {
                        checkNotNull(engineRef) { "SyncEngine not yet constructed" }
                            .handleCursorStale()
                    },
                )

            val digestClient = DomainDigestClient(channel = syncChannel)
            val reconciler = SyncReconciler(registry, store, digestClient, catchUp)

            val engine =
                SyncEngine(
                    serverAnswers = emptyFlow(),
                    registry = registry,
                    queue = queue,
                    state = state,
                    store = store,
                    catchUp = catchUp,
                    syncStreamClient = syncStreamClient,
                    reconciler = reconciler,
                    dispatcher = dispatcher,
                    presenceRefreshSignal = PresenceRefreshSignal(),
                    scope = clientScope,
                )
            engineRef = engine

            try {
                TagSyncEngineScope(
                    engine = engine,
                    tagRepo = tagRepo,
                    bookTagRepo = bookTagRepo,
                    clientDatabase = clientDb,
                    clientTagRepo = clientTagRepo,
                    queue = queue,
                ).block()
            } finally {
                engine.stopAndJoin()
            }
        } finally {
            clientDb.closeAfterCancelling(clientScope)
            if (GlobalContext.getKoinApplicationOrNull() != null) {
                GlobalContext.stopKoin()
            }
        }
    }
}
