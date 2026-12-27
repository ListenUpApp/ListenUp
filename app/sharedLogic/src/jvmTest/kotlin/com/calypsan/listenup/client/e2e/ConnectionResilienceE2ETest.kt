package com.calypsan.listenup.client.e2e

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.data.connection.ServerAbilitiesStore
import com.calypsan.listenup.client.data.connection.ServerSupportMonitor
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.ServerSupport
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import com.calypsan.listenup.api.EXPECTED_API_VERSION
import com.calypsan.listenup.api.VersionHeaders
import com.calypsan.listenup.api.dto.auth.LoginRequest
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.remote.ApiClientFactory
import com.calypsan.listenup.client.di.e2e.DiWiredClientFixture
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.version.DefaultClientIdentity
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.request.get
import io.ktor.client.statement.request
import kotlinx.coroutines.runBlocking

/**
 * End-to-end proof of the version-exchange loop (Phase 2b Task 14) against the REAL `:server`,
 * in-process: client → server → client.
 *
 * [DiWiredClientFixture] boots the actual production `Application.module()` — which installs
 * `installVersionHeaders()` on every response (`server/plugins/VersionHeaders.kt`) — and the
 * full production client Koin graph, so [ApiClientFactory] and [AuthRepository] resolved here
 * are the exact production-wired instances: `KtorApiClientFactory` carrying
 * [com.calypsan.listenup.client.domain.version.DefaultClientIdentity] and
 * `installPeerVersionCapture` → `LocalPreferences::setPeerServerVersion` (`di/NetworkModule.kt`).
 *
 * `ClientVersionMetrics` (the server-side per-version request counter) is `internal` to `:server`
 * and is NOT visible across the Gradle module boundary from `:app:sharedLogic:jvmTest` — confirmed by
 * a failed compile probe, not assumed. The CLIENT→SERVER direction is instead asserted on the
 * materialized [io.ktor.client.request.HttpRequest] Ktor actually put on the wire
 * (`HttpResponse.request`, not a reconstruction) for a real loopback request against the real
 * server; the server-side half of that contract — that `installVersionHeaders()` reads this exact
 * header into `ClientVersionMetrics` — is independently pinned by `:server`'s own
 * `VersionHeadersTest`.
 */
class ConnectionResilienceE2ETest :
    FunSpec({

        test("the real client and server exchange version headers, and the client persists the peer version") {
            runBlocking {
                val fixture = autoClose(DiWiredClientFixture.start())
                val koin = fixture.koin.koin
                val localPreferences = koin.get<LocalPreferences>()

                // No peer server observed yet — the server starts empty and no request has landed.
                localPreferences.peerServerVersion.value.shouldBeNull()

                // A real, anonymous HTTP request through the real KtorApiClientFactory. `/healthz` is
                // used because it is one of the few surviving non-blob HTTP routes: the REST mirror
                // surface was retired in favour of RPC, and `installVersionHeaders()` stamps every
                // response regardless of route, so any live endpoint exercises the same exchange.
                val apiClientFactory = koin.get<ApiClientFactory>()
                val response = apiClientFactory.getClient().get("/healthz")

                // Client and server both derive their version from the same repo-root VERSION file,
                // so the server's reported version equals this build's DefaultClientIdentity.version.
                // Referencing it (not a literal) keeps this green across VERSION bumps on main.
                val appVersion = DefaultClientIdentity.version

                // CLIENT → SERVER: KtorApiClientFactory.createClient()'s defaultRequest block
                // attaches X-Client-Version/X-Client-Api to every request. Asserted here on the
                // actual materialized request Ktor sent (HttpResponse.request), not a
                // reconstruction.
                response.request.headers[VersionHeaders.CLIENT_VERSION] shouldBe appVersion
                response.request.headers[VersionHeaders.CLIENT_API] shouldBe EXPECTED_API_VERSION

                // SERVER → CLIENT: installVersionHeaders() stamped X-Server-Version/X-Server-Api
                // on the real response.
                response.headers[VersionHeaders.SERVER_VERSION] shouldBe appVersion
                response.headers[VersionHeaders.SERVER_API] shouldBe EXPECTED_API_VERSION

                // The real payoff of the Task 8-12 arc: installPeerVersionCapture read those
                // response headers off and onPeerVersion persisted them into LocalPreferences.
                localPreferences.peerServerVersion.value shouldBe appVersion
                localPreferences.peerServerApi.value shouldBe EXPECTED_API_VERSION
            }
        }

        test("while connected, any response tells the monitor which version the server runs") {
            runBlocking {
                val koin = autoClose(DiWiredClientFixture.start()).koin.koin
                val engine = koin.get<SyncEngineState>()
                val monitor = koin.get<ServerSupportMonitor>()

                engine.setConnection(ConnectionState.Connected(lastEventId = null))
                val _ = koin.get<ApiClientFactory>().getClient().get("/healthz")
                withTimeout(10.seconds) { while (monitor.versionOnThisConnection() == null) delay(10.milliseconds) }
                monitor.versionOnThisConnection() shouldBe DefaultClientIdentity.version

                engine.setConnection(ConnectionState.Disconnected(reason = null))
                monitor.versionOnThisConnection().shouldBeNull()
            }
        }

        test("the first answer from a real server tells the client everything it supports") {
            runBlocking {
                val koin = autoClose(DiWiredClientFixture.start()).koin.koin
                // Built at app start; the fixture starts Koin lazily.
                val support = koin.get<ServerSupport>()

                val _ = koin.get<ApiClientFactory>().getClient().get("/healthz")

                val abilities =
                    withTimeout(10.seconds) {
                        koin
                            .get<ServerAbilitiesStore>()
                            .serverAbilities
                            .filterNotNull()
                            .first()
                    }
                abilities.features shouldBe ServerFeature.entries.map { it.wireKey }.toSet()
                support.supports(ServerFeature.BEDTIME) shouldBe true
            }
        }

        test("a real authenticated RPC round trip also carries and persists the peer server version") {
            runBlocking {
                val fixture = autoClose(DiWiredClientFixture.start())
                val koin = fixture.koin.koin

                val authRepository = koin.get<AuthRepository>()
                val localPreferences = koin.get<LocalPreferences>()

                // Provision + log in through the DI-resolved repo, against the live server — the
                // same first-run path production takes, over the kotlinx.rpc WebSocket transport
                // (a different code path from the plain REST GET above).
                val credentials =
                    RegisterRequest(
                        email = "e2e-version@listenup.app",
                        password = "e2e-password",
                        displayName = "E2E Version User",
                    )
                authRepository.setup(credentials).shouldBeInstanceOf<AppResult.Success<*>>()
                authRepository
                    .login(LoginRequest(email = credentials.email, password = credentials.password))
                    .shouldBeInstanceOf<AppResult.Success<*>>()

                // The RPC WebSocket upgrade response also carries X-Server-Version/X-Server-Api,
                // and installPeerVersionCapture persists them the same way as a plain REST call.
                localPreferences.peerServerVersion.value shouldBe DefaultClientIdentity.version
                localPreferences.peerServerApi.value shouldBe EXPECTED_API_VERSION
            }
        }
    })
