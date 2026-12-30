package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.model.User
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.client.core.endsWithin
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.connection.ServerAbilitiesStore
import com.calypsan.listenup.client.data.profile.KnownServer
import com.calypsan.listenup.client.data.profile.ProfileAccount
import com.calypsan.listenup.client.data.profile.ProfilePerson
import com.calypsan.listenup.client.data.profile.TypedPassword
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.auth.AdoptServerUseCase
import com.calypsan.listenup.client.domain.usecase.auth.LoginUseCase
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.koin.core.Koin
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/** How long a profile about to be removed tries to send what it still holds. Someone is waiting for the answer. */
private val LAST_SEND_TIMEOUT = 5.seconds

private fun User.asPerson() = ProfilePerson(userId = idString, name = displayName, email = email)

/** [ProfileAccount] over the open profile's [koin]. */
internal class KoinProfileAccount(
    private val koin: Koin,
) : ProfileAccount {
    override suspend fun person(): ProfilePerson? = koin.get<UserRepository>().getCurrentUser()?.asPerson()

    override fun observePerson(): Flow<ProfilePerson?> =
        koin
            .get<UserRepository>()
            .observeCurrentUser()
            .map { it?.asPerson() }
            .distinctUntilChanged()

    override suspend fun server(): KnownServer? {
        val config = koin.get<ServerConfig>()
        return try {
            config.getServerUrl()?.let { url ->
                KnownServer(
                    url = url.value,
                    remoteUrl = config.getRemoteUrl()?.value,
                    instanceId = config.getConnectedServerId(),
                    takesNewAccounts =
                        koin
                            .get<ServerAbilitiesStore>()
                            .serverAbilities.value
                            ?.takesNewAccounts == true,
                )
            }
        } catch (e: SecureStorageUnavailableException) {
            // The one remembered from last time still stands.
            logger.warn(e) { "Can't tell which server a profile is on" }
            null
        }
    }

    override suspend fun startOn(server: KnownServer) {
        try {
            koin.get<AdoptServerUseCase>()(server.url, server.instanceId)
            koin.get<ServerConfig>().setRemoteUrl(server.remoteUrl)
        } catch (e: SecureStorageUnavailableException) {
            // They land on the screen that finds a server instead.
            logger.warn(e) { "Couldn't hand a new profile its server" }
        }
    }

    override suspend fun catchUpWithServer() {
        try {
            koin.get<AdoptServerUseCase>().catchUp()
        } catch (e: SecureStorageUnavailableException) {
            // Tried again the next time it opens. Until then every call carries a sign-in the new server refuses.
            logger.warn(e) { "Can't tell whether a library is from this device's server" }
        }
    }

    override fun holdTypedPassword() {
        koin.get<TypedPassword>().isWanted = true
    }

    override fun typedPassword(): String? = koin.get<TypedPassword>().value

    override suspend fun signIn(
        email: String,
        password: String,
    ): AppResult<Unit> = koin.get<LoginUseCase>()(email, password).map { }

    override suspend fun refreshPin(): AppResult<Unit> = koin.get<ProfilePinRepository>().refresh()

    override suspend fun refreshPinBehindTheList(): AppResult<Unit> {
        koin.get<LocalPreferences>().initializeLocalPreferences()
        return refreshPin()
    }

    override suspend fun setPin(
        pin: String,
        password: String,
    ): AppResult<Unit> = koin.get<ProfilePinRepository>().setWithPassword(pin, password)

    override suspend fun sendUnsent(): Boolean {
        val waiting = koin.get<ListenUpDatabase>().pendingOperationV2Dao()
        if (waiting.countDispatchable() == 0) return true
        val queue = koin.get<PendingOperationQueue>()
        // One drain sends one edit per book, shelf and so on; keep going while that gets anywhere.
        val _ =
            endsWithin(LAST_SEND_TIMEOUT) {
                while (queue.drain().sent > 0) logger.debug { "Sent a wave of edits" }
            }
        return waiting.countDispatchable() == 0
    }

    /** Never fails: the profile's files and keys are erased next, whatever became of this. */
    override suspend fun signOut() {
        val result = suspendRunCatching { koin.get<LogoutUseCase>()() }
        if (result is AppResult.Failure) logger.warn { "A profile did not sign out cleanly: ${result.error}" }
    }
}
