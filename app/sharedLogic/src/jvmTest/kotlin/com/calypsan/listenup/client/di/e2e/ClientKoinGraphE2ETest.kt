package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.api.dto.auth.LoginRequest
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.remote.ApiClientFactory
import com.calypsan.listenup.client.data.remote.DefaultRpcCacheInvalidator
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.di.PLAYER_SCOPE
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.repository.RegistrationStatusStream
import com.calypsan.listenup.client.domain.repository.UnsentEdits
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.presentation.auth.SignOut
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.Kind
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds

class ClientKoinGraphE2ETest :
    FunSpec({
        // The player's scope runs on Dispatchers.Main.immediate (playerModule), and its session is created at
        // start; the JVM test lane has no main dispatcher of its own.
        beforeSpec { Dispatchers.setMain(UnconfinedTestDispatcher()) }
        afterSpec { Dispatchers.resetMain() }

        test("fixture boots the server and builds the client graph") {
            val fixture = autoClose(DiWiredClientFixture.start())
            // Resolving a known singleton proves the graph wired, not just that start() returned.
            fixture.koin.koin.get<AuthSession>() shouldNotBe null
        }

        test("Home's and My shelves' ViewModels resolve from the real graph (internal constructors; Koin verify cannot see them)") {
            val fixture = autoClose(DiWiredClientFixture.start())
            fixture.koin.koin.get<com.calypsan.listenup.client.presentation.home.HomeViewModel>() shouldNotBe null
            fixture.koin.koin.get<com.calypsan.listenup.client.presentation.shelf.MyShelvesViewModel>() shouldNotBe null
        }

        test("registration watch streams resolve from the graph") {
            // Regression guard (historical): the SSE-era Impls took `connectTimeoutMillis: Long = DEFAULT`,
            // and a `singleOf(::…)` binding made Koin resolve EVERY param via the graph (Kotlin defaults
            // ignored), demanding an unbound `Long` and throwing NoDefinitionFoundException at resolution
            // (surfaced on CI as a DemoProfileBootTest failure post-merge). Both Impls now ride the
            // AuthServicePublic RpcChannel, but the explicit leaf resolution stays: the cross-cutting
            // graph test above skips missing-dep singletons, so it can't catch a broken binding here.
            val fixture = autoClose(DiWiredClientFixture.start())
            fixture.koin.koin.get<RegistrationPolicyStream>() shouldNotBe null
            fixture.koin.koin.get<RegistrationStatusStream>() shouldNotBe null
        }

        test("the client Koin graph instantiates without a constructor cycle") {
            val fixture = autoClose(DiWiredClientFixture.start())
            val koin = fixture.koin.koin

            // `createEagerInstances()` builds every `createdAtStart` singleton —
            // including the sync-domain handlers, where the 2026-05-15 crash lived.
            // Explicit because eager init during startup is the exact path the 2026-05-15
            // crash took; the loop below re-get()s these but Koin returns the cached instance.
            fixture.koin.createEagerInstances()

            // Force the rest: resolve every Singleton definition. A constructor cycle
            // anywhere in the singleton graph throws StackOverflowError here and fails
            // the test — exactly the fault `module.verify()` cannot catch.
            //
            // `koin.instanceRegistry.instances` is a Map<IndexKey, InstanceFactory<*>>
            // where multiple IndexKey entries can point to the same factory (secondary
            // type bindings). Deduplicating by factory identity avoids double-creation.
            //
            // Factory (Kind.Factory) definitions are excluded: they require caller-supplied
            // parameters (parametersOf(...)) and a bare get() would throw a missing-parameter
            // error — not a cycle. Scoped (Kind.Scoped) definitions require an open custom
            // scope, so they are excluded for the same reason. The cycle guard covers the
            // singleton graph, which is where construction-time cycles actually live.
            @OptIn(KoinInternalApi::class)
            val singletonFactories =
                koin.instanceRegistry.instances.values
                    .filter { it.beanDefinition.kind == Kind.Singleton }
                    .toSet() // dedup by object identity: the same factory may be registered under multiple type keys

            for (factory in singletonFactories) {
                val definition = factory.beanDefinition
                try {
                    koin.get<Any>(
                        clazz = definition.primaryType,
                        qualifier = definition.qualifier,
                        parameters = null,
                    )
                } catch (e: StackOverflowError) {
                    // A StackOverflowError here means a constructor cycle — this is the
                    // exact fault we're guarding against. Rethrow to fail the test.
                    throw AssertionError(
                        "Constructor cycle detected while instantiating " +
                            "'${definition.primaryType.simpleName ?: definition.primaryType}'. " +
                            "This is the fault class that crash-looped the app on 2026-05-15.",
                        e,
                    )
                } catch (_: Exception) {
                    // Any Exception (NoDefinitionFoundException, InstanceCreationException, …) that is
                    // not a cycle — skip and continue. Non-Exception Errors propagate and fail loudly;
                    // only StackOverflowError (the cycle signal, caught above) is treated specially.
                    // The fixture only loads sharedModules; platform-specific singletons
                    // (DownloadEnqueuer via WorkManager, SecureStorage platform impls, etc.)
                    // are intentionally absent and will surface as missing-dep errors here,
                    // not as cycles.
                }
            }
        }

        test("the player graph resolves one session, one loaded-book repository and a fresh view model per get") {
            val fixture = autoClose(DiWiredClientFixture.start())
            val koin = fixture.koin.koin
            koin.get<PlayerSession>() shouldBeSameInstanceAs koin.get<PlayerSession>()
            koin.get<PlayerViewModel>() shouldNotBeSameInstanceAs koin.get<PlayerViewModel>()
            koin.get<LoadedBookRepository>() shouldBeSameInstanceAs koin.get<LoadedBookRepository>()
        }

        test("signing out runs on the player's thread, which stopping what plays needs") {
            val fixture = autoClose(DiWiredClientFixture.start())
            val koin = fixture.koin.koin
            val threads = Channel<String>(Channel.UNLIMITED)
            Executors.newSingleThreadExecutor { Thread(it, "player") }.asCoroutineDispatcher().use { player ->
                koin.loadModules(
                    [
                        module {
                            single(named(PLAYER_SCOPE)) { CoroutineScope(SupervisorJob() + player) }
                            factory<UnsentEdits> {
                                UnsentEdits {
                                    val _ = threads.trySend(Thread.currentThread().name)
                                    false
                                }
                            }
                        },
                    ],
                )

                koin.get<SignOut>().start()

                withTimeout(10.seconds) { threads.receive() } shouldStartWith "player"
            }
        }

        test("no ViewModel is registered as a Koin singleton") {
            val fixture = autoClose(DiWiredClientFixture.start())
            val koin = fixture.koin.koin

            // koinViewModel() scopes a fresh instance per ViewModelStore, so a ViewModel MUST be a
            // `factory`. A `single` binds its viewModelScope to the first owning store; when that
            // store is cleared, onCleared() cancels the scope and the re-served singleton is a
            // zombie — dead collectors, state.stateIn(deadScope) frozen forever. AdminViewModel as a
            // `single` stranded the admin "pending registrations" list empty after navigating the
            // ABS-import flow (2026-07-21): its observeRoster() collector died with the cleared
            // store and never re-ran. This pins the invariant the libraryPresentationModule comment
            // documents but nothing enforced.
            // No exceptions: the player ViewModel was the one justified holdout (its init acquired a
            // process-singleton playback controller via playbackController.acquire(), and it has two
            // koinViewModel() consumers in separate nav stores — the shell mini-player + the document
            // viewer — so a factory would have double-acquired). The acquisition now lives in
            // PlaybackControllerActivator (a process-lifetime `single` in
            // playbackPresentationModule) and expand/collapse state lives in PlayerSheetState, so
            // PlayerViewModel is a plain factory like every other VM. Every VM must be a factory.
            val allowedSingletonViewModels = emptySet<String>()

            @OptIn(KoinInternalApi::class)
            val singletonViewModels =
                koin.instanceRegistry.instances.values
                    .asSequence()
                    .map { it.beanDefinition }
                    .filter { it.primaryType.simpleName?.endsWith("ViewModel") == true }
                    .filter { it.kind == Kind.Singleton }
                    .mapNotNull { it.primaryType.simpleName }
                    .toSortedSet()

            singletonViewModels - allowedSingletonViewModels shouldBe emptySet()
        }

        test("every RemoteCache RPC factory is enrolled in the invalidation set") {
            val fixture = autoClose(DiWiredClientFixture.start())
            val koin = fixture.koin.koin

            val invalidator = koin.get<RpcCacheInvalidator>()
            val defaultInvalidator = invalidator.shouldBeInstanceOf<DefaultRpcCacheInvalidator>()

            // getAll<RemoteCache>() must return exactly 25: ApiClientFactory + 24 RPC dispatch caches
            // (Ktor*RpcFactory implementations and RpcChannel<S> singles). This pins the count so a
            // silently-dropped `binds arrayOf(RemoteCache::class)` declaration causes an immediate test
            // failure before production code ever misses an invalidation.
            // Note: 24 is the sharedModules count (no platform-only RemoteCache impls on JVM).
            // W7 retired the two dual-mount Auth/Invite factories (−2) in favour of four finer-grained
            // channels — AuthServicePublic, AuthServiceAuthed, InviteServicePublic, InviteService (+4).
            // W8a retired the last PlaybackRpcFactory RemoteCache (−1) — its prepare() surface now rides
            // the already-registered rpcChannel<PlaybackService>() via PlaybackPrepareRepository (which
            // is NOT a RemoteCache, just a wrapper), so 25 → 24.
            // The search bug-fix added rpcChannel<SearchService>() (a NEW channel, no factory retired) for
            // the contributor/series server search that previously 404'd over REST, so 24 → 25.
            // The firehose RPC migration added rpcChannel<SyncStreamService>() — the sync firehose now
            // rides the RPC socket via RpcSyncStreamClient — so 25 → 26.
            // The search drain removed rpcChannel<SearchService>() — the server has no search index and
            // the channel had zero consumers; search is local-only — so 26 → 25.
            // The push bedrock port added rpcChannel<PushService>() (device token registry) — so 25 → 26.
            // The notifications domain added rpcChannel<NotificationService>() (markRead outbox sender +
            // preference surface) — so 26 → 27.
            // The organizer domain added rpcChannel<OrganizeService>() (admin file-organizer settings,
            // preview and run progress) — so 27 → 28.
            // The book_ratings domain added rpcChannel<BookRatingService>() (rate/clearRating, the
            // outbox sender for the BookRatings channel) — so 28 → 29.
            // The Hardcover connection added rpcChannel<HardcoverService>() (connect, disconnect and
            // the live connection watch) — so 29 → 30.
            // Match details added rpcChannel<MatchingService>() (Find, then Review and Apply) — so 30 → 31.
            // Person Match details retired the last MetadataLookupService consumer, and its
            // rpcChannel<MetadataLookupService>() with it — so 31 → 30. Story World
            // added rpcChannel<EntityService>() (entity edits, merge, history, revert, and the entities outbox
            // sender) — so 30 → 31. Reading orders added rpcChannel<ReadingOrderService>() (the outbox
            // senders for the three reading-order channels, and the follower count) — so 31 → 32. Story World
            // events added rpcChannel<WorldEventService>() (the world_events outbox sender, history and revert) —
            // so 32 → 33.
            defaultInvalidator.caches shouldHaveSize 33
            defaultInvalidator.caches.any { it is ApiClientFactory } shouldBe true
        }

        test("the DI-wired client graph authenticates against the live server") {
            // runBlocking (real wall-clock), not runTest: the auth repo now dispatches through
            // RpcChannel, which bounds each call with withTimeout. That clock is virtual under
            // runTest, which would auto-advance past the 15s bound before the real WebSocket
            // handshake completes and spuriously time the setup/login out.
            runBlocking {
                val fixture = autoClose(DiWiredClientFixture.start())
                val koin = fixture.koin.koin

                val authRepository = koin.get<AuthRepository>()

                // Provision a user through the DI-resolved repo (the server starts
                // empty; `setup` is the first-run root-account path).
                val credentials =
                    RegisterRequest(
                        email = "e2e@listenup.app",
                        password = "e2e-password",
                        displayName = "E2E User",
                    )
                authRepository
                    .setup(credentials)
                    .shouldBeInstanceOf<AppResult.Success<*>>()

                // Log in through the DI-resolved repo, against the live server.
                val result =
                    authRepository.login(
                        LoginRequest(email = credentials.email, password = credentials.password),
                    )

                val session =
                    result
                        .shouldBeInstanceOf<AppResult.Success<*>>()
                        .data
                        .shouldBeInstanceOf<com.calypsan.listenup.api.dto.auth.AuthSession>()
                session.user.email shouldBe credentials.email
            }
        }
    })
