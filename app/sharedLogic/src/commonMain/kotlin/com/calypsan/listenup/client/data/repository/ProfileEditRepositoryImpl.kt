package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.ProfileService
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.image.IMAGE_UPLOAD_FRAME_PART
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.dto.image.ImageFraming
import com.calypsan.listenup.api.dto.image.invalidImageFrame
import com.calypsan.listenup.api.dto.profile.AvatarUploadResponse
import com.calypsan.listenup.api.dto.profile.PasswordChange
import com.calypsan.listenup.api.dto.profile.UpdateProfileRequest
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.connection.unsupportedByServer
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.appJson
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.data.local.db.PublicProfileDao
import com.calypsan.listenup.client.data.local.db.PublicProfileEntity
import com.calypsan.listenup.client.data.local.db.UserDao
import com.calypsan.listenup.client.data.local.db.UserEntity
import com.calypsan.listenup.client.data.remote.ApiClientFactory
import com.calypsan.listenup.client.data.remote.NonRpcReason
import com.calypsan.listenup.client.data.remote.NonRpcTransport
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.ProfileEditRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.call.body
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

private const val NO_CURRENT_USER_MESSAGE = "No current user"
private const val NO_CURRENT_USER_FOUND_MESSAGE = "No current user found"
private const val AUTO_VALUE = "auto"
private const val IMAGE_VALUE = "image"
private const val AVATAR_UPLOAD_PATH = "/api/v1/profile/avatar"
private val logger = KotlinLogging.logger {}

/**
 * Performs the multipart avatar upload against the REST endpoint.
 *
 * Extracted as an interface so [ProfileEditRepositoryImpl] can be constructed in tests
 * without requiring a live [ApiClientFactory] (which is a final class).
 */
internal fun interface AvatarUploader {
    /**
     * POST [imageData] — and [frame], as the `frame` form field, when the user framed it — to the avatar endpoint; on
     * success the server's [AvatarUploadResponse]: the avatar version and the frame it stored, exactly what the observed
     * row must carry.
     */
    suspend fun upload(
        imageData: ByteArray,
        contentType: String,
        frame: ImageFrame?,
    ): AppResult<AvatarUploadResponse>
}

/**
 * Production [AvatarUploader] backed by [ApiClientFactory].
 */
internal fun avatarUploaderOf(clientFactory: ApiClientFactory): AvatarUploader =
    AvatarUploader { imageData, contentType, frame ->
        try {
            val client = clientFactory.getClient()
            val response =
                client.submitFormWithBinaryData(
                    url = AVATAR_UPLOAD_PATH,
                    formData =
                        formData {
                            frame?.let { chosen ->
                                append(
                                    IMAGE_UPLOAD_FRAME_PART,
                                    appJson.encodeToString(ImageFrame.serializer(), chosen),
                                )
                            }
                            append(
                                "file",
                                imageData,
                                Headers.build {
                                    append(HttpHeaders.ContentType, contentType)
                                    append(HttpHeaders.ContentDisposition, "filename=\"avatar\"")
                                },
                            )
                        },
                )
            // The server returns 200 with { avatarUpdatedAt, avatarFrame } — the authoritative avatar version and frame.
            if (response.status.isSuccess()) {
                AppResult.Success(response.body<AvatarUploadResponse>())
            } else {
                AppResult.Failure(
                    ErrorMapper.map(IllegalStateException("avatar upload failed: ${response.status}")),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppResult.Failure(ErrorMapper.map(e))
        }
    }

/**
 * Repository for profile editing operations.
 *
 * [updateProfile] splits on whether a password change is present: a pure name/tagline change
 * routes through [OfflineEditor] (offline-first — writes Room and queues for durable replay on
 * reconnect); a password-bearing change stays fully synchronous online via
 * [updateProfileOnline], because password changes need immediate current-password validation
 * from the server and must never be queued.
 *
 * Avatar upload delegates to [AvatarUploader] (a REST multipart POST). On success it writes the
 * caller's own row in [PublicProfileDao] — the SINGLE avatar source the UI observes — flipping
 * [PublicProfileEntity.avatarType] to `"image"` and stamping the server-returned
 * [PublicProfileEntity.avatarUpdatedAt]. This is the one local write to the otherwise
 * server-synced `public_profiles` table; the eventual firehose echo (higher revision, ServerWins)
 * replaces it without regressing the version. Avatar uploads and revert stay online-only; a frame-only edit,
 * [setAvatarFrame], is offline-first through the profile outbox (the second local write to that row).
 *
 * Mixed transport: profile text edits and the auto-avatar revert ride the [RpcChannel]; only the
 * binary avatar upload (delegated to [AvatarUploader]/[avatarUploaderOf]) goes raw over REST — the
 * reason tagged below.
 */
@NonRpcTransport(
    NonRpcReason.BINARY_TRANSFER,
    justification = "Avatar upload streams raw image bytes via multipart POST; profile edits ride the channel.",
)
internal class ProfileEditRepositoryImpl(
    private val userDao: UserDao,
    private val publicProfileDao: PublicProfileDao,
    private val channel: RpcChannel<ProfileService>,
    private val avatarUploader: AvatarUploader,
    private val imageStorage: ImageStorage,
    private val offlineEditor: OfflineEditor,
    private val serverSupport: ServerSupport,
) : ProfileEditRepository {
    /**
     * Persist changed profile text fields.
     *
     * A password-bearing change is routed to [updateProfileOnline] — always synchronous,
     * never queued, since the server must validate the current password immediately. A pure
     * name/tagline change (no password) is offline-first: it writes Room and enqueues a
     * durable pending op via [OfflineEditor], replaying to the server on reconnect.
     */
    override suspend fun updateProfile(
        firstName: String?,
        lastName: String?,
        tagline: String?,
        password: PasswordChange?,
    ): AppResult<Unit> =
        // Password requires immediate server validation — never queue it. A password-bearing
        // change stays fully synchronous online; a pure name/tagline change is offline-first.
        if (password != null) {
            updateProfileOnline(firstName = firstName, lastName = lastName, tagline = tagline, password = password)
        } else {
            updateProfileOffline(firstName, lastName, tagline)
        }

    /**
     * The offline-first path (no password): apply the optimistic name/tagline merge to Room and
     * enqueue a durable pending op via [OfflineEditor], replaying to the server on reconnect.
     */
    private suspend fun updateProfileOffline(
        firstName: String?,
        lastName: String?,
        tagline: String?,
    ): AppResult<Unit> {
        val user =
            userDao.getCurrentUser()
                ?: run {
                    logger.error { NO_CURRENT_USER_FOUND_MESSAGE }
                    return AppResult.Failure(ErrorMapper.map(IllegalStateException(NO_CURRENT_USER_MESSAGE)))
                }
        val displayName = mergedDisplayName(firstName, lastName, user)
        val now = currentEpochMilliseconds()
        return offlineEditor.edit(
            OutboxChannels.Profile,
            entityId = user.id.value,
            patch = UpdateProfileRequest(displayName = displayName, tagline = tagline),
        ) {
            if (firstName != null || lastName != null) {
                userDao.updateName(
                    userId = user.id.value,
                    firstName = firstName ?: user.firstName.orEmpty(),
                    lastName = lastName ?: user.lastName.orEmpty(),
                    displayName = displayName ?: user.displayName,
                    updatedAt = now,
                )
            }
            if (tagline != null) {
                userDao.updateTagline(userId = user.id.value, tagline = tagline.ifEmpty { null }, updatedAt = now)
            }
        }
    }

    /**
     * The password-bearing path: consolidates name, tagline, and password into one
     * [com.calypsan.listenup.api.ProfileService.updateMyProfile] RPC call, then updates local
     * Room on success so the UI reflects changes immediately. Always synchronous online — this
     * preserves the pre-split behavior for the password-bearing case, where immediate
     * current-password validation from the server must never be queued.
     */
    private suspend fun updateProfileOnline(
        firstName: String?,
        lastName: String?,
        tagline: String?,
        password: PasswordChange?,
    ): AppResult<Unit> =
        withContext(IODispatcher) {
            val user =
                userDao.getCurrentUser() ?: run {
                    logger.error { NO_CURRENT_USER_FOUND_MESSAGE }
                    return@withContext AppResult.Failure(
                        ErrorMapper.map(IllegalStateException(NO_CURRENT_USER_MESSAGE)),
                    )
                }

            // Build the displayName for the RPC only when a name change is requested.
            val displayName = mergedDisplayName(firstName, lastName, user)

            channel
                .call { service ->
                    service.updateMyProfile(
                        UpdateProfileRequest(
                            displayName = displayName,
                            tagline = tagline,
                            password = password,
                        ),
                    )
                }.also { result ->
                    if (result is AppResult.Success) {
                        val now = currentEpochMilliseconds()
                        if (firstName != null || lastName != null) {
                            userDao.updateName(
                                userId = user.id.value,
                                firstName = firstName ?: user.firstName.orEmpty(),
                                lastName = lastName ?: user.lastName.orEmpty(),
                                displayName = displayName ?: user.displayName,
                                updatedAt = now,
                            )
                            logger.info { "Name updated in local cache" }
                        }
                        if (tagline != null) {
                            userDao.updateTagline(
                                userId = user.id.value,
                                tagline = tagline.ifEmpty { null },
                                updatedAt = now,
                            )
                            logger.info { "Tagline updated in local cache" }
                        }
                        if (password != null) {
                            logger.info { "Password changed successfully" }
                        }
                    }
                }.toUnit()
        }

    /**
     * Upload a new avatar image via multipart POST to the REST avatar endpoint.
     *
     * On success writes the caller's own `public_profiles` row (`avatarType = "image"`,
     * `avatarUpdatedAt` = the server-returned version) so the observed avatar re-emits instantly,
     * before any sync round-trip. Also caches the bytes locally for offline render.
     */
    override suspend fun uploadAvatar(
        imageData: ByteArray,
        contentType: String,
        frame: ImageFrame?,
    ): AppResult<Unit> =
        withContext(IODispatcher) {
            val user =
                userDao.getCurrentUser() ?: run {
                    logger.error { NO_CURRENT_USER_FOUND_MESSAGE }
                    return@withContext AppResult.Failure(
                        ErrorMapper.map(IllegalStateException(NO_CURRENT_USER_MESSAGE)),
                    )
                }
            // A server that can't keep a frame shows the photo centered, on every device.
            val kept = frame.takeIf { serverSupport.supports(ServerFeature.IMAGE_FRAMING) }
            when (val uploadResult = avatarUploader.upload(imageData, contentType, kept)) {
                is AppResult.Success -> {
                    writeSelfAvatar(
                        userId = user.id.value,
                        displayName = user.displayName,
                        avatarType = IMAGE_VALUE,
                        avatarUpdatedAt = uploadResult.data.avatarUpdatedAt,
                        avatarFrame = uploadResult.data.avatarFrame,
                    )
                    when (val cached = imageStorage.saveUserAvatar(user.id.value, imageData)) {
                        is AppResult.Failure -> logger.warn { "Avatar local cache write failed: ${cached.error}" }
                        is AppResult.Success -> Unit
                    }
                    logger.info { "Avatar uploaded, public profile flipped to image" }
                    AppResult.Success(Unit)
                }

                is AppResult.Failure -> {
                    logger.error { "Avatar upload failed: ${uploadResult.message}" }
                    AppResult.Failure(uploadResult.error)
                }
            }
        }

    /**
     * Revert to the auto-generated avatar.
     *
     * On the server's confirmation writes the caller's own `public_profiles` row
     * (`avatarType = "auto"`, `avatarUpdatedAt` = the server's fresh version from [Profile.updatedAt])
     * and deletes the now-stale local avatar bytes.
     */
    override suspend fun revertToAutoAvatar(): AppResult<Unit> =
        withContext(IODispatcher) {
            val user =
                userDao.getCurrentUser() ?: run {
                    logger.error { NO_CURRENT_USER_FOUND_MESSAGE }
                    return@withContext AppResult.Failure(
                        ErrorMapper.map(IllegalStateException(NO_CURRENT_USER_MESSAGE)),
                    )
                }
            when (
                val result =
                    channel.call { it.updateMyProfile(UpdateProfileRequest(avatarType = AUTO_VALUE)) }
            ) {
                is AppResult.Success -> {
                    writeSelfAvatar(
                        userId = user.id.value,
                        displayName = user.displayName,
                        avatarType = AUTO_VALUE,
                        avatarUpdatedAt = result.data.updatedAt,
                        avatarFrame = null,
                    )
                    when (val deleted = imageStorage.deleteUserAvatar(user.id.value)) {
                        is AppResult.Failure -> logger.warn { "Avatar local delete failed: ${deleted.error}" }
                        is AppResult.Success -> Unit
                    }
                    logger.info { "Reverted to auto avatar" }
                    AppResult.Success(Unit)
                }

                is AppResult.Failure -> {
                    result
                }
            }
        }

    override suspend fun setAvatarFrame(frame: ImageFrame): AppResult<Unit> {
        if (!serverSupport.supports(ServerFeature.IMAGE_FRAMING)) {
            return unsupportedByServer(ServerFeature.IMAGE_FRAMING)
        }
        val user =
            userDao.getCurrentUser() ?: run {
                logger.error { NO_CURRENT_USER_FOUND_MESSAGE }
                return AppResult.Failure(ErrorMapper.map(IllegalStateException(NO_CURRENT_USER_MESSAGE)))
            }
        val own = publicProfileDao.findById(user.id.value)
        if (own?.avatarType != IMAGE_VALUE) return AppResult.Failure(invalidImageFrame("no image avatar to frame"))
        val framing = ImageFraming(own.avatarUpdatedAt.toString(), frame)
        return offlineEditor.edit(
            OutboxChannels.Profile,
            entityId = user.id.value,
            patch = UpdateProfileRequest(avatarFrame = framing),
        ) {
            publicProfileDao.updateAvatarFrame(user.id.value, framing)
        }
    }

    // ── Plumbing ────────────────────────────────────────────────────────────────

    /**
     * Write the caller's own avatar facet into the observed `public_profiles` row — the single
     * source every avatar render resolves from. Read-modify-write preserves the synced stats and
     * revision on an existing row; when the row hasn't synced yet, a minimal `revision = 0` row is
     * seeded so the optimistic render works before the first catch-up. The eventual firehose echo (higher
     * revision, ServerWins) replaces this row without regressing [avatarUpdatedAt] — the server
     * stamped the same version we wrote here.
     */
    private suspend fun writeSelfAvatar(
        userId: String,
        displayName: String,
        avatarType: String,
        avatarUpdatedAt: Long,
        avatarFrame: ImageFraming?,
    ) {
        val existing = publicProfileDao.findById(userId)
        val row =
            existing?.copy(avatarType = avatarType, avatarUpdatedAt = avatarUpdatedAt, avatarFrame = avatarFrame)
                ?: PublicProfileEntity(
                    id = userId,
                    displayName = displayName,
                    avatarType = avatarType,
                    totalSecondsAllTime = 0,
                    totalSecondsLast7Days = 0,
                    totalSecondsLast30Days = 0,
                    totalSecondsLast365Days = 0,
                    booksFinished = 0,
                    currentStreakDays = 0,
                    longestStreakDays = 0,
                    avatarUpdatedAt = avatarUpdatedAt,
                    revision = 0,
                    deletedAt = null,
                    avatarFrame = avatarFrame,
                )
        publicProfileDao.upsert(row)
    }

    /**
     * Collapses an optional first/last-name change into a display name, merging each unchanged
     * half from [user], or null when neither name field changed (so the patch leaves it untouched).
     */
    private fun mergedDisplayName(
        firstName: String?,
        lastName: String?,
        user: UserEntity,
    ): String? =
        ifOrNull(firstName != null || lastName != null) {
            listOfNotNull(firstName ?: user.firstName, lastName ?: user.lastName)
                .joinToString(" ")
                .ifBlank { null }
        }

    /** Discard the typed data from a successful result, preserving failures. */
    private fun <T> AppResult<T>.toUnit(): AppResult<Unit> =
        when (this) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> this
        }
}
