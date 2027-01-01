package com.calypsan.listenup.client.di

import androidx.lifecycle.ViewModel
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.domain.repository.LocalNetworkAccess
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.data.repository.AppleLocalNetworkAccess
import com.calypsan.listenup.client.domain.repository.RecentBooks
import com.calypsan.listenup.core.configureLogging
import com.calypsan.listenup.client.core.logging.LogSinkRegistry
import com.calypsan.listenup.client.core.logging.installFileLogTap
import com.calypsan.listenup.client.core.logging.installUnhandledExceptionLogging
import com.calypsan.listenup.api.push.PushPlatform
import com.calypsan.listenup.client.data.discovery.AppleDiscoveryService
import com.calypsan.listenup.client.data.discovery.ServerDiscoveryService
import com.calypsan.listenup.client.data.push.ApnsTokenStore
import com.calypsan.listenup.client.data.push.PushRegistrar
import com.calypsan.listenup.client.data.push.PushTokenProvider
import com.calypsan.listenup.client.presentation.auth.SignOut
import com.calypsan.listenup.client.presentation.connection.ConnectionHealthViewModel
import com.calypsan.listenup.client.presentation.contributordetail.ContributorBooksViewModel
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailViewModel
import com.calypsan.listenup.client.presentation.storage.StorageViewModel
import com.calypsan.listenup.client.presentation.sync.SyncIndicatorViewModel
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.flow.Flow
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.core.parameter.parametersOf
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import com.calypsan.listenup.client.download.AppleDownloadService
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.playback.PlaybackBandwidthCoordinator
import com.calypsan.listenup.client.playback.PlaybackProgressReporter
import com.calypsan.listenup.client.playback.NativePlayerEngine
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.ObserveNowListening
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import com.calypsan.listenup.client.presentation.readingorder.PartSheetViewModel
import com.calypsan.listenup.client.presentation.readingorder.PartStarterViewModel
import com.calypsan.listenup.client.assistant.AssistantIntents
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.DocumentRepository
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.CoverThemeRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.LibraryWallRepository
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.WallBook
import com.calypsan.listenup.client.domain.repository.drawOrEmpty
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.playback.AudioTokenProvider
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.data.repository.DeepLinkManager
import com.calypsan.listenup.client.domain.repository.ServerChoice
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.domain.repository.ServerSupportRefresh
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.admin.ABSImportHubViewModel
import com.calypsan.listenup.client.presentation.admin.AdminBackupViewModel
import com.calypsan.listenup.client.presentation.admin.AdminCollectionDetailViewModel
import com.calypsan.listenup.client.presentation.admin.UserDetailViewModel
import com.calypsan.listenup.client.presentation.admin.UserPermissionsViewModel
import com.calypsan.listenup.client.presentation.admin.AdminCategoriesViewModel
import com.calypsan.listenup.client.presentation.admin.AdminCollectionsViewModel
import com.calypsan.listenup.client.presentation.admin.AdminInboxViewModel
import com.calypsan.listenup.client.presentation.admin.InboxBadgeViewModel
import com.calypsan.listenup.client.presentation.admin.AdminSettingsViewModel
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsViewModel
import com.calypsan.listenup.client.presentation.admin.OrganizeSettingsViewModel
import com.calypsan.listenup.client.presentation.admin.RestoreBackupViewModel
import com.calypsan.listenup.client.presentation.admin.RestoreFromFileViewModel
import com.calypsan.listenup.client.presentation.admin.AdminViewModel
import com.calypsan.listenup.client.presentation.admin.CreateInviteViewModel
import com.calypsan.listenup.client.presentation.admin.imports.ImportFlowViewModel
import com.calypsan.listenup.client.presentation.admin.upload.UploadBooksViewModel
import com.calypsan.listenup.client.presentation.visibility.RestrictedBooksViewModel
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceViewModel
import com.calypsan.listenup.client.presentation.auth.DeviceCodeViewModel
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordViewModel
import com.calypsan.listenup.client.presentation.auth.LoginViewModel
import com.calypsan.listenup.client.presentation.auth.PendingApprovalViewModel
import com.calypsan.listenup.client.presentation.auth.RegisterViewModel
import com.calypsan.listenup.client.presentation.auth.SetupViewModel
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailViewModel
import com.calypsan.listenup.client.presentation.browsefacet.BrowseFacetViewModel
import com.calypsan.listenup.client.presentation.bookdetail.BookReadersViewModel
import com.calypsan.listenup.client.presentation.bookdetail.BookRatingsViewModel
import com.calypsan.listenup.client.presentation.bookedit.BookEditViewModel
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorViewModel
import com.calypsan.listenup.client.presentation.books.BookMultiSelectViewModel
import com.calypsan.listenup.client.presentation.bulkedit.BulkEditViewModel
import com.calypsan.listenup.client.presentation.connect.ServerConnectViewModel
import com.calypsan.listenup.client.presentation.connect.ServerSelectViewModel
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditViewModel
import com.calypsan.listenup.client.presentation.discover.ActivityFeedViewModel
import com.calypsan.listenup.client.presentation.discover.DiscoverViewModel
import com.calypsan.listenup.client.presentation.discover.LeaderboardViewModel
import com.calypsan.listenup.client.presentation.genredestination.GenreDestinationViewModel
import com.calypsan.listenup.client.presentation.history.BookListeningViewModel
import com.calypsan.listenup.client.presentation.history.ListeningHistoryViewModel
import com.calypsan.listenup.client.presentation.home.HomeStatsViewModel
import com.calypsan.listenup.client.presentation.home.HomeViewModel
import com.calypsan.listenup.client.presentation.invite.ClaimInviteViewModel
import com.calypsan.listenup.client.presentation.library.LibraryViewModel
import com.calypsan.listenup.client.presentation.match.BookMatchViewModel
import com.calypsan.listenup.client.presentation.match.MatchReceiptViewModel
import com.calypsan.listenup.client.presentation.match.PersonMatchViewModel
import com.calypsan.listenup.client.presentation.notifications.NotificationBellViewModel
import com.calypsan.listenup.client.presentation.notifications.NotificationPrefsViewModel
import com.calypsan.listenup.client.presentation.notifications.NotificationsViewModel
import com.calypsan.listenup.client.presentation.profile.EditProfileViewModel
import com.calypsan.listenup.client.presentation.profile.UserProfileViewModel
import com.calypsan.listenup.client.presentation.profiles.PinSetupViewModel
import com.calypsan.listenup.client.presentation.search.SearchViewModel
import com.calypsan.listenup.client.presentation.search.SeeAllSearchViewModel
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorViewModel
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailViewModel
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditViewModel
import com.calypsan.listenup.client.presentation.settings.DevicesViewModel
import com.calypsan.listenup.client.presentation.hardcover.BookHardcoverViewModel
import com.calypsan.listenup.client.presentation.hardcover.HardcoverMatchViewModel
import com.calypsan.listenup.client.presentation.hardcover.KeptOffBooksViewModel
import com.calypsan.listenup.client.presentation.settings.HardcoverSettingsViewModel
import com.calypsan.listenup.client.presentation.settings.SettingsViewModel
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchViewModel
import com.calypsan.listenup.client.presentation.setup.LibrarySetupViewModel
import com.calypsan.listenup.client.presentation.shelf.CreateEditShelfViewModel
import com.calypsan.listenup.client.presentation.shelf.MyShelvesViewModel
import com.calypsan.listenup.client.presentation.shelf.ShelfDetailViewModel
import com.calypsan.listenup.client.presentation.startup.AppStartupViewModel

/**
 * iOS-specific Koin initialization.
 *
 * Starts Koin with shared modules plus any iOS-specific modules.
 * Also tees kotlin-logging's OSLog output into the on-device log file and attaches that file.
 * Should be called from the iOS app's initialization code (typically in App struct).
 *
 * @param additionalModules iOS-specific modules to include
 */
internal actual fun initializeKoin(additionalModules: List<Module>) {
    // Tee kotlin-logging into the log file before anything obtains a logger — a logger created
    // earlier writes to OSLog only. Then make an uncaught exception leave its trace there too.
    installFileLogTap()
    installUnhandledExceptionLogging()
    configureLogging()

    IosProfiles.start(additionalModules)
}

/** Starts Koin with [home]'s graph: at launch if one library opens by itself, and for each profile opened after it. */
internal fun startProfileGraph(
    home: ProfileHome,
    additionalModules: List<Module> = [],
) {
    startKoin {
        modules(iosModules(home) + additionalModules)
    }

    // Attach the rotating file sink: from here every line (plus the startup buffer) is persisted
    // under Documents/logs, which Settings → Share logs hands over.
    LogSinkRegistry.attach(KoinPlatform.getKoin().get())
}

/** The iOS app's whole graph: the shared modules plus the iOS platform's own. `IosKoinGraphTest` resolves against it. */
internal fun iosModules(home: ProfileHome): List<Module> =
    sharedModules(home) + iosPlaybackModule + iosPushModule + coverThemeModule + assistantIntentsModule

/**
 * iOS push bindings — the mirror of the Android platform module's pair: this build IS the iOS
 * platform, and its token provider is the APNs token store the AppDelegate callback fills
 * through [KoinHelper.onPushTokenReceived].
 */
internal val iosPushModule: Module =
    module {
        single<PushPlatform> { PushPlatform.IOS }
        single { ApnsTokenStore() } bind PushTokenProvider::class
    }

/** Cover colours (Book Detail spec §2.3): the shared rule on iOS, always neutral on Apple TV. */
internal expect val coverThemeModule: Module

/**
 * iOS-specific discovery module.
 * Provides Bonjour-based mDNS discovery using NSNetServiceBrowser, and the TN3179 probe the
 * connect screens use to tell a Local Network privacy denial from a dead server.
 */
internal actual val platformDiscoveryModule: Module =
    module {
        single { AppleDiscoveryService() } bind ServerDiscoveryService::class
        single { AppleLocalNetworkAccess() } bind LocalNetworkAccess::class
    }

/**
 * Non-inline DI resolution by [KClass]. Its signature carries no Koin type (only `KClass` and
 * `Any`), and because it is **not** `inline`, the Koin call in its body is not copied into callers'
 * bodies. That keeps `org.koin.core.Koin` out of the Swift-exported closure of [KoinHelper] — a
 * reified `inline` resolver (the old `by inject()`) would inline `KoinPlatform.getKoin()` into every
 * exported accessor and re-leak the DI framework into the Swift Export bridge.
 */
private fun resolveDependency(type: kotlin.reflect.KClass<*>): Any =
    KoinPlatform.getKoin().get<Any>(type, null, null).also(::remember)

/**
 * Parameterized [resolveDependency]. Same non-inline rationale: the `parametersOf` closure stays in
 * this private helper's body, never inlined onto an exported accessor.
 */
private fun resolveDependencyWithParams(
    type: kotlin.reflect.KClass<*>,
    params: List<Any?>,
): Any = KoinPlatform.getKoin().get<Any>(type, null) { parametersOf(*params.toTypedArray()) }.also(::remember)

/** The view models [KoinHelper] has handed Swift from the open profile. */
internal val openViewModels = OpenViewModels()

private fun remember(resolved: Any) {
    if (resolved is ViewModel) openViewModels.add(resolved)
}

/**
 * Typed wrapper over [resolveDependency] that does the unchecked cast once. Kept **non-inline** for
 * the same reason as [resolveDependency]: a `reified inline` resolver would inline `KoinPlatform.getKoin()`
 * into every exported accessor and re-leak `org.koin.core.Koin` onto the Swift Export surface. The
 * single cast here replaces the per-accessor `as` casts.
 */
private fun <T : Any> resolve(type: kotlin.reflect.KClass<T>): T {
    @Suppress("UNCHECKED_CAST")
    return resolveDependency(type) as T
}

/**
 * Parameterized [resolve]. Same non-inline rationale as [resolveDependencyWithParams].
 */
private fun <T : Any> resolveWithParams(
    type: kotlin.reflect.KClass<T>,
    params: List<Any?>,
): T {
    @Suppress("UNCHECKED_CAST")
    return resolveDependencyWithParams(type, params) as T
}

/**
 * Helper object for accessing dependencies from Swift.
 *
 * Provides strongly-typed accessors that are easier to use from Swift. Resolution goes through the
 * non-inline [resolveDependency] / [resolveDependencyWithParams] (not the `KoinComponent` interface,
 * not a reified inline helper) so that no Koin type appears on — or is inlined into — this object's
 * public surface. Every accessor returns a domain or presentation type, never a Koin type.
 */
object KoinHelper {
    fun getInstanceRepository(): InstanceRepository = resolve(InstanceRepository::class)

    /**
     * Clears a screen-scoped ViewModel. iOS has no `ViewModelStore`, so the Swift observer that owns
     * the ViewModel calls this when it is released.
     */
    fun closeViewModel(viewModel: ViewModel) = openViewModels.close(viewModel)

    fun getServerConnectViewModel(): ServerConnectViewModel = resolve(ServerConnectViewModel::class)

    fun getLoginViewModel(): LoginViewModel = resolve(LoginViewModel::class)

    fun getRegisterViewModel(): RegisterViewModel = resolve(RegisterViewModel::class)

    fun getSetupViewModel(): SetupViewModel = resolve(SetupViewModel::class)

    fun getApproveDeviceViewModel(): ApproveDeviceViewModel = resolve(ApproveDeviceViewModel::class)

    /** @param hasOthers Whether somebody already has a profile on this device. */
    fun getDeviceCodeViewModel(hasOthers: Boolean): DeviceCodeViewModel =
        resolveWithParams(DeviceCodeViewModel::class, [hasOthers])

    fun getPinSetupViewModel(): PinSetupViewModel = resolve(PinSetupViewModel::class)

    fun getClaimInviteViewModel(): ClaimInviteViewModel = resolve(ClaimInviteViewModel::class)

    fun getForgotPasswordViewModel(): ForgotPasswordViewModel = resolve(ForgotPasswordViewModel::class)

    fun getPendingApprovalViewModel(
        userId: String,
        email: String,
    ): PendingApprovalViewModel = resolveWithParams(PendingApprovalViewModel::class, [userId, email])

    fun getServerSelectViewModel(): ServerSelectViewModel = resolve(ServerSelectViewModel::class)

    fun getLibrarySetupViewModel(): LibrarySetupViewModel = resolve(LibrarySetupViewModel::class)

    fun getAppStartupViewModel(): AppStartupViewModel = resolve(AppStartupViewModel::class)

    fun getAuthSession(): AuthSession = resolve(AuthSession::class)

    /**
     * The process's one sign-in decision. The app starts it at launch, which runs for a CarPlay-only launch too, so the
     * car, the assistant's App Intents and the app's own screens all read one decided sign-in.
     */
    fun getSignInDecision(): SignInDecision = resolve(SignInDecision::class)

    /**
     * The app-wide error bus.
     *
     * Bound as a `single`, so every emitter and the one Swift consumer share an instance. Compose
     * has consumed this since day one via `GlobalErrorSnackbar`; iOS consumed it nowhere, which is
     * why ~106 `errorBus.emit` sites produced nothing at all on this platform.
     */
    fun getErrorBus(): ErrorBus = resolve(ErrorBus::class)

    fun getConnectionHealthViewModel(): ConnectionHealthViewModel = resolve(ConnectionHealthViewModel::class)

    /** Signing out whoever is listening: off a shared device, or out of a device of their own. */
    fun getSigningOut(): SignOut = IosProfiles.screens.run { if (isShared) signingOut else resolve(SignOut::class) }

    fun getServerConfig(): ServerConfig = resolve(ServerConfig::class)

    fun getServerChoice(): ServerChoice = resolve(ServerChoice::class)

    fun getDeepLinkManager(): DeepLinkManager = resolve(DeepLinkManager::class)

    /**
     * Loads this device's local preferences — theme mode, auto-rewind, Wi-Fi-only downloads,
     * haptics — from storage into the `StateFlow`s the UI observes.
     *
     * `SettingsRepositoryImpl` seeds those flows with hard-coded defaults, and `SecureStorage.read`
     * is suspend, so nothing but this call ever replaces them with what the reader actually chose.
     * Without it the settings screen writes every change faithfully and reads none of them back —
     * which is how iOS spent a long time forgetting a haptics toggle on every launch.
     *
     * `ListenUpApp` starts this the moment Koin exists. Nothing awaits it: every consumer observes
     * the flows and re-reads on emission, so the seed only has to happen, not to happen first.
     */
    suspend fun initializeLocalPreferences() = resolve(LocalPreferences::class).initializeLocalPreferences()

    /**
     * Receives the APNs device token from the AppDelegate callback (already hex-encoded by
     * Swift). Stores it for [PushRegistrar]'s post-auth registration and immediately re-registers
     * with the server when it advertises push — APNs may rotate the token at any launch, so every
     * callback is treated as a rotation. Best-effort: a pre-auth or offline call simply logs and
     * defers to the next [syncPushRegistration] trigger.
     */
    suspend fun onPushTokenReceived(token: String) {
        resolve(ApnsTokenStore::class).store(token)
        resolve(PushRegistrar::class).onTokenRotated(token)
    }

    /**
     * Registers this device's push token with the server if push is enabled there — the iOS
     * mirror of the Android post-auth startup trigger. Safe to call repeatedly; a no-op until
     * the AppDelegate has delivered a token.
     */
    suspend fun syncPushRegistration() = resolve(PushRegistrar::class).syncRegistration()

    /** The current access token as a plain String for Swift. */
    suspend fun accessToken(): String? = getAuthSession().getAccessToken()?.value

    /**
     * Access token for the Nuke image path, served from the shared single-flight cached token
     * authority — the SAME [AudioTokenProvider] the audio stream uses, the other raw-HTTP path that
     * bypasses the RPC channel's 401-heal. A burst of concurrent cover loads all read one token
     * instead of each racing its own refresh — the earlier per-request refresh stampede returned no
     * token for a fraction of requests (`token=MISSING`), which then 401'd and left photos stale (the
     * "iOS photo won't refresh in real time" bug).
     *
     * The provider no longer refreshes on a timer, so this is where a cover load asks for a USABLE
     * token rather than merely the cached one: the fast path returns at once while the token is
     * fresh; otherwise the first caller adopts the stored token or rotates, and the rest of the
     * burst coalesces onto it under the provider's lock. A cover load only happens with the app on
     * screen, so this rotates on demand in the foreground and never from a background wake.
     */
    suspend fun freshAccessToken(): String? {
        val provider = resolve(AudioTokenProvider::class)
        provider.prepareForPlayback()
        return provider.getToken()
    }

    /** The active server URL as a plain String for Swift. */
    suspend fun activeServerUrl(): String? = getServerConfig().getActiveUrl()?.raw

    fun getUserRepository(): UserRepository = resolve(UserRepository::class)

    fun getLibraryViewModel(): LibraryViewModel = resolve(LibraryViewModel::class)

    fun getSyncRepository(): SyncRepository = resolve(SyncRepository::class)

    fun getCoverThemeRepository(): CoverThemeRepository = resolve(CoverThemeRepository::class)

    /** Asks the open profile's server again what it can do, when the listener taps an option it couldn't. */
    fun getServerSupportRefresh(): ServerSupportRefresh = resolve(ServerSupportRefresh::class)

    fun getHomeViewModel(): HomeViewModel = resolve(HomeViewModel::class)

    /** The covers behind the book [playingBookId] on a resting Apple TV; none when the library has too few others. */
    suspend fun drawLibraryWall(playingBookId: String): List<WallBook> =
        resolve(LibraryWallRepository::class).drawOrEmpty(BookId(playingBookId))

    fun getHomeStatsViewModel(): HomeStatsViewModel = resolve(HomeStatsViewModel::class)

    /** Every book's history, or [bookId]'s, opened at the day [openAt] (ISO-8601) or at the top. */
    fun getListeningHistoryViewModel(
        bookId: String?,
        openAt: String?,
    ): ListeningHistoryViewModel = resolveWithParams(ListeningHistoryViewModel::class, [bookId, openAt])

    fun getBookListeningViewModel(bookId: String): BookListeningViewModel =
        resolveWithParams(BookListeningViewModel::class, [bookId])

    fun getMyShelvesViewModel(): MyShelvesViewModel = resolve(MyShelvesViewModel::class)

    fun getSearchViewModel(): SearchViewModel = resolve(SearchViewModel::class)

    fun getServerReachability(): ServerReachability = resolve(ServerReachability::class)

    fun getDiscoverViewModel(): DiscoverViewModel = resolve(DiscoverViewModel::class)

    fun getLeaderboardViewModel(): LeaderboardViewModel = resolve(LeaderboardViewModel::class)

    fun getActivityFeedViewModel(): ActivityFeedViewModel = resolve(ActivityFeedViewModel::class)

    fun getSeeAllSearchViewModel(): SeeAllSearchViewModel = resolve(SeeAllSearchViewModel::class)

    fun getSettingsViewModel(): SettingsViewModel = resolve(SettingsViewModel::class)

    fun getSettingsSearchViewModel(): SettingsSearchViewModel = resolve(SettingsSearchViewModel::class)

    fun getDevicesViewModel(): DevicesViewModel = resolve(DevicesViewModel::class)

    fun getHardcoverSettingsViewModel(): HardcoverSettingsViewModel = resolve(HardcoverSettingsViewModel::class)

    fun getKeptOffBooksViewModel(): KeptOffBooksViewModel = resolve(KeptOffBooksViewModel::class)

    fun getNotificationBellViewModel(): NotificationBellViewModel = resolve(NotificationBellViewModel::class)

    fun getNotificationsViewModel(): NotificationsViewModel = resolve(NotificationsViewModel::class)

    fun getNotificationPrefsViewModel(): NotificationPrefsViewModel = resolve(NotificationPrefsViewModel::class)

    fun getAdminViewModel(): AdminViewModel = resolve(AdminViewModel::class)

    fun getAdminSettingsViewModel(): AdminSettingsViewModel = resolve(AdminSettingsViewModel::class)

    fun getLibrarySettingsViewModel(): LibrarySettingsViewModel = resolve(LibrarySettingsViewModel::class)

    fun getCreateInviteViewModel(): CreateInviteViewModel = resolve(CreateInviteViewModel::class)

    fun getABSImportHubViewModel(): ABSImportHubViewModel = resolve(ABSImportHubViewModel::class)

    fun getAdminBackupViewModel(): AdminBackupViewModel = resolve(AdminBackupViewModel::class)

    fun getOrganizeSettingsViewModel(): OrganizeSettingsViewModel = resolve(OrganizeSettingsViewModel::class)

    fun getUploadBooksViewModel(): UploadBooksViewModel = resolve(UploadBooksViewModel::class)

    fun getRestoreFromFileViewModel(): RestoreFromFileViewModel = resolve(RestoreFromFileViewModel::class)

    fun getRestoreBackupViewModel(backupId: String): RestoreBackupViewModel =
        resolveWithParams(RestoreBackupViewModel::class, [backupId])

    fun getImportFlowViewModel(): ImportFlowViewModel = resolve(ImportFlowViewModel::class)

    fun getAdminInboxViewModel(): AdminInboxViewModel = resolve(AdminInboxViewModel::class)

    fun getInboxBadgeViewModel(): InboxBadgeViewModel = resolve(InboxBadgeViewModel::class)

    fun getRestrictedBooksViewModel(): RestrictedBooksViewModel = resolve(RestrictedBooksViewModel::class)

    fun getAdminCollectionsViewModel(): AdminCollectionsViewModel = resolve(AdminCollectionsViewModel::class)

    fun getAdminCategoriesViewModel(): AdminCategoriesViewModel = resolve(AdminCategoriesViewModel::class)

    fun getAdminCollectionDetailViewModel(collectionId: String): AdminCollectionDetailViewModel =
        resolveWithParams(AdminCollectionDetailViewModel::class, [collectionId])

    fun getUserDetailViewModel(userId: String): UserDetailViewModel =
        resolveWithParams(UserDetailViewModel::class, [userId])

    fun getUserPermissionsViewModel(userId: String): UserPermissionsViewModel =
        resolveWithParams(UserPermissionsViewModel::class, [userId])

    fun getBookDetailViewModel(): BookDetailViewModel = resolve(BookDetailViewModel::class)

    fun getBookMultiSelectViewModel(): BookMultiSelectViewModel = resolve(BookMultiSelectViewModel::class)

    /**
     * The bulk metadata editor, scoped to one selection.
     *
     * [bookIds] is a constructor parameter rather than a `load(bookIds:)` call so the selection a
     * given editor edits is fixed for its lifetime — the same construction path every other client
     * uses, and one a caller cannot swap underneath a half-built form.
     */
    fun getBulkEditViewModel(bookIds: List<String>): BulkEditViewModel =
        resolveWithParams(BulkEditViewModel::class, [bookIds])

    fun getBookReadersViewModel(bookId: String): BookReadersViewModel =
        resolveWithParams(BookReadersViewModel::class, [bookId])

    fun getBookRatingsViewModel(bookId: String): BookRatingsViewModel =
        resolveWithParams(BookRatingsViewModel::class, [bookId])

    fun getHardcoverMatchViewModel(bookId: String): HardcoverMatchViewModel =
        resolveWithParams(HardcoverMatchViewModel::class, [bookId])

    fun getBookHardcoverViewModel(bookId: String): BookHardcoverViewModel =
        resolveWithParams(BookHardcoverViewModel::class, [bookId])

    fun getSeriesDetailViewModel(): SeriesDetailViewModel = resolve(SeriesDetailViewModel::class)

    fun getContributorDetailViewModel(): ContributorDetailViewModel = resolve(ContributorDetailViewModel::class)

    fun getContributorBooksViewModel(): ContributorBooksViewModel = resolve(ContributorBooksViewModel::class)

    fun getStorageViewModel(): StorageViewModel = resolve(StorageViewModel::class)

    fun getSyncIndicatorViewModel(): SyncIndicatorViewModel = resolve(SyncIndicatorViewModel::class)

    fun getBrowseFacetViewModel(): BrowseFacetViewModel = resolve(BrowseFacetViewModel::class)

    fun getGenreDestinationViewModel(): GenreDestinationViewModel = resolve(GenreDestinationViewModel::class)

    fun getShelfDetailViewModel(): ShelfDetailViewModel = resolve(ShelfDetailViewModel::class)

    fun getCreateEditShelfViewModel(): CreateEditShelfViewModel = resolve(CreateEditShelfViewModel::class)

    fun getSeriesEditViewModel(): SeriesEditViewModel = resolve(SeriesEditViewModel::class)

    fun getReadingOrderEditorViewModel(orderId: String): ReadingOrderEditorViewModel =
        resolveWithParams(ReadingOrderEditorViewModel::class, [orderId])

    fun getChapterEditorViewModel(bookId: String): ChapterEditorViewModel =
        resolveWithParams(ChapterEditorViewModel::class, [bookId])

    fun getContributorEditViewModel(): ContributorEditViewModel = resolve(ContributorEditViewModel::class)

    fun getUserProfileViewModel(): UserProfileViewModel = resolve(UserProfileViewModel::class)

    fun getEditProfileViewModel(): EditProfileViewModel = resolve(EditProfileViewModel::class)

    fun getBookEditViewModel(): BookEditViewModel = resolve(BookEditViewModel::class)

    fun getBookMatchViewModel(bookId: String): BookMatchViewModel =
        resolveWithParams(BookMatchViewModel::class, [bookId])

    fun getPersonMatchViewModel(contributorId: String): PersonMatchViewModel =
        resolveWithParams(PersonMatchViewModel::class, [contributorId])

    /** The receipt for [subjectId]: a book id on Book Detail, a contributor id on the contributor page. */
    fun getMatchReceiptViewModel(subjectId: String): MatchReceiptViewModel =
        resolveWithParams(MatchReceiptViewModel::class, [subjectId])

    fun getPlaybackProgressReporter(): PlaybackProgressReporter = resolve(PlaybackProgressReporter::class)

    fun getHomeRepository(): HomeRepository = resolve(HomeRepository::class)

    fun getRecentBooks(): RecentBooks = resolve(RecentBooks::class)

    fun getDocumentRepository(): DocumentRepository = resolve(DocumentRepository::class)

    fun getImageStorage(): ImageStorage = resolve(ImageStorage::class)

    fun getImageRepository(): ImageRepository = resolve(ImageRepository::class)

    fun getUserProfileRepository(): UserProfileRepository = resolve(UserProfileRepository::class)

    /**
     * String-keyed [ImageRepository.ensureBookCoverCached] for the Swift boundary, where the
     * [BookId] value class isn't constructible. Mirrors the existing String-based book-id surface
     * the iOS app uses everywhere (`BookListItem.idString`).
     */
    fun ensureBookCoverCached(bookId: String) {
        getImageRepository().ensureBookCoverCached(BookId(bookId))
    }

    fun getDownloadService(): DownloadService = resolve(DownloadService::class)

    /**
     * Creates the background download sessions and reconciles them with the database. The app
     * delegate calls this from `didFinishLaunching`, on every launch — including a relaunch in the
     * background to deliver a finished transfer, where no scene and no signed-in screen exists.
     * Creating the sessions is what hands this process the transfers the system kept running.
     */
    fun attachBackgroundDownloads() {
        (resolve(DownloadService::class) as? AppleDownloadService)?.attach()
    }

    /**
     * Returns once the background download session [identifier] has delivered the events of this wake
     * and the database records them. The app delegate calls the system's completion handler after it,
     * so iOS does not suspend the app between a file landing on disk and its row saying so.
     */
    suspend fun drainBackgroundDownloadEvents(identifier: String) {
        (resolve(DownloadService::class) as? AppleDownloadService)?.drainBackgroundEvents(identifier)
    }

    fun getPlaybackBandwidthCoordinator(): PlaybackBandwidthCoordinator = resolve(PlaybackBandwidthCoordinator::class)

    fun getPlaybackPreferences(): PlaybackPreferences = resolve(PlaybackPreferences::class)

    /** The shared player's engine: Swift's `PlayerCoordinator` executes its commands and reports back into it. */
    fun getNativePlayerEngine(): NativePlayerEngine = resolve(NativePlayerEngine::class)

    /** The player's one view model (a fresh instance per call); Swift's `PlayerObserver` wraps it. */
    fun getPlayerViewModel(): PlayerViewModel = resolve(PlayerViewModel::class)

    /** What a player shows and does differently while a part of a book plays (a fresh instance per call). */
    fun getPlayingPartViewModel(): PlayingPartViewModel = resolve(PlayingPartViewModel::class)

    /** The sheet of the part [entryId] of a reading order. */
    fun getPartSheetViewModel(entryId: String): PartSheetViewModel =
        resolveWithParams(PartSheetViewModel::class, [entryId])

    /** Plays a part of a book from a screen that names one (a fresh instance per call). */
    fun getPartStarterViewModel(): PartStarterViewModel = resolve(PartStarterViewModel::class)

    /** What the home-screen and lock-screen widgets show, now and as it changes. */
    fun observeNowListening(): Flow<NowListening> = resolve(ObserveNowListening::class)()

    /** The assistant's requests as the App Intents make them: Siri, Shortcuts and Apple Intelligence. */
    fun getAssistantIntents(): AssistantIntents = resolve(AssistantIntents::class)
}

/**
 * iOS-specific device detection module.
 * Uses UIDevice.userInterfaceIdiom to detect device type.
 */
internal actual val platformDeviceModule: Module =
    module {
        single {
            com.calypsan.listenup.client.device
                .DeviceContextProvider()
        }
        single { get<com.calypsan.listenup.client.device.DeviceContextProvider>().detect() }
    }
