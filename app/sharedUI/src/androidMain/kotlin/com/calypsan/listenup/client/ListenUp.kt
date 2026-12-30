package com.calypsan.listenup.client

import com.calypsan.listenup.client.device.DeviceContextProvider
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ProfilingManager
import android.os.ProfilingResult
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.calypsan.listenup.api.dto.auth.DEVICE_FIELD_MAX
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.push.PushPlatform
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.appfunctions.AssistantAccess
import com.calypsan.listenup.client.appfunctions.assistantFunctionSwitchOrNull
import com.calypsan.listenup.client.appfunctions.assistantFunctionsModule
import com.calypsan.listenup.client.automotive.BrowseTreeProvider
import com.calypsan.listenup.client.automotive.CoverFetcher
import com.calypsan.listenup.client.automotive.CoverFileLocator
import com.calypsan.listenup.client.core.logging.LogSinkRegistry
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.data.profile.AndroidProfiles
import com.calypsan.listenup.client.data.push.PushRegistrar
import com.calypsan.listenup.client.data.push.PushTokenProvider
import com.calypsan.listenup.client.data.remote.warmUpApiClient
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.di.androidDownloadModule
import com.calypsan.listenup.client.di.androidPlaybackModule
import com.calypsan.listenup.client.di.androidPlaybackPresentationModule
import com.calypsan.listenup.client.di.openProfileGraph
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AdminRepository
import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.client.download.AndroidDownloadNotifications
import com.calypsan.listenup.client.download.DownloadManager
import com.calypsan.listenup.client.download.DownloadNotificationControls
import com.calypsan.listenup.client.download.DownloadNotifications
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.download.ListenUpWorkerFactory
import com.calypsan.listenup.client.features.bookdetail.AndroidBookDetailPlatformActions
import com.calypsan.listenup.client.features.bookdetail.BookDetailPlatformActions
import com.calypsan.listenup.client.features.settings.AndroidSettingsPlatformActions
import com.calypsan.listenup.client.features.settings.SettingsPlatformActions
import com.calypsan.listenup.client.handoff.ViewedBookTracker
import com.calypsan.listenup.client.localization.SystemStringsHolder
import com.calypsan.listenup.client.logging.ListenUpAndroidLogProvider
import com.calypsan.listenup.client.logging.installCrashLogging
import com.calypsan.listenup.client.notifications.NotificationChannels
import com.calypsan.listenup.client.playback.AndroidAudioTokenProvider
import com.calypsan.listenup.client.playback.AndroidPlaybackController
import com.calypsan.listenup.client.playback.AudioTokenProvider
import com.calypsan.listenup.client.playback.AudioTokenRecovery
import com.calypsan.listenup.client.playback.ContextUriPermissionGranter
import com.calypsan.listenup.client.playback.MediaControllerHolder
import com.calypsan.listenup.client.playback.OutputRoute
import com.calypsan.listenup.client.playback.PlaybackController
import com.calypsan.listenup.client.playback.PlaybackErrorHandler
import com.calypsan.listenup.client.playback.PlaybackManager
import com.calypsan.listenup.client.playback.PlaybackRefusalNotifier
import com.calypsan.listenup.client.playback.PlaybackStateWriter
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.playback.SkipIntervalsHolder
import com.calypsan.listenup.client.playback.SleepTimerControls
import com.calypsan.listenup.client.playback.SleepTimerNotifier
import com.calypsan.listenup.client.playback.UriPermissionGranter
import com.calypsan.listenup.client.playback.asControllerHolder
import com.calypsan.listenup.client.playback.cast.CastOutputRoute
import com.calypsan.listenup.client.playback.cast.CastPreparer
import com.calypsan.listenup.client.playback.cast.initializeCast
import com.calypsan.listenup.client.presentation.player.ChapterNaming
import com.calypsan.listenup.client.presentation.player.PlayerSheetState
import com.calypsan.listenup.client.profile.ListenUpProfileScreens
import com.calypsan.listenup.client.push.FcmRegistrationHandoff
import com.calypsan.listenup.client.push.FcmTokenProvider
import com.calypsan.listenup.client.push.PushNotificationRenderer
import com.calypsan.listenup.client.shortcuts.ListenUpShortcutManager
import com.calypsan.listenup.client.sync.AndroidBackgroundSyncScheduler
import com.calypsan.listenup.client.sync.BackgroundSyncScheduler
import com.calypsan.listenup.client.widget.WakeClock
import com.calypsan.listenup.client.widget.WidgetFeed
import com.calypsan.listenup.client.widget.offerWidgetPreview
import com.calypsan.listenup.client.widget.WidgetSource
import com.calypsan.listenup.client.widget.clearWidgets
import com.calypsan.listenup.client.widget.widgetSource
import com.calypsan.listenup.client.widget.widgetModule
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.ImageLoaderFactory
import com.calypsan.listenup.core.appCoroutineExceptionHandler
import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.context.startKoin
import org.koin.core.logger.Level
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose

private val logger = KotlinLogging.logger {}

/** Maximum number of historical exit records to inspect for memory-related causes. */
private const val HISTORICAL_EXIT_LIMIT = 5

/** Maps [ApplicationExitInfo.REASON_*] codes to human-readable names for log output. */
@RequiresApi(Build.VERSION_CODES.R)
private val exitReasonNames: Map<Int, String> =
    mapOf(
        ApplicationExitInfo.REASON_UNKNOWN to "UNKNOWN",
        ApplicationExitInfo.REASON_EXIT_SELF to "EXIT_SELF",
        ApplicationExitInfo.REASON_SIGNALED to "SIGNALED",
        ApplicationExitInfo.REASON_LOW_MEMORY to "LOW_MEMORY",
        ApplicationExitInfo.REASON_CRASH to "CRASH",
        ApplicationExitInfo.REASON_CRASH_NATIVE to "CRASH_NATIVE",
        ApplicationExitInfo.REASON_ANR to "ANR",
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE to "INITIALIZATION_FAILURE",
        ApplicationExitInfo.REASON_PERMISSION_CHANGE to "PERMISSION_CHANGE",
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "EXCESSIVE_RESOURCE_USAGE",
        ApplicationExitInfo.REASON_USER_REQUESTED to "USER_REQUESTED",
        ApplicationExitInfo.REASON_USER_STOPPED to "USER_STOPPED",
        ApplicationExitInfo.REASON_DEPENDENCY_DIED to "DEPENDENCY_DIED",
        ApplicationExitInfo.REASON_OTHER to "OTHER",
        ApplicationExitInfo.REASON_FREEZER to "FREEZER",
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE to "PACKAGE_STATE_CHANGE",
        ApplicationExitInfo.REASON_PACKAGE_UPDATED to "PACKAGE_UPDATED",
    )

/** Returns a readable name for [code] in the form `NAME(int)`, e.g. `LOW_MEMORY(3)`. */
@RequiresApi(Build.VERSION_CODES.R)
private fun exitReasonName(code: Int): String = "${exitReasonNames[code] ?: "UNKNOWN"}($code)"

/**
 * Runs each named resolver and throws [IllegalStateException] on the first failure.
 *
 * Extracted as an internal top-level function so it can be called from tests
 * without a real Koin graph.  The [ListenUp] class calls this off the main thread
 * (see [ListenUp.verifyCriticalKoinBindings]) to avoid blocking the first frame.
 */
internal fun checkCriticalKoinBindings(resolvers: List<Pair<String, () -> Unit>>) {
    resolvers.forEach { [name, resolver] ->
        try {
            resolver()
        } catch (e: Exception) {
            throw IllegalStateException(
                "Koin verification failed for $name. Check your module configuration.\n" +
                    "Error: ${e.message ?: "unknown error"}",
                e,
            )
        }
    }
}

/**
 * Android-specific dependencies module.
 * Contains ViewModels and other Android-specific components.
 */
val androidModule =
    module {
        // Background sync scheduler
        single<BackgroundSyncScheduler> { AndroidBackgroundSyncScheduler(androidContext()) }

        // Push: this build's platform fact + the real FCM token hook. Both are
        // platform-specific facts that don't belong in commonMain's pushClientModule —
        // see that module's KDoc for the full external-dependency contract.
        single<PushPlatform> { PushPlatform.ANDROID }
        single { FcmRegistrationHandoff() }
        single<PushTokenProvider> { FcmTokenProvider(get()) }

        // Receive-path renderer: enrichment lookups are best-effort local-first reads
        // (Room-backed repositories) resolved once at DI time, invoked per notification.
        single {
            val bookRepository = get<BookRepository>()
            val userProfileRepository = get<UserProfileRepository>()
            val adminRepository = get<AdminRepository>()
            PushNotificationRenderer(
                context = androidContext(),
                bookTitleLookup = { id -> bookRepository.getBookListItem(id)?.title },
                inviterNameLookup = { id -> userProfileRepository.getById(id)?.displayName },
                // Reads the synced admin roster (Room first) — the recipient is an admin, so the
                // pending user is already mirrored locally and the name never crosses the relay.
                pendingUserNameLookup = { id ->
                    (adminRepository.getUser(id) as? AppResult.Success)?.run { data.displayName }
                },
            )
        }

        // App shortcuts manager - handles dynamic shortcuts for recent books
        single {
            ListenUpShortcutManager(
                context = androidContext(),
                homeRepository = get(),
                recentBooks = get(),
                scope = get(),
                isLibraryOpen = { openProfileGraph() != null },
            )
        }

        // Settings platform side-effects (share the on-device log files)
        single<SettingsPlatformActions> { AndroidSettingsPlatformActions(context = androidContext()) }
    }

/**
 * Playback module for audio streaming.
 * Contains Media3 integration and playback state management.
 */
val playbackModule =
    module {
        // Device ID for listening events (stable across app reinstalls on Android 8+)
        single(qualifier = named("deviceId")) {
            val context: Context = get()
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                ?: "unknown-device"
        }

        // Platform capability flag: Android supports download and playback.
        single(qualifier = named("playbackAvailable")) { true }

        // Application-scoped coroutine for progress tracking. It keeps its own IO dispatcher (playback
        // and progress run their work on it directly), but carries the shared scopes' handler: an
        // uncaught failure in a fire-and-forget launch is logged, not left to crash the process.
        single(createdAtStart = false) {
            CoroutineScope(SupervisorJob() + IODispatcher + appCoroutineExceptionHandler)
        }

        // Audio token provider — the shared core (bound in androidPlaybackModule) wrapped by the
        // Android-specific OkHttp-interceptor adapter. Both are singletons so the PlaybackService
        // and the AudioTokenProvider consumers share the same cached token.
        single { AndroidAudioTokenProvider(core = get()) }
        single<AudioTokenProvider> { get<AndroidAudioTokenProvider>() }
        single<AudioTokenRecovery> { get<AndroidAudioTokenProvider>() }

        // Progress tracker for position persistence and playback-session tracking
        single {
            ProgressTracker(
                downloadRepository = get(),
                positionRepository = get(),
                scope = get(),
                errorBus = get(),
            )
        }

        // Structured device identity — shared source for auth login + listening history.
        single<DeviceInfoProvider> {
            val clientVersion = get<String>(named("clientVersion"))
            // Detected once by DeviceContextProvider (UiModeManager + smallest-width) and bound in
            // sharedLogic's platformDeviceModule. Reporting a hard-coded phone type drew a phone
            // glyph next to the user's tablet and their car in the Devices screen.
            val deviceType = get<DeviceContext>().type.wireName
            // The user's chosen device name, matching iOS's UIDevice.name. Null-safe: deviceModel
            // below is what a device with no name of its own is called.
            val context: Context = get()
            val userDeviceName =
                Settings.Global
                    .getString(context.contentResolver, Settings.Global.DEVICE_NAME)
                    ?.takeIf { name -> name.isNotBlank() }
                    ?.take(DEVICE_FIELD_MAX)
            DeviceInfoProvider {
                DeviceInfo(
                    deviceType = deviceType,
                    platform = "Android",
                    platformVersion = android.os.Build.VERSION.RELEASE,
                    clientName = "ListenUp Android",
                    clientVersion = clientVersion,
                    deviceName = userDeviceName,
                    deviceModel = android.os.Build.MODEL,
                )
            }
        }

        // Playback error handler (holds only the AudioTokenRecovery seam of the Android provider)
        single {
            PlaybackErrorHandler(
                progressTracker = get(),
                tokenProvider = get<AndroidAudioTokenProvider>(),
            )
        }

        // Bind the PlaybackStateWriter write-seam to the same PlaybackManager
        // singleton. MediaControllerHolder depends on PlaybackStateWriter (not the
        // full PlaybackManager), and Koin resolves by the requested type — without
        // this delegate the write-seam is unbound and MediaControllerHolder fails.
        single<PlaybackStateWriter> { get<PlaybackManager>() }

        // Where audio goes when it leaves the phone: the Cast device's name for the player (spec §4.7).
        // The shared sleep timer lives in sharedLogic's playerModule.
        single<OutputRoute> { CastOutputRoute(androidContext()) } onClose { (it as? CastOutputRoute)?.detach() }

        // Cover art seams for CoverContentProvider. The provider is instantiated by Android
        // before Koin starts, so it resolves these lazily on first use — never in onCreate.
        single {
            CoverFileLocator { bookId -> File(get<ImageStorage>().getCoverPath(BookId(bookId))) }
        }
        single {
            CoverFetcher { bookId -> get<ImageRepository>().downloadBookCover(bookId) }
        }
        single<UriPermissionGranter> { ContextUriPermissionGranter(context = get()) }

        // The system-surface string snapshot (#1246). One instance, so `PlaybackService`'s
        // single refresh reaches the Koin-built browse tree and its own collaborators alike.
        single { SystemStringsHolder() }

        // One instance for the playback service and the widget: when a book plays, the service takes back a notice the
        // widget is still finding words for.
        single { PlaybackRefusalNotifier(androidContext()) }

        // The sleep notification (spec §5.7): application-scoped, so a running timer stays in the shade after the
        // playback service's idle stop. Eager, so it follows the shared timer from launch.
        single<SleepTimerControls> {
            val session = get<PlayerSession>()
            object : SleepTimerControls {
                override fun extendSleepTimer(minutes: Int) = session.extendSleepTimer(minutes)

                override fun cancelSleepTimer() = session.cancelSleepTimer()
            }
        }
        single(createdAtStart = true) {
            val session = get<PlayerSession>()
            SleepTimerNotifier(
                context = get(),
                sleepTimer = session.sleepTimerState,
                chapter =
                    session.currentChapter.map { chapter ->
                        chapter?.let { info ->
                            ChapterNaming.of(info.title, number = info.number, isWholeBook = false)
                        }
                    },
                strings = get(),
                scope = get(),
            ).apply { start() }
        }

        // The user's configured skip intervals (#1300). One instance, so the ExoPlayer wrapper,
        // the session callback and the notification all move by the same number.
        single { SkipIntervalsHolder(preferences = get()) }

        // Browse tree provider for Android Auto
        single {
            BrowseTreeProvider(
                homeRepository = get(),
                bookRepository = get(),
                seriesRepository = get(),
                contributorRepository = get(),
                downloadRepository = get(),
                inboxRepository = get(),
                packageName = get<Context>().packageName,
                strings = get(),
            )
        }

        // Shared MediaController holder - single connection for all ViewModels
        // Eliminates duplicate controller connections and state drift
        single {
            MediaControllerHolder(
                context = get(),
                playbackManager = get(),
            )
        }

        // PlaybackController seam backed by the shared MediaControllerHolder
        single<PlaybackController> {
            AndroidPlaybackController(
                holder = get<MediaControllerHolder>().asControllerHolder(),
                packageName = get<Context>().packageName,
            )
        }

        // Cast preparer — re-fetches signed network URLs when handing off to a Chromecast.
        single { CastPreparer(prepareRepository = get(), serverConfig = get()) }
    }

/**
 * UI-facing download wiring. The DB-touching bindings (`DownloadFileManager`,
 * `DownloadManager`, `AndroidDownloadEnqueuer`) live in `:app:sharedLogic`'s
 * [androidDownloadModule] so they can construct against the `internal` Room DAOs;
 * this module keeps only the `:app:sharedUI`-coupled platform-actions binding.
 */
val downloadModule =
    module {
        // Which book is on screen, for Android's Continue On. Registered here rather than in
        // `:app:sharedLogic`'s AppCoreModule because commonMain there is exported to iOS, and this
        // is Android-only plumbing — see the export-surface note on BookDetailPlatformActions.
        single { ViewedBookTracker() }

        // The download notification: its channel, words and actions live here; the book runs only say what to show.
        single<DownloadNotifications> {
            AndroidDownloadNotifications(context = androidContext(), scope = get(qualifier = named("appScope")))
        }
        // What the download notification's Pause and Cancel do.
        single<DownloadNotificationControls> {
            val downloadManager = get<DownloadManager>()
            object : DownloadNotificationControls {
                override suspend fun pause(bookId: BookId) =
                    downloadManager.pauseDownload(bookId, fromNotification = true)

                override suspend fun cancel(bookId: BookId) = downloadManager.cancelDownload(bookId)
            }
        }

        // Platform actions for BookDetailScreen (download + playback integration)
        single<BookDetailPlatformActions> {
            AndroidBookDetailPlatformActions(
                context = androidContext(),
                downloadManager = get(),
                playerSession = get(),
                viewedBookTracker = get(),
            )
        }
    }

/** Everything the Android app is built from: a profile's [sharedModules], and what only Android supplies. */
internal fun androidAppModules(sharedModules: List<Module>): List<Module> =
    sharedModules + androidModule + playbackModule + androidPlaybackModule +
        androidPlaybackPresentationModule() + androidDownloadModule + downloadModule +
        assistantFunctionsModule + widgetModule

/**
 * ListenUp Application class.
 *
 * Initializes dependency injection, Coil image loading, and other app-wide concerns.
 */
class ListenUp :
    Application(),
    SingletonImageLoader.Factory,
    KoinComponent {
    init {
        // Select the log-tapping SLF4J provider BEFORE anything can trigger SLF4J's lazy
        // binding (Application <init> runs ahead of ContentProvider initializers and
        // onCreate). The tee forwards verbatim to slf4j-android — Logcat output is
        // unchanged — while mirroring each line into the on-device FileLogSink.
        System.setProperty("slf4j.provider", ListenUpAndroidLogProvider::class.java.name)
    }

    /** Lives as long as the process, whichever profile is open. */
    internal val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    internal val profiles by lazy {
        AndroidProfiles(
            context = this,
            startGraph = ::openGraph,
            library = ListenUpProfileScreens(this, ::followLibrary),
            scope = processScope,
            // Whoever switches a TV on may not be who switched it off.
            alwaysAsks = DeviceContextProvider(this).detect().isLeanback,
        )
    }

    override fun onCreate() {
        super.onCreate()

        // Register all notification channels before any service or worker can post a notification.
        // Idempotent — safe to call on every startup.
        NotificationChannels.registerAll(this)

        // Configure Cast before anything can build a RemoteCastPlayer. Media3 1.11 routes that
        // through Cast.ensureInitialized, which falls back to manifest options when nobody has
        // initialized first — a path Media3 documents as unsupported. Loading is asynchronous
        // inside Media3, so this does not sit on the startup path.
        initializeCast(this)

        // WorkManager must be initialized BEFORE startKoin, not after.
        //
        // The default WorkManagerInitializer is removed from the manifest so we can supply a
        // custom worker factory, which makes this call the only thing that initializes WorkManager
        // — and startKoin eagerly creates every `createdAtStart = true` single. Those reach
        // WorkManager.getInstance() transitively (DownloadConstraintObserver → DownloadManager;
        // PlaybackControllerActivator used to, via DownloadRepository → DownloadEnqueuer, when it
        // was eager), so initializing afterwards crashed the app on launch with "WorkManager is
        // not initialized properly".
        //
        // The factory asks for its own dependencies each time it constructs a Worker, so nothing is
        // resolved here, and a Worker always gets the open profile's.
        val workerFactory =
            ListenUpWorkerFactory(
                bookTransfers = { openProfileGraph()?.get() },
                adminRepository = { openProfileGraph()?.get() },
            )

        val workManagerConfig =
            Configuration
                .Builder()
                .setWorkerFactory(workerFactory)
                .build()

        WorkManager.initialize(this, workManagerConfig)

        profiles.start()
        // The system may have closed the app with someone's book still on the home screen.
        if (openProfileGraph() == null) processScope.launch { clearWidgets(this@ListenUp) }

        // From here an uncaught exception is written to the log file, flushed, and only then handed
        // to the handler that was already installed — so a crash leaves a shareable trace.
        installCrashLogging()

        // Register ProfilingManager callback to surface system-driven OOM/anomaly results.
        // Android 17+ (API 37) only — no-op on earlier releases.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            registerProfilingTriggers()
        }

        // Log memory-related historical exit reasons so operators can diagnose OOM crashes
        // from logs alone, without requiring ADB or on-device tooling.
        logHistoricalMemoryExits()

        resumeDownloadsAtEachForeground()
    }

    /**
     * Starts Koin for one profile. Runs once in most processes, and again after each switch, so nothing here may assume
     * it is the first: what belongs to the process is in [onCreate].
     *
     * The profile may be that of someone still signing in, so nothing here may reach outside the sign-in screens: what
     * runs for a library (sync, push, the widget, shortcuts, assistants) is in [followLibrary].
     */
    private fun openGraph(sharedModules: List<Module>) {
        startKoin {
            // INFO, not DEBUG: Koin's DEBUG level logs every dependency resolution, which floods
            // logcat during sync (e.g. per-event SyncCursorStore lookups across a 1000-book scan).
            androidLogger(Level.INFO)

            // Provide Android Context to Koin
            androidContext(this@ListenUp)

            // Load all shared and Android-specific modules
            modules(androidAppModules(sharedModules))
        }

        // Attach the rotating file sink to the logging tap. From here on, every log line
        // (plus the pre-attach buffer covering startup) is persisted under files/logs/.
        LogSinkRegistry.attach(get())

        // Verify critical Koin bindings off the main thread. This resolves (and so builds) the
        // playback graph — PlaybackManager, ProgressTracker, the PlaybackController and its
        // MediaControllerHolder — on Default, so the first composition finds them cached. It
        // does NOT bind the playback service: resolving the controller never acquires it. That
        // happens in MainActivity after its first frame, or in PlaybackService.onCreate when a
        // session starts the process (see activatePlaybackController). The eager singles that
        // startKoin just built above still ran on the main thread; they are the subscriptions
        // that must exist before anything else can run. Fail-fast is intentional and preserved:
        // any exception is re-thrown on the main thread so the process terminates immediately
        // and visibly — a misconfigured build must never silently continue.
        get<CoroutineScope>().launch {
            runCatching { verifyCriticalKoinBindings() }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                Handler(Looper.getMainLooper()).post { throw failure }
            }
        }

        // Decide who is signed in now, whatever started this process: a car, an assistant, a sync or a
        // push can each start it with no screen, and every one of them needs the answer. The process's
        // one decision, so a car's browse or an assistant's call that asks too joins it.
        get<SignInDecision>().start()
    }

    /** Starts everything that runs for as long as someone's library is open. Its graph ends it. */
    private fun followLibrary() {
        // Everything that needs a live session follows the session: background sync, push
        // registration and the recent-book shortcuts start at each sign-in and stop at each sign-out.
        get<CoroutineScope>().launch {
            SessionWiring(
                authStates = get<AuthSession>().authState,
                onSignedIn = {
                    warmUpApiClient()
                    get<BackgroundSyncScheduler>().schedule()
                    get<PushRegistrar>().syncRegistration()
                    get<ListenUpShortcutManager>().updateShortcuts()
                    get<DownloadService>().resumeIncompleteDownloads()
                },
                onSignedOut = {
                    get<BackgroundSyncScheduler>().cancel()
                    get<ListenUpShortcutManager>().clearShortcuts()
                    // The next account's first Now Playing must not open already expanded.
                    get<PlayerSheetState>().collapse()
                },
            ).run()
        }

        // The assistant functions are on only while the listener who let assistants in (Settings › Account) is the one
        // signed in, and off otherwise; nothing changes on a device that can't host them.
        get<CoroutineScope>().launch {
            AssistantAccess(
                switchedOn = get<AssistantAccessPreference>().assistantAccessEnabled,
                functions = assistantFunctionSwitchOrNull(this@ListenUp),
            ).run()
        }

        keepWidgetsCurrent()

        // Recent-book launcher shortcuts follow what the listener last played.
        get<CoroutineScope>().launch { get<ListenUpShortcutManager>().followContinueListening() }
    }

    /** The home-screen widget follows the player and the library for as long as one is placed. */
    private fun keepWidgetsCurrent() {
        val feed = get<WidgetFeed>()
        widgetSource.value = WidgetSource.Listener(feed)
        get<CoroutineScope>().launch { feed.run() }
        val _ = Handler(Looper.getMainLooper()).post { get<WakeClock>().settle() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            get<CoroutineScope>().launch { offerWidgetPreview(this@ListenUp) }
        }
    }

    /**
     * A download job can only be scheduled while ListenUp is on screen (Android 14+). One the process could not
     * schedule when it started in the background (push, sync, playback) is scheduled the next time it is.
     */
    private fun resumeDownloadsAtEachForeground() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                val profile = openProfileGraph()
                if (event == Lifecycle.Event.ON_START &&
                    profile?.run { get<AuthSession>().authState.value } is AuthState.Authenticated
                ) {
                    profile.get<CoroutineScope>().launch {
                        suspendRunCatching { profile.get<DownloadManager>().resumeScheduling() }.onFailure { error ->
                            logger.warn { "download: could not resume scheduling at foreground: ${error.code}" }
                        }
                    }
                }
            },
        )
    }

    /**
     * Create singleton ImageLoader for Coil.
     *
     * Called once by Coil to initialize the app-wide ImageLoader.
     * Configured to load book covers from local file storage.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoaderFactory.create(context = this)

    /**
     * Registers a [ProfilingManager] callback that logs the outcome of every system-driven
     * profiling request (heap dumps, stack samples, system traces) at INFO level.
     *
     * This gives self-hosting operators a passive view into OOM and anomaly events without
     * requiring ADB or on-device tooling. Any registration failure is caught and logged at
     * WARN so that a diagnostics setup problem can never crash app startup.
     *
     * API gate: Android 17+ ([Build.VERSION_CODES.CINNAMON_BUN], API 37).
     */
    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    private fun registerProfilingTriggers() {
        runCatching {
            val profilingManager =
                getSystemService(ProfilingManager::class.java) ?: return@runCatching
            profilingManager.registerForAllProfilingResults(mainExecutor) { result: ProfilingResult ->
                logger.info {
                    "ProfilingManager result: errorCode=${result.errorCode} " +
                        "triggerType=${result.triggerType} " +
                        "tag=${result.tag ?: "none"} " +
                        "resultFilePath=${result.resultFilePath ?: "none"}"
                }
            }
        }.onFailure { t ->
            logger.warn(t) { "ProfilingManager registration failed" }
        }
    }

    /**
     * Reads up to [HISTORICAL_EXIT_LIMIT] historical process exit records and logs any that
     * are memory-related (description contains "memory" or reason is [REASON_LOW_MEMORY]).
     *
     * Operators can correlate these log lines with OOM reports or crash analytics without
     * needing ADB access. Any failure is caught and logged at WARN.
     *
     * API gate: Android 11+ ([Build.VERSION_CODES.R], API 30).
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun logHistoricalMemoryExits() {
        runCatching {
            val activityManager =
                getSystemService(ActivityManager::class.java) ?: return@runCatching
            val records = activityManager.getHistoricalProcessExitReasons(packageName, 0, HISTORICAL_EXIT_LIMIT)
            records.forEach { record ->
                val description = record.description
                val isMemoryRelated =
                    record.reason == ApplicationExitInfo.REASON_LOW_MEMORY ||
                        description?.contains("memory", ignoreCase = true) == true
                if (isMemoryRelated) {
                    logger.info {
                        "Historical exit: reason=${exitReasonName(
                            record.reason,
                        )} description=${description ?: "none"} " +
                            "pss=${record.pss}kB rss=${record.rss}kB"
                    }
                }
            }
        }.onFailure { t ->
            logger.warn(t) { "Failed to read historical exit reasons" }
        }
    }

    /**
     * Verify that all critical Koin singletons can be resolved.
     *
     * This catches DI misconfigurations at startup, before any UI or background workers
     * try to use them.  Delegates to [checkCriticalKoinBindings] which holds the
     * throw logic and is independently testable.
     */
    private fun verifyCriticalKoinBindings() {
        checkCriticalKoinBindings(
            [
                "ServerConfig" to {
                    get<com.calypsan.listenup.client.domain.repository.ServerConfig>()
                },
                "AuthSession" to {
                    get<AuthSession>()
                },
                "SyncRepository" to {
                    get<com.calypsan.listenup.client.domain.repository.SyncRepository>()
                },
                "ProgressTracker" to {
                    get<ProgressTracker>()
                },
                "PlaybackManager" to {
                    get<PlaybackManager>()
                },
                // Resolves MediaControllerHolder → PlaybackStateWriter transitively,
                // so a missing playback write-seam binding fails fast at startup
                // rather than crashing deep in NowPlaying recomposition.
                "PlaybackController" to {
                    get<PlaybackController>()
                },
            ],
        )
    }
}
