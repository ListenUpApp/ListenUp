package com.calypsan.listenup.client.data.auth

import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.repository.AuthSessionStore
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.usecase.auth.AdoptServerUseCase
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import dev.mokkery.answering.calls
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val SERVER_A = "http://a.local:8080"
private const val SERVER_B = "http://b.local:8080"

/** A disk holding Alice's lapsed session on server A. */
private class MovingDisk : SecureStorage {
    val data =
        mutableMapOf(
            "server_url" to SERVER_A,
            "library_server_id" to "id of $SERVER_A",
            "connected_server_id" to "id of $SERVER_A",
            "user_id" to "alice",
        )
    var isOut = false
    var refusedSave: String? = null

    /** Run once, as the user id is read or the server's address deleted, with what was held already on its way. */
    var onUserIdRead: suspend () -> Unit = {}
    var onAddressForgotten: suspend () -> Unit = {}

    override suspend fun save(
        key: String,
        value: String,
    ) {
        if (key == refusedSave) throw SecureStorageUnavailableException(key)
        data[key] = value
    }

    override suspend fun read(key: String): String? = if (isOut) null else data[key]

    override suspend fun readCredential(key: String): String? {
        val held = data[key]
        if (isOut && held != null) throw SecureStorageUnavailableException(key)
        if (key == "user_id") {
            val once = onUserIdRead
            onUserIdRead = {}
            once()
        }
        return held
    }

    override suspend fun delete(key: String) {
        data.remove(key)
        if (key == "server_url") {
            val once = onAddressForgotten
            onAddressForgotten = {}
            once()
        }
    }

    override suspend fun clear() = data.clear()
}

/** One process over [disk], whose servers answer as [askServer] says for the address asked. */
private class MovingProcess(
    private val disk: MovingDisk,
    scope: CoroutineScope,
    askServer: suspend (String?) -> AppResult<ServerInfo> = { signInOffered },
) {
    val session: AuthSessionStore
    private val settings = SettingsRepositoryImpl(disk, lazy { session }, allowsFallback = { _, _ -> true })
    val decision: SignInDecision

    init {
        session =
            AuthSessionStore(
                secureStorage = disk,
                serverConfig = settings,
                instanceRepository =
                    mock<InstanceRepository> {
                        everySuspend { getServerInfo(any()) } calls { askServer(disk.data["server_url"]) }
                    },
                policyStream =
                    lazyOf(
                        object : RegistrationPolicyStream {
                            override fun streamPolicy() = emptyFlow<RegistrationPolicy>()
                        },
                    ),
                scope = scope,
            )
        decision = SignInDecision(session, scope)
    }

    private val adoptServer = AdoptServerUseCase(settings, session::clearAuthTokens)

    suspend fun moveTo(server: String) = adoptServer(url = server, instanceId = "id of $server")
}

private fun serverInfo(setupRequired: Boolean) =
    AppResult.Success(
        ServerInfo(
            name = "Test",
            version = "1.0.0",
            apiVersion = "v1",
            setupRequired = setupRequired,
            registrationPolicy = RegistrationPolicy.OPEN,
            instanceId = "test-instance",
        ),
    )

private val signInOffered = serverInfo(setupRequired = false)

/**
 * Moving to another server forgets the old one's address before it stores the new one, so for a moment there is none.
 * What was already under way for the old server must not decide the sign-in in that moment, nor after it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MovingServerSignInTest :
    FunSpec({
        test("the old server's answer, arriving while no address is stored, decides nothing") {
            runTest {
                val disk = MovingDisk().apply { data.remove("user_id") }
                val fromA = CompletableDeferred<AppResult<ServerInfo>>()
                val process =
                    MovingProcess(disk, backgroundScope) { address ->
                        if (address == SERVER_A) fromA.await() else signInOffered
                    }
                val asking = launch { process.session.checkServerStatus() }
                runCurrent()
                var midMove: AuthState? = null
                disk.onAddressForgotten = {
                    fromA.complete(serverInfo(setupRequired = true))
                    asking.join()
                    midMove = process.session.authState.value
                }

                process.moveTo(SERVER_B)

                midMove shouldBe AuthState.NeedsLogin()
                process.session.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true)
            }
        }

        test("a stored sign-in being read when the listener moves is not restored on the new server, nor read again") {
            runTest {
                val disk = MovingDisk().apply { isOut = true }
                val process = MovingProcess(disk, backgroundScope)
                process.session.fallBackToSignIn()
                process.session.authState.value shouldBe
                    AuthState.NeedsLogin(openRegistration = true, storedSignInUnreadable = true)

                disk.isOut = false
                disk.onUserIdRead = { process.moveTo(SERVER_B) }
                process.decision.start()
                runCurrent()
                process.session.authState.value shouldBe AuthState.NeedsLogin(openRegistration = true)

                var isReadAgain = false
                disk.onUserIdRead = { isReadAgain = true }
                process.decision.start()
                runCurrent()
                isReadAgain shouldBe false
            }
        }

        test("a move cut short with no address stored leads to choosing a server at the next launch") {
            runTest {
                val disk = MovingDisk().apply { refusedSave = "library_server_id" }

                shouldThrow<SecureStorageUnavailableException> { MovingProcess(disk, backgroundScope).moveTo(SERVER_B) }

                val next = MovingProcess(disk, backgroundScope)
                next.decision.awaitDecided() shouldBe AuthState.NeedsServerUrl
            }
        }
    })
