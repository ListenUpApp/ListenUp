package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.local.documents.DocumentStorage
import com.calypsan.listenup.client.data.local.documents.DocumentStorageImpl
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import com.calypsan.listenup.client.data.remote.ImageApi
import com.calypsan.listenup.client.data.remote.ImageApiContract
import com.calypsan.listenup.client.data.repository.AvatarDownloadRepositoryImpl
import com.calypsan.listenup.client.data.repository.DocumentRepositoryImpl
import com.calypsan.listenup.client.data.repository.DownloadRepositoryImpl
import com.calypsan.listenup.client.data.repository.ImageRepositoryImpl
import com.calypsan.listenup.client.data.repository.PendingImageUploadsImpl
import com.calypsan.listenup.client.data.sync.CoverPresenceReconciler
import com.calypsan.listenup.client.data.sync.ImageDownloader
import com.calypsan.listenup.client.data.sync.ImageDownloaderContract
import com.calypsan.listenup.client.domain.repository.AvatarDownloadRepository
import com.calypsan.listenup.client.domain.repository.DocumentRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ImageStagingRepository
import com.calypsan.listenup.client.domain.repository.PendingImageUploads
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module

/** Koin qualifier for the application-lifetime [kotlinx.coroutines.CoroutineScope]. */
private const val APP_SCOPE = "appScope"

/**
 * Media aggregate Koin wiring — image API, image/cover/avatar download.
 *
 * External dependencies (owned by other modules):
 *  - [com.calypsan.listenup.client.data.remote.ApiClientFactory] — `networkModule`
 *  - [com.calypsan.listenup.client.domain.repository.ServerConfig] — `settingsModule`
 *  - [com.calypsan.listenup.client.domain.repository.ImageStorage] — platform storage module
 *  - [kotlinx.coroutines.CoroutineScope] named `appScope` — `appCoreModule`
 *  - [com.calypsan.listenup.client.data.local.db.DownloadDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.BookDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.domain.repository.BookRepository] — `bookModule`
 *  - [com.calypsan.listenup.client.download.DownloadEnqueuer] — platform download module
 *  - [com.calypsan.listenup.client.data.local.db.BookDocumentDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.PendingImageUploadDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.domain.repository.AuthSession] — `settingsModule`
 *  - [com.calypsan.listenup.client.data.local.images.StoragePaths] — platform storage module
 */
internal val mediaModule: Module =
    module {
        // Image API for downloading cover images and uploading images
        single {
            ImageApi(clientFactory = get(), serverConfig = get())
        } bind ImageApiContract::class

        // Image downloader for batch cover downloads during sync
        single {
            ImageDownloader(
                imageApi = get(),
                imageStorage = get(),
                bookDao = get(),
            )
        } bind ImageDownloaderContract::class

        // ImageRepositoryImpl — one concrete instance bound to both interfaces
        single {
            ImageRepositoryImpl(
                imageDownloader = get(),
                imageStorage = get(),
                imageApi = get(),
                appScope =
                    get(
                        qualifier =
                            named(APP_SCOPE),
                    ),
                serverSupport = get(),
            )
        }
        single<ImageRepository> { get<ImageRepositoryImpl>() }
        single<ImageStagingRepository> { get<ImageRepositoryImpl>() }

        // Covers and photos saved on this device that have not reached the server, retried until it
        // answers. One instance bound to the save paths' interface; the drain scheduler (clientSyncModule)
        // and the sync-apply guards use the concrete class.
        single {
            PendingImageUploadsImpl(
                dao = get(),
                imageStorage = get(),
                imageApi = get(),
                authSession = get(),
                contributorDao = get(),
                server = get(),
            )
        }
        single<PendingImageUploads> { get<PendingImageUploadsImpl>() }

        // DownloadRepository — read-side of download state. Per-book commands still live
        // on DownloadService.
        single<DownloadRepository> {
            DownloadRepositoryImpl(
                downloadDao = get(),
                audioFileDao = get(),
                bookRepository = get(),
                enqueuer = get(),
                transactionRunner = get(),
            )
        }

        // AudioFileDownloader — domain seam that owns the HTTP transport for offline downloads
        // inside :app:sharedLogic, so the Android worker never holds a raw HttpClient (which would
        // drag the Ktor client bridge onto the Swift Export surface).
        single<com.calypsan.listenup.client.download.AudioFileDownloader> {
            com.calypsan.listenup.client.download.AudioFileDownloaderImpl(
                apiClientFactory = get(),
                repository = get(),
                fileManager = get(),
                prepareRepository = get(),
                playbackBandwidthCoordinator = get(),
            )
        }

        // PlaybackBandwidthCoordinator — the "playback preempts downloads" signal. The active
        // player feeds streaming-buffering state; the download paths observe `shouldYield`.
        single<com.calypsan.listenup.client.playback.PlaybackBandwidthCoordinator> {
            com.calypsan.listenup.client.playback.DefaultPlaybackBandwidthCoordinator(
                scope = get(qualifier = named(APP_SCOPE)),
            )
        }

        // AvatarDownloadRepository - owns scope for fire-and-forget avatar downloads
        single<AvatarDownloadRepository> {
            AvatarDownloadRepositoryImpl(
                imageDownloader = get(),
                scope =
                    get(
                        qualifier =
                            named(APP_SCOPE),
                    ),
            )
        }

        // Startup self-heal that converges the coverDownloadedAt marker with the on-disk
        // covers directory. Consumed by SyncRepositoryImpl at engine start.
        single {
            CoverPresenceReconciler(
                bookDao = get(),
                imageStorage = get(),
            )
        }

        // On-disk document cache. A single binding so both the repository (fetch + cache) and
        // the book sync handler (orphan GC on docId rotation) share one instance.
        single<DocumentStorage> { DocumentStorageImpl(get<ProfileStoragePaths>()) }

        // DocumentRepository — on-demand fetch + disk cache for supplementary book documents.
        single<DocumentRepository> {
            DocumentRepositoryImpl(
                documentDao = get(),
                storage = get(),
                clientFactory = get(),
            )
        }
    }
