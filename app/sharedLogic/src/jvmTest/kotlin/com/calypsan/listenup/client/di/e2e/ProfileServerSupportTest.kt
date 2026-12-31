package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.preferences.BedtimePreferencesDto
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.connection.ConnectedServerAnswer
import com.calypsan.listenup.client.data.connection.ServerAbilitiesStore
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.data.repository.InstanceRepositoryImpl
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRatingRepository
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.VerifiedServer
import com.calypsan.listenup.core.ServerUrl
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.koin.core.KoinApplication
import org.koin.dsl.module
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val OLD_VERSION = "0.9.1"
private const val BOOK = "dracula"
private val BEDTIME_ON = UpdateUserPreferencesRequest(bedtime = BedtimePreferencesDto(enabled = true))
private val FASTER = UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.5f)

/**
 * Two people take turns on one device, Anna on a new server and Ben on an old one. What a server can do is known, asked
 * and waited for in the profile that uses it, and nowhere else.
 */
class ProfileServerSupportTest :
    FunSpec({
        val annasServer = autoClose(ProfileServer())
        val bensServer = autoClose(ProfileServer())
        val device = autoClose(ProfileDevice())
        val anna = ProfileHome.Original
        val ben = ProfileHome.Own(ProfileId("ben"))

        beforeSpec {
            device.use(anna, annasServer.url) {
                koin.get<AuthRepository>().setup(person("anna")).shouldBeInstanceOf<AppResult.Success<*>>()
                signIn("anna")
            }
            // Old from the first sign-in on: what a server says then is remembered.
            device.use(ben, bensServer.url, OldServer(bensServer.url).bindings) {
                koin.get<AuthRepository>().setup(person("ben")).shouldBeInstanceOf<AppResult.Success<*>>()
                signIn("ben")
            }
        }

        test("a switch between a new and an old server judges each person's options by their own") {
            repeat(2) {
                device.use(anna, annasServer.url) {
                    comeBack()
                    awaitBedtime { it == FeatureAvailability.Available }
                }
                device.use(ben, bensServer.url, OldServer(bensServer.url).bindings) {
                    koin.get<LocalPreferences>().initializeLocalPreferences()
                    (bedtime() == FeatureAvailability.Available) shouldBe false
                    comeBack()
                    awaitBedtime { (it as? FeatureAvailability.NeedsNewerServer)?.serverVersion == OLD_VERSION }
                }
                device.use(anna, UNREACHABLE) {
                    koin.get<LocalPreferences>().initializeLocalPreferences()
                    bedtime() shouldBe FeatureAvailability.Available
                }
            }
        }

        test("a closed profile asks its server nothing more, and keeps the edits that waited for the answer") {
            val silent = OldServer(bensServer.url).apply { isSilent = true }
            device.use(ben, bensServer.url, silent.bindings) {
                comeBack()
                withTimeout(15.seconds) { while (silent.asked.get() == 0) delay(10.milliseconds) }
                queue(BEDTIME_ON)
            }
            val askedAtClose = silent.asked.get()
            askedAtClose shouldBeGreaterThan 0

            device.use(anna, annasServer.url) {
                comeBack()
                queued() shouldBe 0
                delay(2.5.seconds)
            }

            silent.asked.get() shouldBe askedAtClose
            device.use(ben, UNREACHABLE) { queued() shouldBe 1 }
            device.use(ben, bensServer.url) {
                comeBack()
                withTimeout(15.seconds) { while (queued() > 0) delay(10.milliseconds) }
            }
        }

        test("what the connected server is too old for is refused, asked for directly or from the outbox") {
            device.use(ben, bensServer.url, OldServer(bensServer.url).bindings) {
                comeBack()
                withTimeout(15.seconds) {
                    while (koin.get<ConnectedServerAnswer>().abilities() == null) delay(10.milliseconds)
                }

                refreshRatings().shouldBeInstanceOf<TransportError.ServerTooOld>()

                koin.get<BookRatingRepository>().clear(BOOK).shouldBeInstanceOf<AppResult.Success<*>>()
                withTimeout(15.seconds) { while (failed().isEmpty()) delay(10.milliseconds) }
                failed() shouldContainExactly ["TRANSPORT_SERVER_TOO_OLD"]
                koin.get<PendingOperationQueue>().observeFailedOperations().first().forEach {
                    koin.get<PendingOperationQueue>().dismissOp(it.clientOpId)
                }
            }
        }

        test("a server that was too old when last asked gets the call until it says so again") {
            val silent = OldServer(bensServer.url).apply { isSilent = true }
            device.use(ben, bensServer.url, silent.bindings) {
                koin.get<LocalPreferences>().initializeLocalPreferences()
                comeBack()
                koin
                    .get<ServerAbilitiesStore>()
                    .serverAbilities.value
                    ?.version shouldBe OLD_VERSION

                // The real server behind it answers: it has no such book.
                val error = refreshRatings()
                (error is TransportError) shouldBe false
            }
        }

        test("closing sends the edit behind one the server can't keep") {
            device.use(ben, bensServer.url, OldServer(bensServer.url).bindings) {
                comeBack()
                withTimeout(15.seconds) {
                    while (koin.get<ConnectedServerAnswer>().abilities() == null) delay(10.milliseconds)
                }
                delay(300.milliseconds)
                queue(BEDTIME_ON)
                queue(FASTER)
            }

            device.use(ben, UNREACHABLE) { queued() shouldBe 0 }
        }

        test("closing tries an edit that is waiting out a server error") {
            device.use(anna, annasServer.url) {
                comeBack()
                // The send on connecting has to be over, or it takes the edit before the close does.
                delay(300.milliseconds)
                queue(FASTER)
                editsFailed(times = 1)
                queued() shouldBe 1
            }

            device.use(anna, UNREACHABLE) { queued() shouldBe 0 }
        }
    })

/** The server at [url] as one from before Bedtime would answer; [isSilent], it doesn't say what it supports at all. */
private class OldServer(
    url: String,
) {
    val asked = AtomicInteger()

    @Volatile var isSilent = false

    val bindings =
        module {
            single<InstanceRepository> {
                val real =
                    InstanceRepositoryImpl(
                        getServerUrl = { ServerUrl(url) },
                        instanceRpcFactory = get(),
                        persistRemoteUrl = {},
                    )
                object : InstanceRepository by real {
                    override suspend fun verifyServer(baseUrl: String): AppResult<VerifiedServer> {
                        asked.incrementAndGet()
                        if (isSilent) return AppResult.Failure(TransportError.NetworkUnavailable(debugInfo = "silent"))
                        return when (val answer = real.verifyServer(baseUrl)) {
                            is AppResult.Failure -> {
                                answer
                            }

                            is AppResult.Success -> {
                                val info = answer.data.serverInfo.copy(version = OLD_VERSION, features = emptySet())
                                AppResult.Success(answer.data.copy(serverInfo = info))
                            }
                        }
                    }
                }
            }
        }
}

private suspend fun KoinApplication.bedtime(): FeatureAvailability =
    koin.get<FeatureAvailabilities>().observe(ServerFeature.BEDTIME).first()

private suspend fun KoinApplication.awaitBedtime(expected: (FeatureAvailability) -> Boolean) {
    withTimeout(15.seconds) { koin.get<FeatureAvailabilities>().observe(ServerFeature.BEDTIME).first(expected) }
}

/** Puts [patch] in the outbox without waking the engine, as a write just before the close leaves it. */
private suspend fun KoinApplication.queue(patch: UpdateUserPreferencesRequest) {
    val me = checkNotNull(koin.get<AuthSession>().getUserId())
    val payload = contractJson.encodeToString(OutboxChannels.Preferences.serializer, patch)
    val _ =
        koin.get<PendingOperationQueue>().enqueue(
            channel = OutboxChannels.Preferences,
            entityId = me,
            op = OpKind.Update,
            payload = payload,
            ownerUserId = me,
            signal = false,
        )
}

private suspend fun KoinApplication.refreshRatings(): AppError =
    koin
        .get<BookRatingRepository>()
        .refreshExternal(BOOK)
        .shouldBeInstanceOf<AppResult.Failure>()
        .error

private suspend fun KoinApplication.failed(): List<String?> =
    koin
        .get<PendingOperationQueue>()
        .observeFailedOperations()
        .first()
        .map { it.lastError }

private suspend fun KoinApplication.queued(): Int =
    koin
        .get<ListenUpDatabase>()
        .pendingOperationV2Dao()
        .observePending()
        .first()
        .size
