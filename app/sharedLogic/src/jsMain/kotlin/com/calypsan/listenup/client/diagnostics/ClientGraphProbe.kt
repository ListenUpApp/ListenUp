package com.calypsan.listenup.client.diagnostics

import androidx.room3.Room
import androidx.sqlite.driver.web.WebWorkerSQLiteDriver
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.buildConfigured
import com.calypsan.listenup.client.data.repository.BookIngestPort
import com.calypsan.listenup.client.data.push.PushRegistrar
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.di.jsSharedModules
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailViewModel
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.KoinApplication
import org.koin.core.module.Module
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.w3c.dom.Worker
import kotlin.time.Duration.Companion.seconds

/**
 * What a client-graph self-check observed. Plain values, same reasoning as [BrowserStoreProbe]:
 * the Koin graph and the Room layer stay `internal` to this module, and the result crosses to a
 * browser test or a diagnostics surface without exposing either.
 */
data class ClientGraphProbe(
    /** The full shared Koin graph started and `BookRepository` resolved through it. */
    val repositoryResolved: Boolean,
    /** Title read back through the public repository for the probe book, or null. */
    val ingestedTitle: String?,
)

/**
 * Boots the real shared Koin graph — the same module list every native client starts — inside an
 * isolated `koinApplication`, resolves the real `BookRepository`, ingests a probe book through
 * the internal sync-side port, and reads it back through the public repository surface.
 *
 * [dbName] overrides the production database name so OPFS state from other runs cannot leak in;
 * OPFS outlives the page and the test harness reuses the browser profile.
 */
suspend fun probeClientGraph(
    worker: Worker,
    dbName: String,
): ClientGraphProbe {
    val app = browserGraph(worker, dbName)

    return try {
        val repository = app.koin.get<BookRepository>()
        if (repository.ingestProbeBook() is AppResult.Failure) {
            return ClientGraphProbe(repositoryResolved = true, ingestedTitle = null)
        }
        ClientGraphProbe(
            repositoryResolved = true,
            ingestedTitle = repository.getBookListItem(PROBE_BOOK_ID)?.title,
        )
    } finally {
        app.endAndClose()
    }
}

/**
 * What a presentation-layer self-check observed. Same reasoning as [ClientGraphProbe]: the Koin
 * graph stays `internal`, and a browser test reads plain values out of it.
 */
data class BookDetailPresentationProbe(
    /** The real [BookDetailViewModel] resolved through the browser graph. */
    val viewModelResolved: Boolean,
    /** Title observed on the ViewModel's `Ready` state, or null if it never got there. */
    val readyTitle: String?,
)

/**
 * Drives the **real** shared [BookDetailViewModel] in a browser: boots the graph, ingests a probe
 * book, resolves the ViewModel through its full twelve-dependency constructor, calls `loadBook`,
 * and waits for the state machine to reach `Ready`.
 *
 * This is the presentation-layer counterpart to [probeClientGraph], and it exists because two
 * things are unproven on this platform until something runs them: whether every one of that
 * ViewModel's dependencies resolves under the browser bindings, and whether `viewModelScope` —
 * `Dispatchers.Main.immediate`, which each of its `stateIn` flows touches at construction — is
 * usable on Kotlin/JS at all.
 *
 * Waits rather than hangs: a state machine that never reaches `Ready` reports a null title, so a
 * failure reads as a failed assertion instead of a truncated suite.
 */
suspend fun probeBookDetailPresentation(
    worker: Worker,
    dbName: String,
): BookDetailPresentationProbe {
    val app = browserGraph(worker, dbName)

    return try {
        val ingested = app.koin.get<BookRepository>().ingestProbeBook()
        check(ingested is AppResult.Success) { "The probe book could not be written: $ingested" }

        val viewModel = app.koin.get<BookDetailViewModel>()
        viewModel.loadBook(PROBE_BOOK_ID)
        val ready =
            withTimeoutOrNull(READY_TIMEOUT) {
                viewModel.state.filterIsInstance<BookDetailUiState.Ready>().first()
            }

        BookDetailPresentationProbe(
            viewModelResolved = true,
            readyTitle = ready?.book?.title,
        )
    } finally {
        app.endAndClose()
    }
}

/**
 * What a device-identity self-check observed. Same reasoning as [ClientGraphProbe]: the Koin
 * graph stays `internal` to this module, and a browser test reads plain values out of it.
 */
data class DeviceInfoProbe(
    /** The real [DeviceInfoProvider] resolved through the browser graph. */
    val providerResolved: Boolean,
    /** [DeviceInfo.deviceType] from the resolved provider. */
    val deviceType: String?,
    /** [DeviceInfo.platform] from the resolved provider. */
    val platform: String?,
    /** [DeviceInfo.platformVersion] from the resolved provider. */
    val platformVersion: String?,
    /** [DeviceInfo.clientName] from the resolved provider. */
    val clientName: String?,
    /** [DeviceInfo.clientVersion] from the resolved provider. */
    val clientVersion: String?,
    /** [DeviceInfo.deviceName] from the resolved provider — the browser in words. */
    val deviceName: String?,
)

/**
 * Boots the real shared Koin graph and resolves [DeviceInfoProvider] through it — the binding
 * `LoginUseCase`, `SetupUseCase`, `RegisterUseCase`, `InviteRepositoryImpl`, and
 * `ListeningEventRecorder` all depend on, and which the browser graph once had no binding for at
 * all (a `NoDefinitionFoundException` that white-screened sign-in, setup, and registration alike).
 *
 * Calling `.current()` proves two things at once: the binding resolves, and the [DeviceInfo] it
 * builds respects [DeviceInfo]'s own length invariant — construction throws otherwise, so a
 * regression here fails loudly rather than shipping a device row the server rejects.
 */
fun probeDeviceInfo(
    worker: Worker,
    dbName: String,
): DeviceInfoProbe {
    val app = browserGraph(worker, dbName)

    return try {
        val info = app.koin.get<DeviceInfoProvider>().current()
        DeviceInfoProbe(
            providerResolved = true,
            deviceType = info.deviceType,
            platform = info.platform,
            platformVersion = info.platformVersion,
            clientName = info.clientName,
            clientVersion = info.clientVersion,
            deviceName = info.deviceName,
        )
    } finally {
        app.endAndClose()
    }
}

/**
 * Which of the browser graph's runtime entry points could not be constructed, and why.
 *
 * A map rather than a boolean so a failure names itself: the whole point is that these breakages
 * are invisible until someone exercises the exact path, so the report has to say which one.
 */
data class RuntimeEntryPointProbe(
    /** Entry-point name → the construction failure's message. Empty means the graph is whole. */
    val failures: Map<String, String>,
)

/**
 * Resolves everything the browser resolves *after* startup, and reports what cannot be built.
 *
 * ⛔ **This exists because "the graph starts" is not the same as "the graph works."** Koin builds
 * `single`s lazily, so a binding with a missing dependency is silent until the first caller asks
 * for it — and the callers here are all inside `catch`-and-continue paths, which turns a wiring
 * hole into a log line nobody reads. Three have landed this way already: `DeviceInfoProvider` had
 * no JS binding at all and white-screened sign-in, `PlaybackManager` was never bound, and
 * `PushPlatform` took down the server-info refetch on both web and desktop.
 *
 * Koin's own `module.verify()` is JVM-only (it uses `kotlin.reflect`), so there is no
 * whole-graph gate available on Kotlin/JS. This is the honest substitute: an explicit list, in one
 * place, of what the running app asks the graph for once it is past boot. **Add to it whenever
 * something new is resolved lazily at runtime** — that is cheaper than the next silent hole.
 */
fun probeRuntimeEntryPoints(
    worker: Worker,
    dbName: String,
): RuntimeEntryPointProbe {
    val app = browserGraph(worker, dbName)
    val failures = mutableMapOf<String, String>()

    fun check(
        name: String,
        resolve: () -> Any?,
    ) {
        try {
            val _ = resolve()
        } catch (e: Exception) {
            failures[name] = e.message ?: e.toString()
        }
    }

    return try {
        // Resolved by ClientSyncModule's `refetchServerInfo`, inside runRefetchSafely's catch.
        check("PushRegistrar") { app.koin.get<PushRegistrar>() }
        // Resolved by Main.kt after the auth state turns Authenticated.
        check("SyncRepository") { app.koin.get<SyncRepository>() }
        check("AuthSession") { app.koin.get<AuthSession>() }
        check("ServerConfig") { app.koin.get<ServerConfig>() }
        // Resolved by the sync module's other refresh strategies, same swallowing catch.
        check("InstanceRepository") { app.koin.get<InstanceRepository>() }
        check("UserPreferencesRepository") { app.koin.get<UserPreferencesRepository>() }
        RuntimeEntryPointProbe(failures)
    } finally {
        app.endAndClose()
    }
}

/**
 * The shared Koin graph as a browser boots it, in an isolated application so probes cannot
 * collide with each other or with a running page.
 *
 * Every probe in this package boots through here — one boot path, so a change to how a browser
 * assembles the graph lands in one place rather than in each probe's own copy.
 *
 * [dbName] overrides the production database name so OPFS state from other runs cannot leak in;
 * OPFS outlives the page and the test harness reuses the browser profile.
 */
internal fun browserGraph(
    worker: Worker,
    dbName: String,
    overrides: List<Module> = [],
) = koinApplication {
    allowOverride(true)
    modules(
        jsSharedModules() +
            module {
                single<Worker> { worker }
                single<ListenUpDatabase> {
                    Room
                        .databaseBuilder<ListenUpDatabase>(name = dbName)
                        .buildConfigured(WebWorkerSQLiteDriver(get()))
                }
            } + overrides,
    )
}

/** Ends what runs in this graph, then closes it. Closing alone leaves it running, on a graph that is gone. */
internal fun KoinApplication.endAndClose() {
    koin.getAll<CoroutineScope>().forEach { it.cancel() }
    close()
}

/** Writes the probe book through the sync-side ingest port, the way a sync would. */
private suspend fun BookRepository.ingestProbeBook(): AppResult<*> =
    (this as BookIngestPort).upsertWithAudioFiles(
        book =
            BookEntity(
                id = BookId(PROBE_BOOK_ID),
                libraryId = LibraryId(PROBE_LIBRARY_ID),
                folderId = FolderId(PROBE_FOLDER_ID),
                title = PROBE_TITLE,
                totalDuration = 0L,
                createdAt = Timestamp(0L),
                updatedAt = Timestamp(0L),
            ),
        audioFiles = [],
    )

private val READY_TIMEOUT = 10.seconds

private const val PROBE_BOOK_ID = "client-graph-probe"
private const val PROBE_LIBRARY_ID = "client-graph-probe-library"
private const val PROBE_FOLDER_ID = "client-graph-probe-folder"
private const val PROBE_TITLE = "Foundation"
