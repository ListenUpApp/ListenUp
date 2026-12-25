package com.calypsan.listenup.client.data.sync

import app.cash.turbine.test
import com.calypsan.listenup.api.NotificationService
import com.calypsan.listenup.api.PlaybackService
import com.calypsan.listenup.api.ProfileService
import com.calypsan.listenup.api.UserPreferencesService
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.dto.preferences.UserPreferencesDto
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.repository.UserPreferencesRepositoryImpl
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.domains.RefreshedDomainRouter
import com.calypsan.listenup.client.data.sync.domains.preferencesDomain
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.domain.stats.StatsTimeZone
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest

/**
 * A preference the server refuses — a stats zone its tz database lacks — must not stay in the local
 * cache: the dead-lettered op owes a heal, the preferences channel's heal re-reads the server's values,
 * and the refusal reaches the user on the [ErrorBus].
 */
class RefusedPreferencesHealTest :
    FunSpec({
        test("a refused stats zone heals back to the server's zone and says why") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val errorBus = ErrorBus()
                    val server = RefusingPreferencesService()
                    val prefsChannel = RpcChannel.forTest<UserPreferencesService>(server)
                    val preferencesSender =
                        playbackAndAccountOutboxBindings(
                            playbackChannel = RpcChannel.forTest(mock<PlaybackService>()),
                            userPreferencesChannel = prefsChannel,
                            profileChannel = RpcChannel.forTest(mock<ProfileService>()),
                            notificationChannel = RpcChannel.forTest(mock<NotificationService>()),
                            errorBus = errorBus,
                        ).toMap().getValue(OutboxChannels.Preferences)
                    val queue =
                        PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = preferencesSender, nowMillis = { 1_000L })
                    val authSession = FakeAuthSession(userId = "u1")
                    val repo =
                        UserPreferencesRepositoryImpl(
                            channel = prefsChannel,
                            dao = db.userPreferencesDao(),
                            authSession = authSession,
                            offlineEditor =
                                OfflineEditor(
                                    pendingQueue = queue,
                                    transactionRunner =
                                        object : TransactionRunner {
                                            override suspend fun <R> atomically(block: suspend () -> R): R = block()
                                        },
                                    authSession = authSession,
                                ),
                            serverSupport = FakeServerSupport(),
                        )
                    val reconciler =
                        DrainReconciler(
                            queue = queue,
                            registry = ClientSyncDomainRegistry(),
                            catchUp = NothingToPull,
                            catchUpMutex = Mutex(),
                            refreshedRouter = RefreshedDomainRouter([preferencesDomain { val _ = repo.getPreferences() }]),
                        )

                    errorBus.errors.test {
                        repo.setStatsTimeZone(StatsTimeZone.Manual("Asia/Tokyo"))
                        db.userPreferencesDao().get("u1")?.statsTimeZone shouldBe "Asia/Tokyo"

                        val _ = queue.drain()
                        reconciler.healOwed()

                        awaitItem().shouldBeInstanceOf<ValidationError>().field shouldBe "statsTimeZone"
                        db.userPreferencesDao().get("u1")?.statsTimeZone shouldBe null
                    }
                } finally {
                    db.close()
                }
            }
        }
    })

/** A server whose stored zone is Automatic and whose tz database refuses every zone it is sent. */
private class RefusingPreferencesService : UserPreferencesService {
    override suspend fun getMyPreferences(): AppResult<UserPreferencesDto> =
        AppResult.Success(UserPreferencesDto(1.0f, 30, 10, null, false, statsTimeZone = StatsTimeZone.Automatic))

    override suspend fun updateMyPreferences(request: UpdateUserPreferencesRequest): AppResult<UserPreferencesDto> =
        AppResult.Failure(ValidationError(message = "That time zone isn't recognised.", field = "statsTimeZone"))
}

/** No mirrored domain is involved: the preferences heal must not need a catch-up pull. */
private object NothingToPull : CatchUp {
    override suspend fun <T : Any> fetchTransient(
        handler: SyncDomainHandler<T>,
        fetch: TargetedFetch,
    ): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}
