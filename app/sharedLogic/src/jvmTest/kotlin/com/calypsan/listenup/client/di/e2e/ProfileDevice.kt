package com.calypsan.listenup.client.di.e2e

import org.koin.core.module.Module
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.error.DownloadError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.buildConfigured
import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileSecureStorage
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.di.OFFLINE_COPIES
import com.calypsan.listenup.client.di.PLAYER_SCOPE
import com.calypsan.listenup.client.di.closeProfileGraph
import com.calypsan.listenup.client.di.sharedModules
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.ProfileEditRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.auth.LoginUseCase
import com.calypsan.listenup.client.download.DownloadEnqueuer
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.download.NoDownloadsService
import com.calypsan.listenup.client.playback.EnginePlaybackStateProvider
import com.calypsan.listenup.client.playback.PlaybackStateProvider
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.api.sync.BookSeriesPayload
import com.calypsan.listenup.api.sync.CollectionBookSyncPayload
import com.calypsan.listenup.api.sync.LibraryFolderSyncPayload
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.server.module
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.LibraryFolderRepository
import com.calypsan.listenup.server.services.LibraryRegistry
import com.calypsan.listenup.server.sync.CollectionBookRepository
import com.calypsan.listenup.server.sync.CollectionRepository
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.server.cio.CIO
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.EngineConnectorBuilder
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.ktor.ext.getKoin
import java.io.File
import java.nio.file.Files
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** Where the player's saves are asked for: on one thread, so that a test knows their order. */
private const val PLAYBACK_SCOPE = "playbackScope"

private const val PASSWORD = "correct-horse-battery"

/** How long every book of a [ProfileServer] is. */
internal const val BOOK_MS = 3_600_000L

/** An address nothing listens on, for a profile opened out of reach of its server. */
internal const val UNREACHABLE = "http://127.0.0.1:1"

/** One device: the folder, the keychain and the network that outlive every profile opened on it. */
internal class ProfileDevice : AutoCloseable {
    val root: File = Files.createTempDirectory("profile-device-").toFile()
    val keychain = InMemorySecureStorage()
    private val paths =
        object : StoragePaths {
            override val filesDir: Path = Path(root.absolutePath)
        }
    private val network =
        object : NetworkMonitor {
            override fun isOnline(): Boolean = true

            override val onlineFlow = MutableStateFlow(true)
            override val onUnmeteredNetworkFlow = MutableStateFlow(true)
            override val onLocalNetworkFlow = MutableStateFlow(true)
        }

    /**
     * The whole client graph for [home], over real files, talking to the server at [url], or to its own when null.
     * [extra] takes precedence.
     */
    fun open(
        home: ProfileHome,
        url: String?,
        extra: Module = module { },
    ): KoinApplication =
        koinApplication {
            allowOverride(true)
            modules(sharedModules(home) + deviceBindings(url) + extra)
        }.apply { createEagerInstances() }

    suspend fun close(profile: KoinApplication) {
        closeProfileGraph(profile.koin)
        profile.close()
    }

    /** Opens [home], runs [block] on it and closes it, whatever happens: a profile left open would share its database. */
    suspend fun <T> use(
        home: ProfileHome,
        url: String,
        extra: Module = module { },
        block: suspend KoinApplication.() -> T,
    ): T {
        val profile = open(home, url, extra)
        try {
            return profile.block()
        } finally {
            close(profile)
        }
    }

    override fun close() {
        val _ = root.deleteRecursively()
    }

    private fun deviceBindings(url: String?) =
        module {
            single<StoragePaths> { paths }
            single<SecureStorage> { ProfileSecureStorage(keychain, home = get()) }
            single<NetworkMonitor> { network }
            single<ListenUpDatabase> {
                val file = get<ProfileStoragePaths>().databasePath { File(root, "listenup.db").absolutePath }
                Room.databaseBuilder<ListenUpDatabase>(name = file).buildConfigured(BundledSQLiteDriver())
            }
            single<ServerConfig> {
                if (url == null) FollowedServerConfig(get<SettingsRepositoryImpl>()) else TestServerConfig(url)
            }
            single<PlayerEngine> { FakePlayerEngine() }
            single<PlaybackStateProvider> { EnginePlaybackStateProvider(get()) }
            single(named(PLAYER_SCOPE)) { CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)) }
            single(named(PLAYBACK_SCOPE)) {
                CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
            }
            single {
                ProgressTracker(
                    downloadRepository = get(),
                    positionRepository = get(),
                    scope = get(named(PLAYBACK_SCOPE)),
                    errorBus = get(),
                )
            }
            single(named(OFFLINE_COPIES)) { true }
            single<DeviceInfoProvider> { DeviceInfoProvider { DeviceInfo() } }
            single(named("playbackAvailable")) { false }
            single<DownloadService> { NoDownloadsService() }
            single<DownloadEnqueuer> {
                object : DownloadEnqueuer {
                    override suspend fun enqueue(entity: DownloadEntity): AppResult<Unit> =
                        AppResult.Failure(DownloadError.NotSupported())
                }
            }
        }
}

/** The production server on a port of its own, open to registration. */
internal class ProfileServer : AutoCloseable {
    private val root: File = Files.createTempDirectory("profile-server-").toFile()
    private val server: EmbeddedServer<*, *> =
        embeddedServer(
            factory = CIO,
            environment =
                applicationEnvironment {
                    config =
                        MapApplicationConfig(
                            "database.jdbcUrl" to "jdbc:sqlite:${File(root, "server.db").absolutePath}",
                            "auth.refreshPepper" to "x".repeat(32),
                            "jwt.secret" to "x".repeat(32),
                            "jwt.issuer" to "listenup",
                            "jwt.audience" to "listenup-client",
                            "registration.policy" to "OPEN",
                        )
                },
            configure = {
                connectors.add(
                    EngineConnectorBuilder().apply {
                        host = "127.0.0.1"
                        port = 0
                    },
                )
            },
        ) { module() }.apply { start(wait = false) }

    private val koin get() = server.application.getKoin()

    /** Puts a book called [title] in the library, where every member sees it until a collection takes it. */
    suspend fun addBook(
        id: String,
        title: String,
    ) {
        val library = koin.get<LibraryRegistry>().currentLibrary()
        koin
            .get<LibraryFolderRepository>()
            .upsert(LibraryFolderSyncPayload("folder", library.value, "/books", 0L, 1L, 1L, null))
            .shouldBeInstanceOf<AppResult.Success<*>>()
        koin.get<BookRepository>().upsert(book(id, title, library)).shouldBeInstanceOf<AppResult.Success<*>>()
        val everyone = checkNotNull(koin.get<CollectionRepository>().findSystemCollection(library.value, "ALL_BOOKS"))
        koin
            .get<CollectionBookRepository>()
            .upsert(CollectionBookSyncPayload("in-$id", everyone.id, id, createdAt = 1L, revision = 0L))
            .shouldBeInstanceOf<AppResult.Success<*>>()
    }

    /** Puts the book [id] in the library with two stories, a chapter each, in a series, whose id this returns. */
    suspend fun addStories(
        id: String,
        title: String,
    ): SeriesId {
        addBook(id, title)
        val series = koin.get<SeriesRepository>().resolveOrCreate("Winter Tales")
        val halfMs = BOOK_MS / 2
        val stories =
            book(id, title, koin.get<LibraryRegistry>().currentLibrary()).copy(
                series = [BookSeriesPayload(series.value, "Winter Tales", sequence = 1.0)],
                chapters =
                    [
                        BookChapterPayload("one", "Story One", duration = halfMs, startTime = 0L),
                        BookChapterPayload("two", "Story Two", duration = halfMs, startTime = halfMs),
                    ],
            )
        koin.get<BookRepository>().upsert(stories).shouldBeInstanceOf<AppResult.Success<*>>()
        return series
    }

    suspend fun libraryId(): String = koin.get<LibraryRegistry>().currentLibrary().value

    val url: String = runBlocking { "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}" }

    override fun close() {
        server.stop(100, 500)
        val _ = root.deleteRecursively()
    }
}

private fun book(
    id: String,
    title: String,
    library: LibraryId,
) = BookSyncPayload(
    id = id,
    libraryId = library,
    folderId = FolderId("folder"),
    title = title,
    sortTitle = title,
    subtitle = null,
    description = null,
    publishYear = null,
    publisher = null,
    language = null,
    isbn = null,
    asin = null,
    abridged = false,
    explicit = false,
    totalDuration = BOOK_MS,
    cover = null,
    rootRelPath = "books/$id",
    inode = null,
    scannedAt = 1L,
    contributors = [],
    series = [],
    audioFiles = [],
    chapters = [],
    revision = 0L,
    updatedAt = 0L,
    createdAt = 0L,
    deletedAt = null,
)

internal fun person(name: String) =
    RegisterRequest(email = "$name@example.com", password = PASSWORD, displayName = name)

internal suspend fun KoinApplication.signIn(name: String) {
    (koin.get<ServerConfig>() as? FollowedServerConfig)?.awaitFollowed()
    koin.get<LoginUseCase>()("$name@example.com", PASSWORD).shouldBeInstanceOf<AppResult.Success<*>>()
    connect()
}

/** What opening a profile that signed in before does: read its session back, then connect. */
internal suspend fun KoinApplication.comeBack() {
    koin.get<AuthSession>().initializeAuthState()
    connect()
}

internal suspend fun KoinApplication.connect() {
    koin.get<SyncRepository>().connectRealtime()
    withTimeout(15.seconds) {
        koin.get<SyncEngineState>().observe().first { it.connection is ConnectionState.Connected }
    }
}

internal suspend fun KoinApplication.makeShelf(name: String) {
    koin
        .get<ShelfRepository>()
        .createShelf(name, null, true)
        .shouldBeInstanceOf<AppResult.Success<*>>()
}

internal suspend fun KoinApplication.shelves(): List<String> =
    koin
        .get<ListenUpDatabase>()
        .shelfDao()
        .observeMyShelvesWithBookCount()
        .first()
        .map { it.shelf.name }

internal suspend fun KoinApplication.awaitShelf(name: String) {
    val shelves = koin.get<ListenUpDatabase>().shelfDao().observeMyShelvesWithBookCount()
    withTimeout(15.seconds) { shelves.first { found -> found.any { it.shelf.name == name } } }
}

/** An edit that needs no server: it is queued, and sent when there is one. */
internal suspend fun KoinApplication.changeTagline(tagline: String) {
    koin
        .get<ProfileEditRepository>()
        .updateProfile(firstName = null, lastName = null, tagline = tagline, password = null)
        .shouldBeInstanceOf<AppResult.Success<*>>()
}

/** Leaves every edit in the outbox as [times] server errors would, the last of them a moment ago. */
internal suspend fun KoinApplication.editsFailed(times: Int) {
    val edits = koin.get<ListenUpDatabase>().pendingOperationV2Dao()
    val now = Clock.System.now().toEpochMilliseconds()
    edits.nextDispatchable().forEach { edits.update(it.copy(failureCount = times, lastAttemptAt = now)) }
}

internal suspend fun KoinApplication.tagline(): String? = koin.get<UserRepository>().getCurrentUser()?.tagline

/** Waits for the signed-in person's own public profile, which only the server sends, to say [expected]. */
internal suspend fun KoinApplication.awaitSyncedTagline(expected: String) {
    val me = checkNotNull(koin.get<UserRepository>().getCurrentUser()).id.value
    val profile = koin.get<ListenUpDatabase>().publicProfileDao().observeById(me)
    withTimeout(15.seconds) { profile.first { it?.tagline == expected } }
}
