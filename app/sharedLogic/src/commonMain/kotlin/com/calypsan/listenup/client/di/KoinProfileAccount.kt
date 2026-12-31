package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.model.User
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.io.files.Path
import com.calypsan.listenup.client.data.profile.LibraryPhoto
import com.calypsan.listenup.client.domain.model.CachedUserProfile
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.core.IODispatcher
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

/** The kind of avatar that is a photo. */
private const val UPLOADED_AVATAR = "image"

private fun User.asPerson() = ProfilePerson(userId = idString, name = displayName, email = email)

private fun ImageStorage.photoOf(profile: CachedUserProfile?): LibraryPhoto =
    when {
        // Not synced yet.
        profile == null -> LibraryPhoto.NotHere

        profile.avatarType != UPLOADED_AVATAR -> LibraryPhoto.None

        !userAvatarExists(profile.id) -> LibraryPhoto.NotHere

        else -> LibraryPhoto.Here(Path(getUserAvatarPath(profile.id)), profile.avatarFrame)
    }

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

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observePhoto(): Flow<LibraryPhoto> =
        koin
            .get<UserRepository>()
            .observeCurrentUser()
            .map { it?.idString }
            .distinctUntilChanged()
            .flatMapLatest { userId -> if (userId == null) flowOf(LibraryPhoto.None) else observePhotoOf(userId) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observePhotoOf(userId: String): Flow<LibraryPhoto> {
        val images = koin.get<ImageStorage>()
        val profile = koin.get<UserProfileRepository>().observeProfile(userId).distinctUntilChanged()
        return combine(profile, images.observeUserAvatarSaves(userId)) { shown, _ -> shown }
            .transformLatest { shown ->
                val photo = images.photoOf(shown)
                emit(photo)
                if (shown != null && photo == LibraryPhoto.NotHere) {
                    // Its save comes back here. Without one the initials stay, until the next time.
                    val _ = koin.get<ImageRepository>().downloadUserAvatar(userId, forceRefresh = false)
                }
            }.flowOn(IODispatcher)
    }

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

    override suspend fun labelLibrary() {
        try {
            koin.get<AdoptServerUseCase>().labelLibrary()
        } catch (e: SecureStorageUnavailableException) {
            // Tried again the next time it opens. Until then the device's server counts as the library's.
            logger.warn(e) { "Couldn't note which server a library came from" }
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
        val edits = koin.get<ListenUpDatabase>().pendingOperationV2Dao()
        if (edits.countDispatchable() == 0) return edits.countDeadLetters() == 0
        val queue = koin.get<PendingOperationQueue>()
        // One drain sends one edit per book, shelf and so on; keep going while that gets anywhere. This is the last
        // chance to send, so an edit still waiting after a failure is tried too.
        val _ =
            endsWithin(LAST_SEND_TIMEOUT) {
                while (queue.drain(ignoringWaits = true).sent > 0) logger.debug { "Sent a wave of edits" }
            }
        return edits.countDispatchable() == 0 && edits.countDeadLetters() == 0
    }

    /** Never fails: the profile's files and keys are erased next, whatever became of this. */
    override suspend fun signOut() {
        val result = suspendRunCatching { koin.get<LogoutUseCase>()() }
        if (result is AppResult.Failure) logger.warn { "A profile did not sign out cleanly: ${result.error}" }
    }
}
