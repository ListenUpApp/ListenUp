package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.client.data.remote.ImageApiContract
import com.calypsan.listenup.client.data.sync.ImageDownloaderContract
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ImageStagingRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/**
 * Implementation of ImageRepository that delegates to data layer components.
 *
 * This adapter bridges the domain ImageRepository interface to the existing
 * data layer implementations:
 * - ImageDownloaderContract for download operations
 * - ImageStorage for local file operations
 * - ImageApiContract for upload operations
 */
internal class ImageRepositoryImpl(
    private val imageDownloader: ImageDownloaderContract,
    private val imageStorage: ImageStorage,
    private val imageApi: ImageApiContract,
    private val appScope: CoroutineScope,
    private val serverSupport: ServerSupport,
) : ImageRepository,
    ImageStagingRepository {
    // An image is whole in memory until it is on disk. Going fast through a library whose images aren't there yet asks
    // for hundreds within seconds, which is more than a television's app may use altogether.
    private val fetches = NewestFirstQueue(scope = appScope, atOnce = FETCHES_AT_ONCE)

    // ========== Book Cover Operations ==========

    override suspend fun deleteBookCover(bookId: BookId): AppResult<Unit> = imageDownloader.deleteCover(bookId)

    override suspend fun downloadBookCover(bookId: BookId): AppResult<Boolean> = imageDownloader.downloadCover(bookId)

    // Fire-and-forget cache warms: one that fails is asked for again by whatever shows the image next.

    override fun ensureBookCoverCached(bookId: BookId) =
        fetch("book ${bookId.value}", COVER_LIMIT) { imageDownloader.downloadCover(bookId) }

    override suspend fun awaitBookCoverCached(bookId: BookId): Boolean {
        if (!bookCoverExists(bookId)) {
            val image = "book ${bookId.value}"
            fetches.askLast(image) { download(image, COVER_LIMIT) { imageDownloader.downloadCover(bookId) } }
        }
        return bookCoverExists(bookId)
    }

    override fun ensureContributorImageCached(contributorId: String) =
        fetch("contributor $contributorId", PHOTO_LIMIT) { imageDownloader.downloadContributorImage(contributorId) }

    override fun ensureSeriesCoverCached(seriesId: String) =
        fetch("series $seriesId", COVER_LIMIT) { imageDownloader.downloadSeriesCover(seriesId) }

    override fun ensureUserAvatarCached(userId: String) =
        fetch("user $userId", PHOTO_LIMIT) { imageDownloader.downloadUserAvatar(userId, forceRefresh = false) }

    private fun fetch(
        image: String,
        limit: Duration,
        from: suspend () -> AppResult<Boolean>,
    ) = fetches.ask(image) { download(image, limit, from) }

    private suspend fun download(
        image: String,
        limit: Duration,
        from: suspend () -> AppResult<Boolean>,
    ) {
        val result =
            withTimeoutOrNull(limit) { from() }
                ?: AppResult.Failure(TransportError.Timeout(debugInfo = "Not there after $limit"))
        if (result is AppResult.Failure) {
            logger.warn { "Fetching $image failed: [${result.error.code}] ${result.error.debugInfo.orEmpty()}" }
        }
    }

    override suspend fun saveBookCoverStaging(
        bookId: BookId,
        imageData: ByteArray,
    ): AppResult<Unit> = imageStorage.saveCoverStaging(bookId, imageData)

    override fun getBookCoverStagingPath(bookId: BookId): String = imageStorage.getCoverStagingPath(bookId)

    override suspend fun deleteBookCoverStaging(bookId: BookId): AppResult<Unit> =
        imageStorage.deleteCoverStaging(bookId)

    override suspend fun commitBookCoverStaging(bookId: BookId): AppResult<Unit> =
        imageStorage.commitCoverStaging(bookId)

    override suspend fun uploadBookCover(
        bookId: String,
        imageData: ByteArray,
        filename: String,
    ): AppResult<String> = imageApi.uploadBookCover(bookId, imageData, filename).map { it.imageUrl }

    // ========== Series Cover Operations ==========

    override suspend fun saveSeriesCoverStaging(
        seriesId: String,
        imageData: ByteArray,
    ): AppResult<Unit> = imageStorage.saveSeriesCoverStaging(seriesId, imageData)

    override fun getSeriesCoverStagingPath(seriesId: String): String = imageStorage.getSeriesCoverStagingPath(seriesId)

    override suspend fun deleteSeriesCoverStaging(seriesId: String): AppResult<Unit> =
        imageStorage.deleteSeriesCoverStaging(seriesId)

    override suspend fun commitSeriesCoverStaging(seriesId: String): AppResult<Unit> =
        imageStorage.commitSeriesCoverStaging(seriesId)

    override suspend fun uploadSeriesCover(
        seriesId: String,
        imageData: ByteArray,
        filename: String,
    ): AppResult<String> = imageApi.uploadSeriesCover(seriesId, imageData, filename).map { it.imageUrl }

    // ========== Contributor Image Operations ==========

    override suspend fun downloadContributorImage(contributorId: String): AppResult<ByteArray> =
        imageApi.downloadContributorImage(contributorId)

    override suspend fun saveContributorImage(
        contributorId: String,
        imageData: ByteArray,
    ): AppResult<Unit> = imageStorage.saveContributorImage(contributorId, imageData)

    override fun getContributorImagePath(contributorId: String): String =
        imageStorage.getContributorImagePath(contributorId)

    override suspend fun uploadContributorImage(
        contributorId: String,
        imageData: ByteArray,
        filename: String,
        frame: ImageFrame?,
    ): AppResult<String> =
        imageApi
            .uploadContributorImage(
                contributorId = contributorId,
                imageData = imageData,
                filename = filename,
                frame = frame.takeIf { serverSupport.supports(ServerFeature.IMAGE_FRAMING) },
            ).map { it.imageUrl }

    override suspend fun saveContributorImageStaging(
        contributorId: String,
        imageData: ByteArray,
    ): AppResult<Unit> = imageStorage.saveContributorImageStaging(contributorId, imageData)

    override fun getContributorImageStagingPath(contributorId: String): String =
        imageStorage.getContributorImageStagingPath(contributorId)

    override suspend fun deleteContributorImageStaging(contributorId: String): AppResult<Unit> =
        imageStorage.deleteContributorImageStaging(contributorId)

    override suspend fun commitContributorImageStaging(contributorId: String): AppResult<Unit> =
        imageStorage.commitContributorImageStaging(contributorId)

    // ========== Contributor Image Path Operations ==========

    override fun contributorImageExists(contributorId: String): Boolean =
        imageStorage.contributorImageExists(contributorId)

    // ========== Book Cover Path Operations ==========

    override fun bookCoverExists(bookId: BookId): Boolean = imageStorage.exists(bookId)

    override fun getBookCoverPath(bookId: BookId): String = imageStorage.getCoverPath(bookId)

    // ========== Series Cover Path Operations ==========

    override fun seriesCoverExists(seriesId: String): Boolean = imageStorage.seriesCoverExists(seriesId)

    override fun getSeriesCoverPath(seriesId: String): String = imageStorage.getSeriesCoverPath(seriesId)

    // ========== User Avatar Operations ==========

    override fun userAvatarExists(userId: String): Boolean = imageStorage.userAvatarExists(userId)

    override fun getUserAvatarPath(userId: String): String = imageStorage.getUserAvatarPath(userId)

    override suspend fun downloadUserAvatar(
        userId: String,
        forceRefresh: Boolean,
    ): AppResult<Boolean> = imageDownloader.downloadUserAvatar(userId, forceRefresh)

    // ========== Fire-and-forget staging cleanup ==========

    override fun requestBookCoverStagingCleanup(bookId: BookId) {
        appScope.launch {
            when (val r = deleteBookCoverStaging(bookId)) {
                is AppResult.Failure -> {
                    logger.warn { "Staging cleanup failed for book ${bookId.value}: ${r.message}" }
                }

                is AppResult.Success -> {}
            }
        }
    }

    override fun requestSeriesCoverStagingCleanup(seriesId: String) {
        appScope.launch {
            when (val r = deleteSeriesCoverStaging(seriesId)) {
                is AppResult.Failure -> {
                    logger.warn { "Staging cleanup failed for series $seriesId: ${r.message}" }
                }

                is AppResult.Success -> {}
            }
        }
    }

    override fun requestContributorImageStagingCleanup(contributorId: String) {
        appScope.launch {
            when (val r = deleteContributorImageStaging(contributorId)) {
                is AppResult.Failure -> {
                    logger.warn { "Staging cleanup failed for contributor $contributorId: ${r.message}" }
                }

                is AppResult.Success -> {}
            }
        }
    }

    private companion object {
        const val FETCHES_AT_ONCE = 3

        /*
         * How long one image may keep its place, all its tries included; without a limit a server that stops answering
         * holds every place for minutes. Each is long enough for one request to use all the time it has, and too short
         * for a second one after that: a line too slow for the first is too slow for the second.
         */
        val COVER_LIMIT = 65.seconds
        val PHOTO_LIMIT = 35.seconds
    }
}
