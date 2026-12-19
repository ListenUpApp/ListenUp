package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.ServerUrl
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CyclicBarrier

/**
 * The launch's decision and a sign-in landing on two threads at the same instant, over and over: the step between
 * "still undecided" and "decided" has no suspension point for a test to land in, so only real threads can reach it.
 */
class AuthSessionStoreRaceTest :
    FunSpec({
        test("a sign-in that lands at the instant the launch decides always stands") {
            val server = mock<InstanceRepository>()
            val info =
                ServerInfo(
                    name = "Test Instance",
                    version = "1.0.0",
                    apiVersion = "v1",
                    setupRequired = false,
                    registrationPolicy = RegistrationPolicy.OPEN,
                    instanceId = "test-instance",
                )
            everySuspend { server.getServerInfo(forceRefresh = true) } returns AppResult.Success(info)
            val serverConfig = mock<ServerConfig>()
            everySuspend { serverConfig.getServerUrl() } returns ServerUrl("http://test:8088")
            val policies =
                object : RegistrationPolicyStream {
                    override fun streamPolicy() = emptyFlow<RegistrationPolicy>()
                }
            val signedIn = AuthState.Authenticated(UserId("u"), SessionId("s"))

            val overwritten =
                (1..ROUNDS).mapNotNull {
                    val store =
                        AuthSessionStore(
                            ConcurrentStorage(),
                            serverConfig,
                            server,
                            lazyOf(policies),
                            CoroutineScope(Dispatchers.Unconfined),
                        )
                    val together = CyclicBarrier(2)
                    runBlocking(Dispatchers.IO) {
                        [
                            launch {
                                together.await()
                                store.initializeAuthState()
                            },
                            launch {
                                together.await()
                                store.saveAuthTokens(AccessToken("a"), RefreshToken("r"), "s", "u")
                            },
                        ].joinAll()
                    }
                    store.authState.value.takeIf { state -> state != signedIn }
                }

            overwritten.shouldBeEmpty()
        }
    })

private const val ROUNDS = 3_000

/** Storage two threads may use at once, holding nothing to begin with. */
private class ConcurrentStorage : SecureStorage {
    private val held = ConcurrentHashMap<String, String>()

    override suspend fun save(
        key: String,
        value: String,
    ) {
        held[key] = value
    }

    override suspend fun read(key: String): String? = held[key]

    override suspend fun delete(key: String) {
        held.remove(key)
    }

    override suspend fun clear() = held.clear()
}
