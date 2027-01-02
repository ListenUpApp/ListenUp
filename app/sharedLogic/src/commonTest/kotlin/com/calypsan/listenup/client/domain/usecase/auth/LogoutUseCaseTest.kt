package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.LibraryResetHelper
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.playback.EnginePlaybackStateProvider
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionRig
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.test.fake.FakeAssistantAccessPreference
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.client.test.fake.FakeProfilePinRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.SecureStorageUnavailableException
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verify.VerifyMode.Companion.order
import dev.mokkery.verifySuspend
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

private class LogoutFixture {
    val authRepository: AuthRepository = mock()
    val authSession: AuthSession = mock()
    val userRepository: UserRepository = mock()
    val syncRepository: SyncRepository = mock()
    val rpcCacheInvalidator: RpcCacheInvalidator = mock()
    val libraryResetHelper: LibraryResetHelper = mock()
    val engine = FakePlayerEngine()
    val assistantAccess = FakeAssistantAccessPreference(initial = true)
    val profilePin = FakeProfilePinRepository(onThisDevice = true)

    fun build(
        playerSession: PlayerSession? = null,
        sendHeldFinish: suspend () -> Unit = {},
        stopPlayback: suspend () -> Unit = {},
        settleSaves: suspend () -> Unit = {},
    ): LogoutUseCase =
        LogoutUseCase(
            authRepository = authRepository,
            authSession = authSession,
            userRepository = userRepository,
            syncRepository = syncRepository,
            rpcCacheInvalidator = rpcCacheInvalidator,
            libraryResetHelper = libraryResetHelper,
            playbackStateProvider = EnginePlaybackStateProvider(engine),
            assistantAccess = assistantAccess,
            profilePin = profilePin,
            playerSession = playerSession,
            sendHeldFinish = sendHeldFinish,
            stopPlayback = stopPlayback,
            settleSaves = settleSaves,
        )
}

private fun createFixture(): LogoutFixture {
    val fixture = LogoutFixture()
    everySuspend { fixture.authSession.getRefreshToken() } returns RefreshToken("refresh")
    everySuspend { fixture.authSession.clearAuthTokens() } returns Unit
    everySuspend { fixture.userRepository.clearUsers() } returns Unit
    everySuspend { fixture.authRepository.logout() } returns AppResult.Success(Unit)
    everySuspend { fixture.syncRepository.disconnect() } returns Unit
    everySuspend { fixture.rpcCacheInvalidator.invalidateAll() } returns Unit
    everySuspend { fixture.libraryResetHelper.clearLibraryData(discardPendingOperations = true) } returns Unit
    return fixture
}

/**
 * Tests for [LogoutUseCase] — best-effort server revoke + always-clean
 * local logout.
 */
class LogoutUseCaseTest :
    FunSpec({

        test("logout calls server then clears local state") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase()

                verifySuspend { fixture.authRepository.logout() }
                verifySuspend { fixture.authSession.clearAuthTokens() }
                verifySuspend { fixture.userRepository.clearUsers() }
            }
        }

        test("a finish that was still held goes out before the session ends, whichever way it does") {
            runTest {
                val fixture = createFixture()
                var sent = 0
                everySuspend { fixture.authRepository.logout() } calls {
                    sent shouldBe 1
                    AppResult.Success(Unit)
                }
                everySuspend { fixture.syncRepository.disconnect() } calls { sent shouldNotBe 0 }
                val useCase = fixture.build(sendHeldFinish = { sent++ })

                useCase()
                sent shouldBe 1
                useCase.logoutLocally()
                sent shouldBe 2
            }
        }

        test("what plays has stopped before the session is revoked") {
            runTest {
                val fixture = createFixture()
                var isPlaying = true
                everySuspend { fixture.authRepository.logout() } calls {
                    isPlaying shouldBe false
                    AppResult.Success(Unit)
                }

                fixture.build(stopPlayback = { isPlaying = false })()

                verifySuspend { fixture.authRepository.logout() }
            }
        }

        test("a held finish that can't be sent keeps nobody from signing out") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.authRepository.logout() } returns AppResult.Success(Unit)
                val useCase = fixture.build(sendHeldFinish = { error("The database is broken") })

                useCase()
                useCase.logoutLocally()

                verifySuspend(VerifyMode.exactly(1)) { fixture.authRepository.logout() }
                verifySuspend(VerifyMode.exactly(2)) { fixture.userRepository.clearUsers() }
            }
        }

        test("the end of what they heard that can't be saved keeps nobody signed in") {
            runTest {
                val fixture = createFixture()

                fixture.build(stopPlayback = { error("The disk is full") })()

                verifySuspend { fixture.authRepository.logout() }
                verifySuspend { fixture.userRepository.clearUsers() }
            }
        }

        test("a sign-out that is cancelled while it sends a held finish is cancelled") {
            runTest {
                val useCase = createFixture().build(sendHeldFinish = { throw CancellationException("Gone") })

                shouldThrow<CancellationException> { useCase() }
            }
        }

        test("a token that storage won't delete keeps neither its connections nor the user, and is reported") {
            runTest {
                val fixture = createFixture()
                var sweepsSince = 0
                everySuspend { fixture.authSession.clearAuthTokens() } calls {
                    sweepsSince = 0
                    throw SecureStorageUnavailableException("access_token")
                }
                everySuspend { fixture.rpcCacheInvalidator.invalidateAll() } calls { sweepsSince++ }

                shouldThrow<SecureStorageUnavailableException> { fixture.build()() }.key shouldBe "access_token"

                sweepsSince shouldBe 1
                verifySuspend { fixture.userRepository.clearUsers() }
            }
        }

        test("logout still clears local state when server returns failure") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.authRepository.logout() } returns
                    AppResult.Failure(AuthError.SessionNotFound())
                val useCase = fixture.build()

                useCase()

                verifySuspend { fixture.authSession.clearAuthTokens() }
                verifySuspend { fixture.userRepository.clearUsers() }
            }
        }

        test("a server that never answers holds nobody up, and its call is over before anything here is cleared") {
            runTest {
                val fixture = createFixture()
                var isAsking = false
                everySuspend { fixture.authRepository.logout() } calls {
                    isAsking = true
                    try {
                        awaitCancellation()
                    } finally {
                        isAsking = false
                    }
                }
                everySuspend { fixture.syncRepository.disconnect() } calls { isAsking shouldBe false }

                fixture.build()()

                currentTime shouldBe 3_000
                verifySuspend { fixture.authSession.clearAuthTokens() }
                verifySuspend { fixture.userRepository.clearUsers() }
            }
        }

        for ([name, signOut] in [
            "signing out" to suspend { useCase: LogoutUseCase -> useCase() },
            "signing out on this device only" to suspend { useCase: LogoutUseCase -> useCase.logoutLocally() },
        ]) {
            test("$name goes on to its end when whoever asked goes away with the library") {
                runTest {
                    val fixture = createFixture()
                    val useCase = fixture.build()
                    lateinit var screen: Job
                    var hasTokens = true
                    everySuspend {
                        fixture.libraryResetHelper.clearLibraryData(discardPendingOperations = true)
                    } calls { screen.cancel() }
                    everySuspend { fixture.authSession.clearAuthTokens() } calls {
                        yield()
                        hasTokens = false
                    }

                    screen = launch { signOut(useCase) }
                    screen.join()

                    hasTokens shouldBe false
                    verifySuspend { fixture.userRepository.clearUsers() }
                }
            }

            test("$name settles the player's last saves once it has stopped, and before the library is emptied") {
                runTest {
                    val fixture = createFixture()
                    fixture.engine.loadedBookId.value = BookId("b1")
                    val steps = mutableListOf<String>()
                    everySuspend {
                        fixture.libraryResetHelper.clearLibraryData(discardPendingOperations = true)
                    } calls { steps += "emptied" }
                    val useCase =
                        fixture.build(
                            settleSaves = {
                                fixture.engine.loadedBookId.value
                                    .shouldBeNull()
                                steps += "settled"
                            },
                        )

                    signOut(useCase)

                    steps shouldBe ["settled", "emptied"]
                }
            }
        }

        test("logout skips server call when not authenticated") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.authSession.getRefreshToken() } returns null
                val useCase = fixture.build()

                useCase()

                verifySuspend(VerifyMode.not) { fixture.authRepository.logout() }
                verifySuspend { fixture.authSession.clearAuthTokens() }
                verifySuspend { fixture.userRepository.clearUsers() }
            }
        }

        test("logout with an unreadable token still tries the server, then clears local state") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.authSession.getRefreshToken() } throws
                    SecureStorageUnavailableException("refresh_token")
                val useCase = fixture.build()

                useCase()

                verifySuspend(order) {
                    fixture.authRepository.logout()
                    fixture.authSession.clearAuthTokens()
                }
            }
        }

        test("logoutLocally clears tokens without server call") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase.logoutLocally()

                verifySuspend { fixture.authSession.clearAuthTokens() }
                verifySuspend { fixture.userRepository.clearUsers() }
            }
        }

        test("sign-out turns assistants off, so whoever signs in next starts with them shut out") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase()

                fixture.assistantAccess.enabled.value shouldBe false
            }
        }

        test("sign-out takes the PIN off this device, so the next person isn't asked for it") {
            runTest {
                val fixture = createFixture()

                fixture.build().logoutLocally()

                fixture.profilePin.onThisDevice shouldBe false
            }
        }

        test("a local-only sign-out turns assistants off too") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase.logoutLocally()

                fixture.assistantAccess.enabled.value shouldBe false
            }
        }

        test("logout stops what is playing, so the signed-out user's book does not play on") {
            runTest {
                val fixture = createFixture()
                fixture.engine.loadedBookId.value = BookId("book-1")
                val useCase = fixture.build()

                useCase()

                fixture.engine.loadedBookId.value
                    .shouldBeNull()
            }
        }

        test("logout stops the sync engine so it can't reconnect against a dead session") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase()

                verifySuspend { fixture.syncRepository.disconnect() }
            }
        }

        test("logout invalidates cached RPC connections so they can't be reused by the next user") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase()

                verifySuspend { fixture.rpcCacheInvalidator.invalidateAll() }
            }
        }

        test("logoutLocally stops the sync engine") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase.logoutLocally()

                verifySuspend { fixture.syncRepository.disconnect() }
            }
        }

        test("logout clears library data including pending operations, discarding unsent edits") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase()

                verifySuspend { fixture.libraryResetHelper.clearLibraryData(discardPendingOperations = true) }
            }
        }

        test("logout stops the sync engine before clearing library data") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase()

                // The engine must be fully stopped before the data it could still be touching
                // (an in-flight SSE apply, an outbox drain) gets wiped out from under it.
                verifySuspend(order) {
                    fixture.syncRepository.disconnect()
                    fixture.libraryResetHelper.clearLibraryData(discardPendingOperations = true)
                }
            }
        }

        test("logout clears library data before clearing auth tokens") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase()

                verifySuspend(order) {
                    fixture.libraryResetHelper.clearLibraryData(discardPendingOperations = true)
                    fixture.authSession.clearAuthTokens()
                }
            }
        }

        // An idempotent read in flight when the first sweep force-closes its connection retries on a
        // FRESH lease — and that connect mints its socket ticket from the token still stored, because
        // tokens are cleared last. The sweep after the clear is what closes that socket; without it the
        // previous user's socket becomes the channel's live connection and serves the next login.
        test("logout sweeps the RPC connections again after the tokens are cleared") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase()

                verifySuspend(order) {
                    fixture.authSession.clearAuthTokens()
                    fixture.rpcCacheInvalidator.invalidateAll()
                }
            }
        }

        test("local-only logout sweeps the RPC connections again after the tokens are cleared") {
            runTest {
                val fixture = createFixture()
                val useCase = fixture.build()

                useCase.logoutLocally()

                verifySuspend(order) {
                    fixture.authSession.clearAuthTokens()
                    fixture.rpcCacheInvalidator.invalidateAll()
                }
            }
        }

        test("logout closes the loaded book and clears its device-local key") {
            runTest {
                val rig = PlayerSessionRig(this, storedBookId = "b1")
                try {
                    rig.withBook("b1")
                    runCurrent()
                    rig.session.state.value
                        .shouldBeInstanceOf<PlayerSessionState.Loaded>()
                    val useCase = createFixture().build(playerSession = rig.session)

                    useCase()
                    runCurrent()

                    rig.store.stored.shouldBeNull()
                    rig.session.state.value shouldBe PlayerSessionState.NothingLoaded
                    rig.session.signOuts.value shouldBe 1
                } finally {
                    rig.close()
                }
            }
        }

        test("local-only logout closes the loaded book too") {
            runTest {
                val rig = PlayerSessionRig(this, storedBookId = "b1")
                try {
                    rig.withBook("b1")
                    runCurrent()
                    val useCase = createFixture().build(playerSession = rig.session)

                    useCase.logoutLocally()
                    runCurrent()

                    rig.store.stored.shouldBeNull()
                    rig.session.state.value shouldBe PlayerSessionState.NothingLoaded
                    rig.session.signOuts.value shouldBe 1
                } finally {
                    rig.close()
                }
            }
        }
    })
