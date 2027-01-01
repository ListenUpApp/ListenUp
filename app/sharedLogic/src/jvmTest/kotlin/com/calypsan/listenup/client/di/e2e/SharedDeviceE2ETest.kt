package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.client.domain.repository.ProfileEditRepository
import com.calypsan.listenup.client.presentation.auth.SignOut
import com.calypsan.listenup.client.presentation.auth.SignOutStep
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordViewModel
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordUiState
import com.calypsan.listenup.client.data.profile.newPinRecord
import com.calypsan.listenup.client.data.sync.MAX_RETRYABLE_ATTEMPTS
import com.calypsan.listenup.api.dto.profile.SetPinRequest
import com.calypsan.listenup.api.dto.profile.PinProof
import com.calypsan.listenup.api.dto.auth.PasswordResetDecisionOutcome
import com.calypsan.listenup.api.ProfileService
import com.calypsan.listenup.api.AdminUserService
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.AuthServiceAuthed
import com.calypsan.listenup.api.AuthServicePublic
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.auth.AuthSession as Session
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.LoginRequest
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.data.connection.ServerAtAddress
import com.calypsan.listenup.client.data.connection.ServerHere
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.remote.toWebSocketScheme
import com.calypsan.listenup.client.data.repository.DeviceSignInRepositoryImpl
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.bearerAuth
import kotlinx.rpc.krpc.ktor.client.installKrpc
import kotlinx.rpc.krpc.ktor.client.rpc
import kotlinx.rpc.krpc.ktor.client.rpcConfig
import kotlinx.rpc.krpc.serialization.json.json as krpcJson
import kotlinx.rpc.withService
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.profile.DeviceAnswer
import com.calypsan.listenup.client.data.profile.DeviceStage
import com.calypsan.listenup.client.data.profile.ProfileAccount
import com.calypsan.listenup.client.data.profile.ProfileEraser
import com.calypsan.listenup.client.data.profile.ProfileGraphs
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfilePhotos
import com.calypsan.listenup.client.data.profile.ProfileRegistry
import com.calypsan.listenup.client.data.profile.ProfileUi
import com.calypsan.listenup.client.data.profile.SharedDevice
import com.calypsan.listenup.client.data.profile.profileFolder
import com.calypsan.listenup.client.di.KoinProfileAccount
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.isInShell
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.VerifiedServer
import com.calypsan.listenup.client.domain.usecase.auth.AdoptServerUseCase
import com.calypsan.listenup.client.presentation.auth.DeviceCodeUiState
import com.calypsan.listenup.client.presentation.auth.DeviceCodeViewModel
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import com.calypsan.listenup.client.domain.usecase.auth.LoginUseCase
import com.calypsan.listenup.core.error.ErrorBus

private const val PASSWORD = "correct-horse-battery"

/** A book of two stories. */
private val TALES = BookId("tales")

private const val NEW_PASSWORD = "staple-horse-battery"

/** Longer than the server trusts an open connection before it checks again that the session still stands. */
private val SESSION_TRUST = 6.seconds

private const val APP_SCOPE = "appScope"

/** What signing out may take once nothing is left to send, with room for a slow machine. */
private val SIGN_OUT_WAIT = 6.seconds

/** Two people sharing one device, through the real client graphs, files and server. */
class SharedDeviceE2ETest :
    FunSpec({
        // One each: a PIN belongs to the account, so the tests would see each other's.
        lateinit var server: ProfileServer

        beforeTest {
            server = ProfileServer()
            server.hasAnnaAndBen()
        }
        afterTest { server.close() }

        // A ViewModel's scope runs on Main, which a plain JVM doesn't have.
        beforeSpec { Dispatchers.setMain(Dispatchers.Default) }
        afterSpec { Dispatchers.resetMain() }

        test("a second person joins, both come and go by PIN, and a forgotten PIN takes the password") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                device.startAdding() shouldBe DeviceAnswer.PinNeeded(ProfileHome.Original)
                current.setPin("1111")

                device.startAdding() shouldBe DeviceAnswer.Done
                current.signIn("ben")
                device.finishSignIn().shouldBeInstanceOf<DeviceAnswer.PinNeeded>()
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                val ben = registry.last()
                current.makeShelf("Ben's")

                device.showList() shouldBe DeviceAnswer.Done
                registry.profiles().map { it.person?.email } shouldContainExactly ["anna@example.com", "ben@example.com"]
                device.open(ProfileHome.Original, "2222") shouldBe DeviceAnswer.WrongPin(triesLeft = 2)
                device.open(ProfileHome.Original, "1111") shouldBe DeviceAnswer.Done
                current.shelves() shouldNotContain "Ben's"

                device.showList()
                repeat(3) { device.open(ben, "0000") }
                device.open(ben, "2222") shouldBe DeviceAnswer.PasswordNeeded
                device
                    .openWithPassword(ben, "wrong-horse-battery")
                    .shouldBeInstanceOf<DeviceAnswer.Failed>()
                    .error
                    .shouldBeInstanceOf<AuthError.InvalidCredentials>()
                device.openWithPassword(ben, PASSWORD) shouldBe DeviceAnswer.Done
                device.choosePin("3333") shouldBe DeviceAnswer.Done
                current.shelves() shouldContain "Ben's"
            }
        }

        test("a forgotten password is reset on the way to a new PIN, and the new one signs them in") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding() shouldBe DeviceAnswer.Done
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                val ben = registry.last()
                current.makeShelf("Ben's")
                device.showList()

                // The PIN screen has looked for a new one by then, over a connection the reset is about to end.
                device.lookForNewPin(ben) shouldBe false
                device.startReset(ben) shouldBe DeviceAnswer.Done
                current.resetting { screen ->
                    screen.requestReset("ben@example.com")
                    val ticket = screen.await<ForgotPasswordUiState.AwaitingApproval>().ticketId
                    val code = approveReset("anna", server.url, ticket)
                    screen.await<ForgotPasswordUiState.EnterCode>()
                    screen.completeReset(code, NEW_PASSWORD)
                    screen.await<ForgotPasswordUiState.Complete>()
                }
                // Nobody types a new PIN sooner, and by now the server has noticed that the old session is over.
                delay(SESSION_TRUST)
                device.finishReset() shouldBe DeviceAnswer.Done
                device.choosePin("3333") shouldBe DeviceAnswer.Done

                current.shelves() shouldContain "Ben's"
                device.showList()
                device.open(ben, "3333") shouldBe DeviceAnswer.Done
            }
        }

        test("a PIN changed on somebody's phone reaches a shared device that only shows the list") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding() shouldBe DeviceAnswer.Done
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                val ben = registry.last()
                device.showList()
                repeat(3) { device.open(ben, "0000") }

                device.lookForNewPin(ben) shouldBe false
                changePin("ben", server.url, "3333")
                device.lookForNewPin(ben) shouldBe true

                device.open(ben, "3333") shouldBe DeviceAnswer.Done
            }
        }

        test("the new person starts on the first one's server, and so does whoever comes after the last one left") {
            onSharedDevice(url = null) {
                current.koin.get<AdoptServerUseCase>()(server.url, instanceId = null)
                current.signIn("anna")
                current.setPin("1111")

                device.startAdding() shouldBe DeviceAnswer.Done
                current.serverUrl() shouldBe server.url
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done

                device.signOut() shouldBe DeviceAnswer.Done
                device.remove(ProfileHome.Original) shouldBe DeviceAnswer.Done
                device.stage.value.shouldBeInstanceOf<DeviceStage.Library>()
                current.serverUrl() shouldBe server.url
            }
        }

        test("a stranger's server at the address costs nobody anything, and at home everything goes on") {
            onSharedDevice(url = null) {
                val ben = annaAndBenOn(server.url)
                ProfileServer().use { stranger ->
                    stranger.hasAnnaAndBen()
                    device.open(ben, "2222") shouldBe DeviceAnswer.Done
                    current.changeTagline("Written on a train")
                    current.answersAt(stranger.url)

                    current.isRefused()

                    current.state().shouldBeInstanceOf<AuthState.SessionLapsed>()
                    current.koin.get<AuthSession>().getAccessToken() shouldBe null
                    current.shelves() shouldContain "Ben's"
                    device.showList()
                    device.lookForNewPin(ben) shouldBe false
                    device.open(ProfileHome.Original, "1111") shouldBe DeviceAnswer.Done
                    current.isRefused()
                    device.showList()
                    device.open(ben, "2222") shouldBe DeviceAnswer.Done
                    current.shelves() shouldContain "Ben's"

                    current.answersAt(server.url)
                    for (home in [ProfileHome.Original, ben]) {
                        device.showList()
                        val pin = if (home == ben) "2222" else "1111"
                        device.open(home, pin) shouldBe DeviceAnswer.Done
                        current.state().shouldBeInstanceOf<AuthState.SessionLapsed>()

                        // What every app does with a library it opens. The session goes on by itself.
                        current.koin.get<SyncRepository>().connectRealtime()

                        withTimeout(15.seconds) {
                            current.koin
                                .get<AuthSession>()
                                .authState
                                .first { it is AuthState.Authenticated }
                        }
                    }
                    current.connect()
                    account().sendUnsent() shouldBe true
                }
            }
        }

        test("whoever's library was closed while a stranger's server answered goes on once their own is back") {
            for (isRestarted in [false, true]) {
                OneAddress().use { address ->
                    ProfileServer().use { stranger ->
                        stranger.hasAnnaAndBen()
                        server.hasOneMore("cleo")
                        address.answersWith(server.url)
                        onSharedDevice(url = null) {
                            val ben = annaAndBenOn(address.url)
                            val cleo = addPerson("cleo", pin = "3333")
                            val pins = mapOf(ProfileHome.Original to "1111", ben to "2222", cleo to "3333")
                            device.open(ben, "2222") shouldBe DeviceAnswer.Done
                            showLibrary()
                            current.connect()

                            address.answersWith(null)
                            current.changeTagline("Written on a train")
                            address.answersWith(stranger.url)
                            current.awaitState { it is AuthState.SessionLapsed }
                            device.showList()
                            val app = if (isRestarted) restarted() else this
                            app.isRefusedAsItOpens = true
                            for ([home, pin] in pins) {
                                app.device.open(home, pin) shouldBe DeviceAnswer.Done
                                app.showLibrary()
                                app.current.awaitState { it is AuthState.SessionLapsed }
                                // Long enough for whatever else the library asks a server as it opens.
                                delay(3.seconds)
                                app.device.showList()
                            }

                            address.answersWith(server.url)

                            for ([home, pin] in pins) {
                                app.device.open(home, pin) shouldBe DeviceAnswer.Done
                                app.showLibrary()
                                app.current.awaitState { it is AuthState.Authenticated }
                                app.current.connect()
                                if (home == ben) app.current.awaitSyncedTagline("Written on a train")
                                app.device.showList()
                            }
                        }
                    }
                }
            }
        }

        test("after their server was installed again each gets in by signing in, and starts afresh alone") {
            onSharedDevice(url = null) {
                val ben = annaAndBenOn(server.url)
                ProfileServer().use { newServer ->
                    newServer.hasAnnaAndBen()
                    device.open(ProfileHome.Original, "1111") shouldBe DeviceAnswer.Done
                    current.makeShelf("Anna's")
                    current.answersAt(newServer.url)
                    current.isRefused()
                    current.shelves() shouldContain "Anna's"

                    current.signIn("anna")

                    current.shelves() shouldNotContain "Anna's"
                    current.koin.get<ServerAtAddress>().ask() shouldBe ServerHere.Own
                    device.showList()
                    device.open(ben, "2222") shouldBe DeviceAnswer.Done
                    current.isRefused()
                    current.shelves() shouldContain "Ben's"

                    current.signIn("ben")

                    current.shelves() shouldNotContain "Ben's"
                    current.state().shouldBeInstanceOf<AuthState.Authenticated>()

                    // The old server's PIN went with its library. His password lets him in, and he chooses another.
                    device.showList()
                    device.open(ben, "2222") shouldBe DeviceAnswer.PinNeeded(ben)
                    device.openWithPassword(ben, PASSWORD) shouldBe DeviceAnswer.Done
                    device.choosePin("4444") shouldBe DeviceAnswer.Done
                    device.stage.value shouldBe DeviceStage.Library(ben)
                    device.showList()
                    device.open(ben, "4444") shouldBe DeviceAnswer.Done
                }
            }
        }

        test("somebody alone keeps everything too, until they sign in to the other server") {
            ProfileServer().use { newServer ->
                newServer.hasAnnaAndBen()
                onSharedDevice(url = null) {
                    current.adopt(server.url)
                    current.signIn("anna")
                    current.makeShelf("Anna's")
                    current.answersAt(newServer.url)
                    current.isRefused()

                    current.shelves() shouldContain "Anna's"
                    current.state().shouldBeInstanceOf<AuthState.SessionLapsed>()

                    current.signIn("anna")

                    current.shelves() shouldNotContain "Anna's"
                    current.state().shouldBeInstanceOf<AuthState.Authenticated>()
                }
            }
        }

        test("somebody can be taken off the list while a stranger's server answers, and while none does") {
            for (isGone in [false, true]) {
                onSharedDevice(url = null) {
                    val ben = annaAndBenOn(server.url)
                    device.open(ben, "2222") shouldBe DeviceAnswer.Done
                    current.changeTagline("Written on a train")
                    ProfileServer().use { stranger ->
                        current.answersAt(if (isGone) UNREACHABLE else stranger.url)
                        device.showList()

                        device.remove(ben) shouldBe DeviceAnswer.UnsentChanges
                        device.remove(ben, evenIfUnsent = true) shouldBe DeviceAnswer.Done

                        registry.profiles().map { it.home } shouldContainExactly [ProfileHome.Original]
                    }
                }
            }
        }

        test("removing someone sends what they did offline first, and keeps them when it can't") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding()
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                val ben = registry.last()
                device.showList()

                url = UNREACHABLE
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
                current.changeTagline("Written on a train")
                device.showList()
                device.remove(ben) shouldBe DeviceAnswer.UnsentChanges
                registry.profiles().size shouldBe 2

                url = server.url
                device.remove(ben) shouldBe DeviceAnswer.Done
                registry.profiles().map { it.home } shouldContainExactly [ProfileHome.Original]
                SystemFileSystem.exists(profileFolder(folder, ben as ProfileHome.Own)) shouldBe false
                device.stage.value shouldBe DeviceStage.List
            }
            ProfileDevice().use { elsewhere ->
                elsewhere.use(ProfileHome.Original, server.url) {
                    signIn("ben")
                    awaitSyncedTagline("Written on a train")
                }
            }
        }

        test("removing someone tries what is waiting out a server error at once") {
            onSharedDevice(server.url) {
                val ben = annaAndBenOn(server.url)
                url = UNREACHABLE
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
                current.changeTagline("Written on a train")
                current.editsFailed(times = MAX_RETRYABLE_ATTEMPTS)
                device.showList()

                url = server.url
                device.remove(ben) shouldBe DeviceAnswer.Done
            }
        }

        test("removing someone asks first when the server never took an edit of theirs, however often it was sent") {
            onSharedDevice(server.url) {
                val ben = annaAndBenOn(server.url)
                url = UNREACHABLE
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
                current.changeTagline("Written on a train")
                current.editsFailed(times = MAX_RETRYABLE_ATTEMPTS + 1)
                device.showList()

                url = server.url
                device.remove(ben) shouldBe DeviceAnswer.UnsentChanges
                registry.profiles().size shouldBe 2
                device.remove(ben, evenIfUnsent = true) shouldBe DeviceAnswer.Done
                registry.profiles().size shouldBe 1
            }
        }

        test("signing out asks before it loses what the server never took, and Cancel loses nothing") {
            onSharedDevice(server.url) {
                val ben = annaAndBenOn(server.url)
                url = UNREACHABLE
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
                current.changeTagline("Written on a train")
                current.editsFailed(times = MAX_RETRYABLE_ATTEMPTS + 1)
                val signOut = current.koin.get<SignOut>()

                signOut.start()
                signOut.step.first { it == SignOutStep.Asking }
                signOut.cancel()
                current.tagline() shouldBe "Written on a train"
                current.koin.get<AuthSession>().getRefreshToken() shouldNotBe null

                device.signOut() shouldBe DeviceAnswer.UnsentChanges
                device.stage.value.shouldBeInstanceOf<DeviceStage.Library>()

                signOut.start()
                signOut.step.first { it == SignOutStep.Asking }
                signOut.goAhead()
                signOut.step.first { it == SignOutStep.Idle }
                current.koin.get<AuthSession>().getRefreshToken() shouldBe null
            }
        }

        test("signing out doesn't wait for a server that takes calls and answers none, and lets the next person in") {
            OneAddress().use { address ->
                address.answersWith(server.url)
                onSharedDevice(url = null) {
                    current.adopt(address.url)
                    current.signIn("anna")
                    val signOut = current.koin.get<SignOut>()
                    address.freezes()

                    signOut.start()
                    withTimeout(SIGN_OUT_WAIT) { signOut.step.first { it == SignOutStep.Idle } }
                    current.koin.get<AuthSession>().getRefreshToken() shouldBe null

                    address.answersWith(server.url)
                    current.signIn("ben")
                    signOut.step.value shouldBe SignOutStep.Idle
                    current.state().shouldBeInstanceOf<AuthState.Authenticated>()

                    current.changeTagline("Written on a train")
                    address.freezes()
                    signOut.start()
                    signOut.step.first { it == SignOutStep.Asking }
                    signOut.goAhead()
                    withTimeout(SIGN_OUT_WAIT) { signOut.step.first { it == SignOutStep.Idle } }
                    current.koin.get<AuthSession>().getRefreshToken() shouldBe null
                }
            }
        }

        test("the last of two gets to the sign-in page with an edit the server refused, whether it answers or not") {
            for (isAnswering in [true, false]) {
                OneAddress().use { address ->
                    address.answersWith(server.url)
                    onSharedDevice(url = null) {
                        val ben = annaAndBenOn(address.url)
                        device.open(ProfileHome.Original, "1111") shouldBe DeviceAnswer.Done
                        device.signOut() shouldBe DeviceAnswer.Done
                        address.answersWith(null)
                        device.open(ben, "2222") shouldBe DeviceAnswer.Done
                        current.changeTagline("Written on a train")
                        current.editsFailed(times = MAX_RETRYABLE_ATTEMPTS + 1)
                        address.answersWith(server.url)
                        showLibrary()
                        current.connect()
                        if (!isAnswering) address.freezes()
                        val signOut = current.koin.get<SignOut>()

                        signOut.start()
                        signOut.step.first { it == SignOutStep.Asking }
                        signOut.goAhead()

                        withTimeout(SIGN_OUT_WAIT) { signOut.step.first { it == SignOutStep.Idle } }
                        current.state().shouldBeInstanceOf<AuthState.NeedsLogin>()
                        current.shelves() shouldBe []
                        address.answersWith(server.url)
                    }
                }
            }
        }

        test("a token that storage won't delete still leads to the sign-in page, and never serves the next person") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                val auth = current.koin.get<AuthSession>()
                val left = auth.getAccessToken()
                keychain.undeletable = setOf("access_token")
                val signOut = current.koin.get<SignOut>()

                coroutineScope {
                    val reported =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            current.koin
                                .get<ErrorBus>()
                                .errors
                                .first()
                        }
                    signOut.start()
                    withTimeout(SIGN_OUT_WAIT) { reported.await() }
                }

                signOut.step.first { it == SignOutStep.Idle }
                current.state().shouldBeInstanceOf<AuthState.NeedsLogin>()
                account().person() shouldBe null
                auth.getAccessToken() shouldBe left

                // Nobody else gets in beside it.
                val login = current.koin.get<LoginUseCase>()
                login("ben@example.com", PASSWORD).shouldBeInstanceOf<AppResult.Failure>()
                account().person() shouldBe null
                current.state().shouldBeInstanceOf<AuthState.NeedsLogin>()

                keychain.undeletable = emptySet()
                current.signIn("ben")
                account().person()?.email shouldBe "ben@example.com"
                auth.getAccessToken() shouldNotBe left
            }
        }

        test("signing out sends what is waiting first, however long its next try would be, and asks nothing") {
            onSharedDevice(server.url) {
                val ben = annaAndBenOn(server.url)
                url = UNREACHABLE
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
                current.changeTagline("Written on a train")
                current.editsFailed(times = MAX_RETRYABLE_ATTEMPTS)
                device.showList()

                url = server.url
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
                device.signOut() shouldBe DeviceAnswer.Done
            }
            ProfileDevice().use { elsewhere ->
                elsewhere.use(ProfileHome.Original, server.url) {
                    signIn("ben")
                    awaitSyncedTagline("Written on a train")
                }
            }
        }

        test("a story heard to its end with no server is asked about first, then sent, and is never the next person's") {
            OneAddress().use { address ->
                address.answersWith(server.url)
                val series = server.addStories(TALES.value, "Tales of Winter")
                onSharedDevice(url = null) {
                    current.adopt(address.url)
                    current.signIn("anna")
                    val story = current.ordersStories(series)
                    address.answersWith(null)
                    current.hearsToTheEnd(story)
                    current.holdsFinishedByParts()
                    val signOut = current.koin.get<SignOut>()

                    signOut.start()
                    signOut.step.first { it == SignOutStep.Asking }
                    signOut.cancel()
                    current.storiesHeard() shouldContainExactly [story]

                    address.answersWith(server.url)
                    current.connect()
                    signOut.start()
                    signOut.step.first { it == SignOutStep.Idle }
                    current.koin.get<AuthSession>().getRefreshToken() shouldBe null
                    current.storiesHeard() shouldBe []

                    current.signIn("ben")
                    current.awaitStories()
                    current.storiesHeard() shouldBe []
                    current.place(TALES) shouldBe null
                    signOut.start()
                    signOut.step.first { it == SignOutStep.Idle }

                    current.signIn("anna")
                    current.awaitStories()
                    withTimeout(15.seconds) { while (current.storiesHeard() != listOf(story)) delay(20.milliseconds) }
                    withTimeout(15.seconds) { while (current.place(TALES)?.isFinished != true) delay(20.milliseconds) }
                }
            }
        }

        test("the first person can leave, and nothing of theirs stays") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding()
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                device.showList()

                device.remove(ProfileHome.Original) shouldBe DeviceAnswer.Done

                registry
                    .profiles()
                    .single()
                    .person
                    ?.name shouldBe "ben"
                SystemFileSystem.exists(Path(folder, "listenup.db")) shouldBe false
                device.open(registry.last(), "2222") shouldBe DeviceAnswer.Done
                device.signOut() shouldBe DeviceAnswer.Done
                current.koin.get<AuthSession>().getRefreshToken() shouldBe null
            }
        }

        test("the list has everyone's photo as their library shows it, and lets it go when they do") {
            val closeUp = ImageFrame(focusX = 0.4, focusY = 0.3, zoom = 2.0)
            ProfileDevice().use { phone ->
                phone.use(ProfileHome.Original, server.url) {
                    signIn("ben")
                    changePhoto(shade = 40, frame = closeUp)
                }
            }
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding()
                current.signIn("ben")
                device.choosePin("2222") shouldBe DeviceAnswer.Done
                val ben = registry.last()

                // It was put up elsewhere, so it arrives some time after he does.
                awaitPhoto(ben) { it != null }
                registry
                    .profiles()
                    .last()
                    .photo
                    ?.frame shouldBe closeUp
                val first = photoOf(ben)
                photoOf(ProfileHome.Original) shouldBe null

                current.changePhoto(shade = 200)
                awaitPhoto(ben) { it != null && it != first }
                registry
                    .profiles()
                    .last()
                    .photo
                    ?.frame shouldBe null

                device.showList()
                photoOf(ben)?.let { SystemFileSystem.exists(it) } shouldBe true
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
                current.koin.get<ProfileEditRepository>().revertToAutoAvatar() shouldBe AppResult.Success(Unit)
                awaitPhoto(ben) { it == null }
            }
        }

        test("a code signs a device in as whoever approves it, and a refused one signs nobody in") {
            onSharedDevice(server.url) {
                onPhoneOf("anna", server.url) { phone ->
                    current.showingCode(hasOthers = false) { screen ->
                        phone.answer(screen.awaitCode(), approve = false)
                        screen.await<DeviceCodeUiState.Declined>()
                        current.koin.get<AuthSession>().getRefreshToken() shouldBe null

                        screen.newCode()
                        phone.answer(screen.awaitCode(), approve = true)
                        screen.await<DeviceCodeUiState.SignedIn>().name shouldBe "anna"
                    }
                }
                current.connect()
                account().person()?.email shouldBe "anna@example.com"
            }
        }

        test("a second person joins with a code and the PIN they already have") {
            ProfileDevice().use { phone ->
                phone.use(ProfileHome.Original, server.url) {
                    signIn("ben")
                    setPin("2222")
                }
            }
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding() shouldBe DeviceAnswer.Done

                onPhoneOf("ben", server.url) { phone ->
                    current.showingCode(hasOthers = true) { screen ->
                        phone.answer(screen.awaitCode(), approve = true)
                        screen.await<DeviceCodeUiState.SignedIn>().name shouldBe "ben"
                    }
                }

                device.finishSignIn() shouldBe DeviceAnswer.Done
                registry.profiles().map { it.person?.email } shouldContainExactly ["anna@example.com", "ben@example.com"]
                val ben = registry.last()
                device.showList()
                device.open(ben, "2222") shouldBe DeviceAnswer.Done
            }
        }

        test("someone who joins with a code and no PIN isn't let in without one") {
            onSharedDevice(server.url) {
                current.signIn("anna")
                current.setPin("1111")
                device.startAdding() shouldBe DeviceAnswer.Done

                onPhoneOf("ben", server.url) { phone ->
                    current.showingCode(hasOthers = true) { screen ->
                        phone.answer(screen.awaitCode(), approve = true)
                        screen.await<DeviceCodeUiState.SignedIn>()
                    }
                }

                device.finishSignIn().shouldBeInstanceOf<DeviceAnswer.PinNeeded>()
            }
        }
    })

/** Not while somebody's library is open: this opens another graph, and closing it ends that library's jobs too. */
private suspend fun ProfileServer.hasAnnaAndBen() =
    ProfileDevice().use { device ->
        device.use(ProfileHome.Original, url) {
            koin.get<AuthRepository>().setup(person("anna")).shouldBeInstanceOf<AppResult.Success<*>>()
            koin.get<AuthRepository>().register(person("ben")).shouldBeInstanceOf<AppResult.Success<*>>()
        }
    }

/** Takes the server at [url] with the id it gives, as every way to a server does. */
private suspend fun KoinApplication.adopt(url: String) {
    val found = koin.get<InstanceRepository>().verifyServer(url).shouldBeInstanceOf<AppResult.Success<VerifiedServer>>()
    koin.get<AdoptServerUseCase>()(url, found.data.serverInfo.instanceId)
}

/** From now on whatever is at [url] answers at this device's address. */
private suspend fun KoinApplication.answersAt(url: String) {
    val config = koin.get<ServerConfig>()
    config.updateLocalUrl(ServerUrl(url))
    config.setActiveUrl(ServerUrl(url))
}

/** What every way to a server ends in when it refuses the session's tokens. */
private suspend fun KoinApplication.isRefused() = koin.get<AuthSession>().clearSessionCredentials()

private fun KoinApplication.state() = koin.get<AuthSession>().authState.value

/** Waits until the book with the stories and its chapters are here. */
private suspend fun KoinApplication.awaitStories() {
    val chapters = koin.get<ListenUpDatabase>().chapterDao()
    withTimeout(15.seconds) { while (chapters.getChaptersForBook(TALES).size < 2) delay(20.milliseconds) }
}

/** Puts both stories in a reading order of [series], on the server too. Returns the first one's entry. */
private suspend fun KoinApplication.ordersStories(series: SeriesId): ReadingOrderEntryId {
    awaitStories()
    val orders = koin.get<ReadingOrderRepository>()
    val order = orders.create(series, "By winter").shouldBeInstanceOf<AppResult.Success<ReadingOrderId>>().data
    val stories =
        ["Story One", "Story Two"].mapIndexed { index, title ->
            val only = ReadingOrderPartChapter(number = index + 1, title = title, startMs = index * BOOK_MS / 2)
            ReadingOrderPart(TALES, name = title, first = only, last = only)
        }
    orders.addParts(order, stories).shouldBeInstanceOf<AppResult.Success<*>>()
    val edits = koin.get<ListenUpDatabase>().pendingOperationV2Dao()
    withTimeout(15.seconds) { while (edits.countDispatchable() > 0) delay(20.milliseconds) }
    return orders
        .observeReadingOrders()
        .first()
        .orders
        .single()
        .entries
        .first()
        .id
}

/** The player gets to the end of the first story, the entry [story]. */
private suspend fun KoinApplication.hearsToTheEnd(story: ReadingOrderEntryId) {
    val end =
        PlaybackUpdate.PeriodicUpdate(
            positionMs = BOOK_MS / 2 - 1,
            speed = 1f,
            readingOrderEntryId = story.value,
            reachesPartEnd = true,
        )
    koin.get<ProgressTracker>().places.save(TALES, end) shouldBe AppResult.Success(Unit)
}

/** "Yes, I've finished the whole book", on the page a story ends on, where it can still be taken back. */
private fun KoinApplication.holdsFinishedByParts() {
    val finish = PlaybackUpdate.FinishedByParts(System.currentTimeMillis())
    koin.get<ProgressTracker>().run { heldFinish.hold(TALES) { places.save(TALES, finish) shouldBe AppResult.Success(Unit) } }
}

/** The stories marked as finished on this device, whoever they are for. */
private suspend fun KoinApplication.storiesHeard(): List<ReadingOrderEntryId> =
    koin
        .get<ListenUpDatabase>()
        .readingOrderPartMarkDao()
        .observeLive()
        .first()
        .map { ReadingOrderEntryId(it.entryId) }

private suspend fun KoinApplication.place(book: BookId): PlaybackPositionEntity? =
    koin.get<ListenUpDatabase>().playbackPositionDao().get(book)

/** Anna's PIN is 1111, and Ben, whose home this returns, has 2222 and a shelf. The list shows. */
private suspend fun OneApp.annaAndBenOn(url: String): ProfileHome {
    current.adopt(url)
    current.signIn("anna")
    current.setPin("1111")
    device.startAdding() shouldBe DeviceAnswer.Done
    current.signIn("ben")
    device.choosePin("2222") shouldBe DeviceAnswer.Done
    current.makeShelf("Ben's")
    device.showList() shouldBe DeviceAnswer.Done
    return registry.last()
}

/** Adds [name], whose home this returns, with [pin]. The list shows. */
private suspend fun OneApp.addPerson(
    name: String,
    pin: String,
): ProfileHome {
    device.startAdding() shouldBe DeviceAnswer.Done
    current.signIn(name)
    device.choosePin(pin) shouldBe DeviceAnswer.Done
    device.showList() shouldBe DeviceAnswer.Done
    return registry.last()
}

private suspend fun ProfileServer.hasOneMore(name: String) =
    ProfileDevice().use { device ->
        device.use(ProfileHome.Original, url) {
            // There since the round before.
            val _ = koin.get<AuthRepository>().register(person(name))
        }
    }

private suspend fun KoinApplication.awaitState(isReached: (AuthState) -> Boolean) {
    withTimeout(15.seconds) { koin.get<AuthSession>().authState.first { isReached(it) } }
}

private suspend fun KoinApplication.serverUrl() = koin.get<ServerConfig>().getServerUrl()?.value

/**
 * Runs [block] with what the app on somebody's phone answers a request with, signed in as [name]. It isn't a whole second
 * app: two client graphs open at once in one process would share their singletons.
 */
private suspend fun onPhoneOf(
    name: String,
    url: String,
    block: suspend (DeviceSignInRepository) -> Unit,
) {
    asUser(name, url) { http, accessToken ->
        val asking = http.service<AuthServicePublic>("$url/api/rpc/public")
        val answering = http.service<AuthServiceAuthed>("$url/api/rpc/authed", accessToken)
        block(DeviceSignInRepositoryImpl(RpcChannel.forTest(asking), RpcChannel.forTest(answering)) { DeviceInfo() })
    }
}

/** Runs [block] with a session of [name]'s on another device. */
private suspend fun <T> asUser(
    name: String,
    url: String,
    block: suspend (HttpClient, accessToken: String) -> T,
): T {
    val http = HttpClient(OkHttp) { installKrpc() }
    try {
        val session =
            http
                .service<AuthServicePublic>("$url/api/rpc/public")
                .login(LoginRequest(email = "$name@example.com", password = PASSWORD))
                .shouldBeInstanceOf<AppResult.Success<Session>>()
                .data
        return block(http, session.accessToken.value)
    } finally {
        http.close()
    }
}

/** [name], an admin, approves the reset and passes the code on. */
private suspend fun approveReset(
    name: String,
    url: String,
    ticketId: String,
): String =
    asUser(name, url) { http, token ->
        http
            .service<AdminUserService>("$url/api/rpc/authed", token)
            .decidePasswordReset(ticketId, approved = true)
            .shouldBeInstanceOf<AppResult.Success<PasswordResetDecisionOutcome>>()
            .data
            .shouldBeInstanceOf<PasswordResetDecisionOutcome.Approved>()
            .code
    }

private suspend fun changePin(
    name: String,
    url: String,
    pin: String,
) = asUser(name, url) { http, token ->
    http
        .service<ProfileService>("$url/api/rpc/authed", token)
        .setMyPin(SetPinRequest(newPinRecord(pin), PinProof.AccountPassword(PASSWORD))) shouldBe AppResult.Success(Unit)
}

/** Shows the reset screens of this profile while [block] runs, wired to hand the new password on as the app's are. */
private suspend fun KoinApplication.resetting(block: suspend (ForgotPasswordViewModel) -> Unit) {
    val screen = koin.get<ForgotPasswordViewModel>()
    try {
        block(screen)
    } finally {
        screen.viewModelScope.cancel()
    }
}

private suspend inline fun <reified T : ForgotPasswordUiState> ForgotPasswordViewModel.await(): T =
    withTimeout(15.seconds) { state.filterIsInstance<T>().first() }

private inline fun <reified S : Any> HttpClient.service(
    address: String,
    accessToken: String? = null,
): S =
    rpc(toWebSocketScheme(address)) {
        rpcConfig { serialization { krpcJson(contractJson) } }
        if (accessToken != null) bearerAuth(accessToken)
    }.withService<S>()

private suspend fun DeviceSignInRepository.answer(
    code: String,
    approve: Boolean,
) {
    find(code).shouldBeInstanceOf<AppResult.Success<*>>()
    decide(code, approve) shouldBe AppResult.Success(Unit)
}

/** Shows the sign-in code screen of this profile while [block] runs. */
private suspend fun KoinApplication.showingCode(
    hasOthers: Boolean,
    block: suspend (DeviceCodeViewModel) -> Unit,
) {
    val screen = DeviceCodeViewModel(koin.get(), koin.get(), koin.get(), koin.get(), hasOthers = { hasOthers })
    try {
        block(screen)
    } finally {
        screen.viewModelScope.cancel()
    }
}

private suspend fun DeviceCodeViewModel.awaitCode(): String = await<DeviceCodeUiState.Showing>().code

private suspend inline fun <reified T : DeviceCodeUiState> DeviceCodeViewModel.await(): T =
    withTimeout(15.seconds) { state.filterIsInstance<T>().first() }

private suspend fun KoinApplication.setPin(pin: String) {
    koin.get<ProfilePinRepository>().setWithPassword(pin, PASSWORD) shouldBe AppResult.Success(Unit)
}

private suspend fun KoinApplication.changePhoto(
    shade: Int,
    frame: ImageFrame? = null,
) {
    val picture = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
    for (x in 0 until 64) for (y in 0 until 64) picture.setRGB(x, y, Color(shade, x, y).rgb)
    val jpeg = ByteArrayOutputStream().also { ImageIO.write(picture, "jpg", it) }.toByteArray()
    koin.get<ProfileEditRepository>().uploadAvatar(jpeg, "image/jpeg", frame) shouldBe AppResult.Success(Unit)
}

private fun OneApp.photoOf(home: ProfileHome): Path? = device.photoOf(registry.profiles().first { it.home == home })

private suspend fun OneApp.awaitPhoto(
    home: ProfileHome,
    isSo: (Path?) -> Boolean,
) = withTimeout(15.seconds) { while (!isSo(photoOf(home))) delay(20.milliseconds) }

/** The app on one device, with no screens to put away. */
private class OneApp(
    private val hardware: ProfileDevice,
    var url: String?,
    private val scope: CoroutineScope,
    openAtStart: ProfileHome? = ProfileHome.Original,
) : ProfileGraphs {
    lateinit var current: KoinApplication
        private set

    /** Whether something asks the server before the stored sign-in has been read, as a photo to load may. */
    var isRefusedAsItOpens = false
    val keychain = hardware.keychain
    val folder = Path(hardware.root.absolutePath)
    val registry = ProfileRegistry(folder)
    val device =
        SharedDevice(
            registry = registry,
            graphs = this,
            ui =
                object : ProfileUi {
                    override suspend fun leave() = Unit

                    override suspend fun enter(stage: DeviceStage) = Unit
                },
            storage = hardware.keychain,
            eraser = ProfileEraser(folder, hardware.keychain, Path(folder, "listenup.db")),
            photos = ProfilePhotos(folder, registry),
            scope = scope,
            openAtStart = openAtStart,
        )

    override suspend fun open(home: ProfileHome): ProfileAccount {
        current = hardware.open(home, url)
        if (isRefusedAsItOpens) {
            current.isRefused()
            val _ = current.koin.get<SignInDecision>().awaitDecided()
        } else {
            current.koin.get<AuthSession>().initializeAuthState()
        }
        return account()
    }

    /** What the app does for as long as a library shows: connect, and again whenever the sign-in changes. */
    fun showLibrary() {
        val koin = current.koin
        val _ =
            koin.get<CoroutineScope>(named(APP_SCOPE)).launch {
                koin.get<AuthSession>().authState.collect { state ->
                    if (state.isInShell) koin.get<SyncRepository>().connectRealtime()
                }
            }
    }

    /** The app started again on the same device, asking who is listening. The list was showing. */
    fun restarted() = OneApp(hardware, url, scope, openAtStart = null)

    override fun account() = KoinProfileAccount(current.koin)

    override suspend fun close() = hardware.close(current)
}

private suspend fun onSharedDevice(
    url: String?,
    block: suspend OneApp.() -> Unit,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    ProfileDevice().use { hardware ->
        val app = OneApp(hardware, url, scope)
        val _ = app.open(ProfileHome.Original)
        try {
            app.block()
        } finally {
            // The device follows whose library is open, in the database that is about to close.
            scope.coroutineContext.job.cancelAndJoin()
            if (app.device.stage.value != DeviceStage.List) app.close()
        }
    }
}
