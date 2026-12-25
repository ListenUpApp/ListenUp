package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.SyncControl
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.client.data.local.db.BookEntityMapper
import com.calypsan.listenup.client.data.sync.testing.StubAvatarDownloadRepository
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.stubImageStorage
import com.calypsan.listenup.server.module
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContainAnyOf
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.request.bearerAuth
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import com.calypsan.listenup.api.AuthServicePublic
import com.calypsan.listenup.api.SyncStreamService
import kotlinx.rpc.krpc.ktor.client.rpc
import kotlinx.rpc.krpc.ktor.client.rpcConfig
import kotlinx.rpc.krpc.serialization.json.json
import kotlinx.rpc.withService
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.rpc.krpc.ktor.client.installKrpc
import io.ktor.server.testing.ApplicationTestBuilder

/**
 * The Phase-2 closing invariant: the contract ([SyncDomains.all]), the client
 * descriptor catalog ([syncDomainCatalog]), and the server's registered
 * repositories list exactly the same 22 mirrored domains — 1:1:1. A domain
 * declared on one side and not the others fails this spec before any runtime
 * symptom (a missing SSE stream, an un-bootstrapped table) can appear.
 *
 * The server leg boots the **real** production [module] in a Ktor
 * `testApplication`, mints a ROOT token via `AuthServicePublic.setupRoot`, and calls
 * [SyncStreamService.listDomains] over a real RPC proxy. That returns
 * `registry.knownDomains()`, where the registry is populated by every
 * `SqlSyncableRepository` self-registering at bootstrap — so the assertion is against the
 * full production DI graph, not a test re-listing that could drift from it.
 */
class SyncDomainCompletenessSpec :
    FunSpec({

        test("client catalog mirrors SyncDomains.all exactly (1:1, both directions)") {
            val db = createInMemoryTestDatabase()
            try {
                val catalog =
                    syncDomainCatalog(
                        database = db,
                        mapper = BookEntityMapper(),
                        imageStorage = stubImageStorage(),
                        authSession = FakeAuthSession(userId = "spec-user"),
                        avatarDownloadRepository = StubAvatarDownloadRepository(),
                        pingPresence = {},
                        refetchServerInfo = {},
                        refetchPreferences = {},
                    )
                val catalogNames = catalog.mirrored.map { it.key.name }

                catalogNames.toSet() shouldHaveSize catalogNames.size
                catalogNames.toSet() shouldBe
                    SyncDomains.all.map { it.name }.toSet() - AccessGateParityGuard.SERVED_BEFORE_MIRRORED
            } finally {
                db.close()
            }
        }

        test("outbox channels are the complete client-write rulebook, consistent with the mirrored write tiers") {
            val db = createInMemoryTestDatabase()
            try {
                val catalog =
                    syncDomainCatalog(
                        database = db,
                        mapper = BookEntityMapper(),
                        imageStorage = stubImageStorage(),
                        authSession = FakeAuthSession(userId = "spec-user"),
                        avatarDownloadRepository = StubAvatarDownloadRepository(),
                        pingPresence = {},
                        refetchServerInfo = {},
                        refetchPreferences = {},
                    )
                val channels = OutboxChannels.all

                // Distinct names — the sender map and queue key on them.
                channels.map { it.name }.toSet() shouldHaveSize channels.size

                // Every Outbox-declaring mirrored domain references the channel named for its own key.
                val outboxDomains = catalog.mirrored.filter { it.writes is WriteTier.Outbox }
                outboxDomains.forEach { domain ->
                    (domain.writes as WriteTier.Outbox).channel.name shouldBe domain.key.name
                }

                // A channel that shadows a mirrored domain must be that domain's declared tier.
                val mirroredByName = catalog.mirrored.associateBy { it.key.name }
                channels.forEach { channel ->
                    val domain = mirroredByName[channel.name] ?: return@forEach
                    domain.writes
                        .shouldBeInstanceOf<WriteTier.Outbox>()
                        .channel.name shouldBe channel.name
                }

                // The only channels without a mirrored descriptor are the two RPC-edit surfaces.
                channels.map { it.name }.filter { it !in mirroredByName }.toSet() shouldBe
                    setOf("profile", "preferences")

                // Frozen posture: exactly these mirrored domains write through the outbox. tags,
                // book_tags, and book_moods joined when their rename/delete/remove surfaces went
                // offline-first (adding a tag/mood to a book stays online — find-or-create mints a
                // server-side id that can't be mirrored optimistically). shelves, shelf_books,
                // collections, and collection_books joined when their update/delete/add/remove surfaces
                // went offline-first (create stays online — the server mints the shelf/collection id).
                // genres joined when update/delete went offline-first (create/move/merge stay online).
                // notifications joined with the inbox — markRead is its one (idempotent) write.
                // book_ratings is outbox-backed from the start — rate/clear is offline-first terminal
                // state, coalesced under one op kind (see OutboxChannels.BookRatings).
                // entities is outbox-backed from the start — create and edit are one Upsert snapshot
                // (client-minted id), delete is Delete; merge and revert stay online.
                // reading_orders, reading_order_books and reading_order_follows are offline-first from the
                // start, create included — the client mints the order id (#962). So are reading_order_parts, and
                // reading_order_part_marks, a terminal state like book_ratings (#1728).
                // world_events is outbox-backed from the start — every write is one atomic EventsBatch; revert
                // stays online.
                outboxDomains.map { it.key.name }.toSet() shouldBe
                    setOf(
                        "books",
                        "series",
                        "contributors",
                        "playback_positions",
                        "listening_events",
                        "genres",
                        "tags",
                        "book_tags",
                        "book_moods",
                        "book_ratings",
                        "shelves",
                        "shelf_books",
                        "reading_orders",
                        "reading_order_books",
                        "reading_order_follows",
                        "reading_order_parts",
                        "reading_order_part_marks",
                        "collections",
                        "collection_books",
                        "notifications",
                        "entities",
                        "world_events",
                    )
            } finally {
                db.close()
            }
        }

        test(
            "refreshed tier claims exactly the three fold-candidate controls, distinct and disjoint from engine controls",
        ) {
            val db = createInMemoryTestDatabase()
            try {
                val catalog =
                    syncDomainCatalog(
                        database = db,
                        mapper = BookEntityMapper(),
                        imageStorage = stubImageStorage(),
                        authSession = FakeAuthSession(userId = "spec-user"),
                        avatarDownloadRepository = StubAvatarDownloadRepository(),
                        pingPresence = {},
                        refetchServerInfo = {},
                        refetchPreferences = {},
                    )

                val triggers = catalog.refreshed.map { it.trigger }

                // Distinct — no two refreshed domains claim the same control (else the
                // router's KClass map would silently drop one).
                triggers.toSet() shouldHaveSize triggers.size

                // Exactly the three fold-candidate refresh triggers. ActivityChanged was retired when
                // `activities` was promoted to a Room-mirrored data domain (catch-up + live tail),
                // so it is no longer a refreshed trigger.
                triggers.toSet() shouldBe
                    setOf(
                        SyncControl.ActiveSessionsChanged::class,
                        SyncControl.ServerInfoChanged::class,
                        SyncControl.PreferencesChanged::class,
                    )

                // Disjoint from the engine/lifecycle controls the dispatcher owns.
                triggers shouldNotContainAnyOf
                    [
                        SyncControl.CursorStale::class,
                        SyncControl.StreamError::class,
                        SyncControl.AccessChanged::class,
                        SyncControl.UserDeleted::class,
                        SyncControl.LibraryDataChanged::class,
                    ]
            } finally {
                db.close()
            }
        }

        test("every SyncControl subtype is owned: an engine control, or exactly one RefreshedDomain trigger") {
            val db = createInMemoryTestDatabase()
            try {
                val catalog =
                    syncDomainCatalog(
                        database = db,
                        mapper = BookEntityMapper(),
                        imageStorage = stubImageStorage(),
                        authSession = FakeAuthSession(userId = "spec-user"),
                        avatarDownloadRepository = StubAvatarDownloadRepository(),
                        pingPresence = {},
                        refetchServerInfo = {},
                        refetchPreferences = {},
                    )

                // The frozen engine/lifecycle controls the dispatcher owns directly (no RefreshedDomain).
                val engineControls =
                    setOf(
                        SyncControl.CursorStale::class,
                        SyncControl.StreamError::class,
                        SyncControl.AccessChanged::class,
                        SyncControl.UserDeleted::class,
                        SyncControl.LibraryDataChanged::class,
                        // Legacy: the dispatcher drops ActivityChanged as a no-op (SyncEventDispatcher).
                        // `activities` is now a cursored Room mirror (#1028) — catch-up + live tail keep
                        // it current, so no RefreshedDomain claims this control. It stays a sealed
                        // subtype for wire compatibility; owning it here keeps completeness exhaustive.
                        SyncControl.ActivityChanged::class,
                        // Liveness only — the dispatcher no-ops on the RPC stream's heartbeat/hello
                        // frame (watchdog reset happens at the stream client, not here).
                        SyncControl.Heartbeat::class,
                    )
                val refreshedTriggers = catalog.refreshed.map { it.trigger }

                // Distinct owners — no control claimed twice, no engine/refreshed overlap.
                refreshedTriggers.toSet() shouldHaveSize refreshedTriggers.size
                (engineControls intersect refreshedTriggers.toSet()).shouldBeEmpty()

                // Completeness: every sealed SyncControl subtype is owned by exactly one side. A new
                // control frame with no engine handler and no RefreshedDomain trigger fails HERE — the
                // regression that today only warn-logs at runtime (SyncEventDispatcher).
                //
                // Recovery of a dropped refresh trigger is now derived, not declared: the lifecycle-reconcile
                // edge re-runs every refreshed domain's refresh through RefreshedDomainRouter.refreshAll,
                // so a new refreshed domain self-heals by construction — no per-trigger engine arm to
                // parse for, no guard that can rot.
                val allControls = SyncControl::class.sealedSubclasses.toSet()
                allControls shouldBe engineControls + refreshedTriggers.toSet()
            } finally {
                db.close()
            }
        }

        test("presence is the only access-sensitive refreshed domain (refreshOnAccessChanged frozen to presence)") {
            val db = createInMemoryTestDatabase()
            try {
                val catalog =
                    syncDomainCatalog(
                        database = db,
                        mapper = BookEntityMapper(),
                        imageStorage = stubImageStorage(),
                        authSession = FakeAuthSession(userId = "spec-user"),
                        avatarDownloadRepository = StubAvatarDownloadRepository(),
                        pingPresence = {},
                        refetchServerInfo = {},
                        refetchPreferences = {},
                    )

                // The presence RPCs (currently-listening / book-readers) are ACL-filtered at read time,
                // so an access change is a presence-visibility change — presence is the one refreshed
                // domain the engine re-fires at the end of an AccessChanged reconcile. Server-info and
                // preferences are access-insensitive. Adding/removing an access-sensitive refresh domain
                // must be a conscious edit here, not a silent side effect.
                catalog.refreshed
                    .filter { it.refreshOnAccessChanged }
                    .map { it.trigger }
                    .toSet() shouldBe setOf(SyncControl.ActiveSessionsChanged::class)
            } finally {
                db.close()
            }
        }

        test("declared delete and digest postures match the frozen rulebook") {
            val db = createInMemoryTestDatabase()
            try {
                val catalog =
                    syncDomainCatalog(
                        database = db,
                        mapper = BookEntityMapper(),
                        imageStorage = stubImageStorage(),
                        authSession = FakeAuthSession(userId = "spec-user"),
                        avatarDownloadRepository = StubAvatarDownloadRepository(),
                        pingPresence = {},
                        refetchServerInfo = {},
                        refetchPreferences = {},
                    )

                // Changing any of these is a product decision, not a side effect:
                // update this spec consciously alongside the descriptor.
                catalog.mirrored
                    .filter { it.deletes is DeleteSemantics.CatchUpOnly }
                    .map { it.key.name }
                    .toSet() shouldBe setOf("playback_positions", "listening_events", "user_stats")

                catalog.mirrored
                    .filter { it.digest is DigestParticipation.OptOut }
                    .map { it.key.name }
                    .toSet() shouldBe setOf("playback_positions")

                // A digest repair removes the rows the server no longer has; an ungated domain that could
                // not would keep them, drift on every connect, and be re-pulled forever.
                catalog.mirrored
                    .filter { it.accessGate == null && it.digest is DigestParticipation.Full && it.evictById == null }
                    .map { it.key.name } shouldBe []
            } finally {
                db.close()
            }
        }

        test(
            "access-gated delta participation is frozen: Targeted domains ordered, only collection_shares is LiveTailOnly",
        ) {
            val db = createInMemoryTestDatabase()
            try {
                val catalog =
                    syncDomainCatalog(
                        database = db,
                        mapper = BookEntityMapper(),
                        imageStorage = stubImageStorage(),
                        authSession = FakeAuthSession(userId = "spec-user"),
                        avatarDownloadRepository = StubAvatarDownloadRepository(),
                        pingPresence = {},
                        refetchServerInfo = {},
                        refetchPreferences = {},
                    )
                val gated = catalog.mirrored.filter { it.accessGate != null }

                // The access-gated domains — the same set AccessGateParitySpec pins to the server.
                gated.map { it.key.name }.toSet() shouldBe
                    setOf(
                        "books",
                        "activities",
                        "collections",
                        "collection_books",
                        "collection_shares",
                        "book_tags",
                        "book_moods",
                        "book_ratings",
                        "book_external_ratings",
                        "entities",
                        "world_events",
                        "reading_order_books",
                        "reading_order_parts",
                    )

                // The Targeted domains, in their declared dependency order. Changing an order or moving a
                // domain between Targeted and LiveTailOnly is a product decision — update this spec
                // consciously alongside the gate. (The compile-time no-default on AccessGate.delta is the
                // stronger lock; this freezes the resulting shape.)
                gated
                    .mapNotNull { domain ->
                        (domain.accessGate!!.delta as? AccessDeltaPolicy.Targeted)?.let { domain.key.name to it.order }
                    }.sortedBy { it.second }
                    .map { it.first } shouldBe
                    [
                        "collections",
                        "collection_books",
                        "books",
                        "activities",
                        "book_tags",
                        "book_moods",
                        "book_ratings",
                        "book_external_ratings",
                        "entities",
                        "reading_order_books",
                        "world_events",
                        "reading_order_parts",
                    ]

                // The one LiveTailOnly domain — deliberately NOT fetched in the delta.
                gated
                    .filter { it.accessGate!!.delta is AccessDeltaPolicy.LiveTailOnly }
                    .map { it.key.name } shouldBe ["collection_shares"]
            } finally {
                db.close()
            }
        }

        test("server registrations mirror SyncDomains.all exactly (1:1, both directions)") {
            val homeDir = Files.createTempDirectory("listenup-completeness-home-")
            val tmpDb =
                Files
                    .createTempFile("listenup-completeness-", ".db")
                    .toFile()
                    .apply { deleteOnExit() }
            try {
                testApplication {
                    environment {
                        config =
                            MapApplicationConfig(
                                "database.jdbcUrl" to "jdbc:sqlite:${tmpDb.absolutePath}",
                                "auth.refreshPepper" to "x".repeat(REFRESH_PEPPER_LENGTH),
                                "jwt.secret" to "x".repeat(JWT_SECRET_LENGTH),
                                "jwt.issuer" to "listenup",
                                "jwt.audience" to "listenup-client",
                                "registration.policy" to "OPEN",
                                "mdns.enabled" to "false",
                                "listenup.home" to homeDir.toString(),
                            )
                    }
                    application { module() }

                    // The authed RPC mount is inside authenticate(JWT_PROVIDER), so it needs a
                    // real bearer token — mint the first user as ROOT.
                    val accessToken = setupRoot()

                    val domains =
                        authedSyncService(accessToken)
                            .listDomains()
                            .shouldBeInstanceOf<AppResult.Success<List<String>>>()
                            .data

                    domains.toSet() shouldBe SyncDomains.all.map { it.name }.toSet()
                }
            } finally {
                homeDir.toFile().deleteRecursively()
            }
        }
    })

/** The authed [SyncStreamService] over a real kotlinx.rpc proxy, as [accessToken]'s caller. */
private fun ApplicationTestBuilder.authedSyncService(accessToken: String): SyncStreamService =
    createClient {
        install(WebSockets)
        installKrpc()
    }.rpc("ws://localhost/api/rpc/authed") {
        rpcConfig { serialization { json(contractJson) } }
        bearerAuth(accessToken)
    }.withService<SyncStreamService>()

/** Registers the first user as ROOT via `AuthServicePublic.setupRoot` and returns the access token. */
private suspend fun ApplicationTestBuilder.setupRoot(): String {
    val result =
        createClient {
            install(WebSockets)
            installKrpc()
        }.rpc("ws://localhost/api/rpc/public") {
            rpcConfig { serialization { json(contractJson) } }
        }.withService<AuthServicePublic>()
            .setupRoot(
                RegisterRequest(
                    email = "root@completeness.test",
                    password = "password1234",
                    displayName = "Root",
                ),
            )
    return (result as AppResult.Success<AuthSession>).data.accessToken.value
}

private const val JWT_SECRET_LENGTH = 32
private const val REFRESH_PEPPER_LENGTH = 32
