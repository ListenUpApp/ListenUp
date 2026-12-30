package com.calypsan.listenup.client.data.auth

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.error.TransportError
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
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val OUTSIDE = "https://books.example.com"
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

    private val adoptServer = AdoptServerUseCase(settings, localSignOut = session::clearAuthTokens)

    suspend fun moveTo(
        server: String,
        instanceId: String = "id of $server",
    ) = adoptServer(url = server, instanceId = instanceId)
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
private val nobodyAnswers = AppResult.Failure(TransportError.NetworkUnavailable())

/** Every state [session] shows, from the one it has now, for as long as the test runs. */
private fun TestScope.statesOf(session: AuthSessionStore): List<AuthState> {
    val seen = mutableListOf<AuthState>()
    backgroundScope.launch { session.authState.collect { seen += it } }
    runCurrent()
    return seen
}

/**
 * A server found without an administrator is only that until somebody makes one, and an app can stay open for days. The
 * screen saying so may hold a form somebody has begun, so it goes only for an answer that takes its place.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ServerNotSetUpSignInTest :
    FunSpec({
        fun signedOut() = MovingDisk().apply { data.remove("user_id") }

        test("an app coming back asks again, and offers to sign in once the server has been set up") {
            runTest {
                var answer: AppResult<ServerInfo> = serverInfo(setupRequired = true)
                val process = MovingProcess(signedOut(), backgroundScope) { answer }
                process.decision.decideOnScreen()
                val seen = statesOf(process.session)

                answer = signInOffered
                process.decision.decideOnScreen()
                runCurrent()

                seen shouldContainExactly [AuthState.NeedsSetup, AuthState.NeedsLogin(openRegistration = true)]
            }
        }

        test("coming back to a server still not set up, or not answering, never takes the screen away") {
            runTest {
                var answer: AppResult<ServerInfo> = serverInfo(setupRequired = true)
                val process = MovingProcess(signedOut(), backgroundScope) { answer }
                process.decision.decideOnScreen()
                val seen = statesOf(process.session)

                process.decision.decideOnScreen()
                answer = nobodyAnswers
                process.decision.decideOnScreen()
                runCurrent()

                seen shouldContainExactly [AuthState.NeedsSetup]
            }
        }

        test("an answer that comes once the listener has left that server decides nothing") {
            runTest {
                val late = CompletableDeferred<AppResult<ServerInfo>>()
                var isReturning = false
                val process =
                    MovingProcess(signedOut(), backgroundScope) { address ->
                        if (address == SERVER_A && isReturning) late.await() else serverInfo(setupRequired = true)
                    }
                process.decision.decideOnScreen()
                isReturning = true
                backgroundScope.launch { process.decision.decideOnScreen() }
                runCurrent()

                process.moveTo(SERVER_B)
                process.session.initializeAuthState()
                late.complete(signInOffered)
                runCurrent()

                process.session.authState.value shouldBe AuthState.NeedsSetup
            }
        }

        test("a process that starts while the server can't be reached offers to sign in, never to set it up") {
            runTest {
                val process = MovingProcess(signedOut(), backgroundScope) { nobodyAnswers }
                val seen = statesOf(process.session)

                process.decision.decideOnScreen()
                runCurrent()

                seen.last() shouldBe AuthState.NeedsLogin()
                seen.contains(AuthState.NeedsSetup) shouldBe false
            }
        }
    })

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

        test("choosing the server's own address from outside keeps the session, whoever answers there") {
            runTest {
                for (answering in ["id of $SERVER_A", "a new id"]) {
                    val disk =
                        MovingDisk().apply {
                            data["server_url"] = SERVER_A
                            data["server_remote_url"] = OUTSIDE
                            data["access_token"] = "access"
                            data["refresh_token"] = "refresh"
                            data["session_id"] = "session"
                            data["user_id"] = "anna"
                        }
                    val process = MovingProcess(disk, backgroundScope)
                    process.session.initializeAuthState()

                    process.moveTo(OUTSIDE, instanceId = answering)

                    process.session.authState.value shouldBe
                        AuthState.Authenticated(UserId("anna"), SessionId("session"))
                    disk.data["refresh_token"] shouldBe "refresh"
                    disk.data["server_url"] shouldBe OUTSIDE
                    disk.data["library_server_id"] shouldBe "id of $SERVER_A"
                }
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
