package com.calypsan.listenup.web

import com.calypsan.listenup.web.design.recordedToasts
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditForm
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditForm
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import com.calypsan.listenup.web.features.discover.fixedActivityFeed
import com.calypsan.listenup.web.features.admin.fixedInboxBadge
import com.calypsan.listenup.web.features.admin.OpenInboxBadge
import com.calypsan.listenup.web.features.admin.OpenRestrictedBooks
import com.calypsan.listenup.web.features.admin.fixedRestrictedBooks
import com.calypsan.listenup.client.presentation.merge.MergeHistoryState
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.features.hardcover.OpenBookHardcover
import com.calypsan.listenup.web.features.hardcover.OpenHardcoverMatch
import com.calypsan.listenup.web.features.hardcover.fixedBookHardcover
import com.calypsan.listenup.web.features.hardcover.fixedHardcoverMatch
import com.calypsan.listenup.web.features.licences.fixedLicences
import com.calypsan.listenup.web.features.licences.OpenLicences
import com.calypsan.listenup.web.features.licences.LicencesUiState
import com.calypsan.listenup.web.features.readingorder.FakeOrderEditor
import com.calypsan.listenup.web.design.LocalToastQueue
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.features.readingorder.FakePartDialog
import com.calypsan.listenup.web.features.readingorder.FakePartStarter
import com.calypsan.listenup.web.features.readingorder.OpenPartDialog
import com.calypsan.listenup.web.features.readingorder.OpenPartStarter
import com.calypsan.listenup.web.features.readingorder.OpenReadingOrderEditor
import com.calypsan.listenup.web.features.admin.OpenAdmin
import com.calypsan.listenup.web.features.admin.fixedAdmin
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsUiState
import com.calypsan.listenup.web.features.admin.OpenLibrarySettings
import com.calypsan.listenup.web.features.admin.OpenAdminInbox
import com.calypsan.listenup.web.features.admin.OpenCategories
import com.calypsan.listenup.web.features.admin.OpenCollectionDetail
import com.calypsan.listenup.web.features.admin.OpenBackups
import com.calypsan.listenup.web.features.admin.OpenImportFlow
import com.calypsan.listenup.web.features.admin.OpenImports
import com.calypsan.listenup.web.features.admin.OpenCollections
import com.calypsan.listenup.web.features.admin.OpenRestore
import com.calypsan.listenup.web.features.admin.OpenServerSettings
import com.calypsan.listenup.web.features.admin.fixedAdminInbox
import com.calypsan.listenup.web.features.admin.fixedCategories
import com.calypsan.listenup.web.features.admin.fixedCollectionDetail
import com.calypsan.listenup.web.features.admin.fixedBackups
import com.calypsan.listenup.web.features.admin.fixedImportFlow
import com.calypsan.listenup.web.features.admin.fixedImports
import com.calypsan.listenup.web.features.admin.fixedCollections
import com.calypsan.listenup.web.features.admin.fixedRestore
import com.calypsan.listenup.web.features.admin.fixedServerSettings
import com.calypsan.listenup.web.features.admin.fixedLibrarySettings
import com.calypsan.listenup.web.features.devices.OpenDevices
import com.calypsan.listenup.web.features.devices.fixedDevices
import com.calypsan.listenup.web.features.hardcover.OpenHardcover
import com.calypsan.listenup.web.features.hardcover.fixedHardcover
import com.calypsan.listenup.web.features.settings.OpenSettings
import com.calypsan.listenup.web.features.settings.FakeSettingsSearch
import com.calypsan.listenup.web.features.settings.OpenSettingsSearch
import com.calypsan.listenup.web.features.settings.fixedSettings
import com.calypsan.listenup.web.features.shelf.OpenShelfDetail
import com.calypsan.listenup.web.features.shelf.OpenShelfEdit
import com.calypsan.listenup.web.features.shelf.fixedShelfDetail
import com.calypsan.listenup.web.features.shelf.fixedShelfEdit
import com.calypsan.listenup.web.features.discover.OpenDiscover
import com.calypsan.listenup.web.features.discover.fixedDiscover
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.SearchResult
import com.calypsan.listenup.client.presentation.bookedit.BookEditUiState
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorUiState
import com.calypsan.listenup.client.presentation.search.SearchNavAction
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.client.presentation.search.SearchUiState
import com.calypsan.listenup.web.features.bookdetail.OpenBookDetail
import com.calypsan.listenup.web.features.bookdetail.fixedBookDetail
import com.calypsan.listenup.web.features.bookdetail.readyBook
import com.calypsan.listenup.web.features.bookedit.OpenBookEdit
import com.calypsan.listenup.web.features.bookedit.fixedBookEdit
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorEvent
import com.calypsan.listenup.web.features.chaptereditor.ChapterEditorSession
import com.calypsan.listenup.web.features.chaptereditor.chapterMarkerCalls
import com.calypsan.listenup.web.features.chaptereditor.OpenChapterEditor
import com.calypsan.listenup.web.features.match.MatchDetailsGraph
import com.calypsan.listenup.web.features.match.fixedMatchDetails
import com.calypsan.listenup.web.features.chaptereditor.fixedChapterEditor
import com.calypsan.listenup.web.features.home.OpenHome
import com.calypsan.listenup.web.features.home.fixedHome
import com.calypsan.listenup.web.features.library.OpenLibrary
import com.calypsan.listenup.web.features.library.fakeLibrary
import com.calypsan.listenup.web.features.nowplaying.OpenPlayback
import com.calypsan.listenup.web.features.nowplaying.fixedPlayback
import com.calypsan.listenup.web.features.search.OpenSearch
import com.calypsan.listenup.web.features.search.SearchSession
import com.calypsan.listenup.client.presentation.browsefacet.BrowseFacetUiState
import com.calypsan.listenup.client.presentation.genredestination.GenreDestinationUiState
import com.calypsan.listenup.web.features.books.OpenMultiSelect
import com.calypsan.listenup.web.features.browse.OpenBrowseFacet
import com.calypsan.listenup.web.features.browse.OpenGenreDestination
import com.calypsan.listenup.web.features.browse.fixedBrowseFacet
import com.calypsan.listenup.client.presentation.bookdetail.BookReadersUiState
import com.calypsan.listenup.client.presentation.bookdetail.BookRatingsUiState
import com.calypsan.listenup.client.presentation.search.SeeAllSearchUiState
import com.calypsan.listenup.web.features.browse.fixedGenreDestination
import com.calypsan.listenup.web.features.readers.OpenBookReaders
import com.calypsan.listenup.web.features.ratings.OpenBookRatings
import com.calypsan.listenup.web.features.ratings.fixedBookRatings
import com.calypsan.listenup.web.features.readers.fixedBookReaders
import com.calypsan.listenup.web.features.search.OpenSeeAll
import com.calypsan.listenup.client.presentation.admin.CreateInviteUiState
import com.calypsan.listenup.client.presentation.admin.UserDetailUiState
import com.calypsan.listenup.web.features.admin.OpenCreateInvite
import com.calypsan.listenup.web.features.admin.OpenUserDetail
import com.calypsan.listenup.web.features.admin.fixedCreateInvite
import com.calypsan.listenup.web.features.admin.OpenOrganize
import com.calypsan.listenup.web.features.admin.OpenUpload
import com.calypsan.listenup.web.features.admin.fixedUserDetail
import com.calypsan.listenup.web.features.search.fixedSeeAll
import com.calypsan.listenup.web.features.books.fixedMultiSelect
import com.calypsan.listenup.web.features.bulkedit.OpenBulkEdit
import com.calypsan.listenup.web.features.bulkedit.fixedBulkEdit
import com.calypsan.listenup.client.presentation.bulkedit.BulkEditUiState
import com.calypsan.listenup.web.features.search.fixedSearch
import com.calypsan.listenup.web.nav.RouteChange
import com.calypsan.listenup.web.nav.Router
import androidx.compose.runtime.Composable
import com.calypsan.listenup.web.design.WebAppSurface
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import com.calypsan.listenup.web.design.LocalCompositionProbe
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.HTMLElement
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditUiState
import com.calypsan.listenup.web.features.contributordetail.OpenContributorDetail
import com.calypsan.listenup.client.presentation.contributordetail.ContributorBooksUiState
import com.calypsan.listenup.web.features.contributordetail.ContributorBooksSession
import com.calypsan.listenup.web.features.contributordetail.OpenContributorBooks
import com.calypsan.listenup.web.features.contributordetail.fixedContributorBooks
import com.calypsan.listenup.web.features.contributordetail.fixedContributorDetail
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditNavAction
import com.calypsan.listenup.web.features.contributoredit.ContributorEditSession
import com.calypsan.listenup.web.features.contributoredit.OpenContributorEdit
import com.calypsan.listenup.web.features.contributoredit.fixedContributorEdit
import com.calypsan.listenup.client.domain.model.ContributorRole
import com.calypsan.listenup.web.features.contributordetail.ContributorDetailSession
import com.calypsan.listenup.web.features.contributordetail.readyContributor
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditUiState
import com.calypsan.listenup.web.features.seriesdetail.OpenSeriesDetail
import com.calypsan.listenup.web.features.seriesdetail.SeriesDetailSession
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditNavAction
import com.calypsan.listenup.web.features.seriesedit.OpenSeriesEdit
import com.calypsan.listenup.web.features.seriesedit.SeriesEditSession
import com.calypsan.listenup.web.features.seriesedit.fixedSeriesEdit
import com.calypsan.listenup.web.features.seriesdetail.readySeries
import com.calypsan.listenup.client.presentation.notifications.NotificationsUiState
import com.calypsan.listenup.web.features.notifications.OpenNotificationBell
import com.calypsan.listenup.web.features.notifications.OpenNotifications
import com.calypsan.listenup.web.features.notifications.fixedNotificationBell
import com.calypsan.listenup.web.features.notifications.fixedNotifications
import com.calypsan.listenup.client.presentation.notifications.NotificationPrefsUiState
import com.calypsan.listenup.web.features.notifications.OpenNotificationPrefs
import com.calypsan.listenup.web.features.notifications.fixedNotificationPrefs
import com.calypsan.listenup.client.presentation.profile.EditProfileUiState
import com.calypsan.listenup.client.presentation.profile.UserProfileUiState
import com.calypsan.listenup.web.features.profile.OpenProfile
import com.calypsan.listenup.web.features.profile.OpenEditProfile
import com.calypsan.listenup.web.features.profile.fixedEditProfile
import com.calypsan.listenup.web.features.profile.fixedProfile
import com.calypsan.listenup.web.features.admin.AdminSessions
import com.calypsan.listenup.client.presentation.admin.OrganizeSettingsUiState
import com.calypsan.listenup.client.presentation.admin.upload.UploadBooksUiState
import com.calypsan.listenup.web.features.admin.fixedOrganize
import com.calypsan.listenup.web.features.admin.fixedUpload
import com.calypsan.listenup.web.features.sync.fixedDeadLetters
import com.calypsan.listenup.web.features.sync.OpenDeadLetters
import com.calypsan.listenup.web.features.sync.OpenSyncIndicator
import com.calypsan.listenup.web.features.sync.fixedSyncIndicator
import com.calypsan.listenup.web.features.shelf.OpenMyShelves
import com.calypsan.listenup.web.features.shelf.fixedMyShelves
import com.calypsan.listenup.web.features.listeninghistory.fixedListeningHistory
import com.calypsan.listenup.web.features.listeninghistory.fixedBookListening
import com.calypsan.listenup.web.features.listeninghistory.OpenListeningHistory
import com.calypsan.listenup.web.features.listeninghistory.OpenBookListening

/**
 * Shared root-wiring test rig — mounts the real [WebAppRoot] behind a real [Router], for any spec
 * that needs to prove keyboard, mouse or URL behaviour against the whole shell rather than one
 * page in isolation. Pulled out of [WebAppRootTest] once [CommandPaletteTest] needed the exact
 * same rig for a second file, the same call `BookDetailFixtures.kt` makes for its own feature.
 *
 * Returns the [Composition] too — [WebAppRoot] now mounts a `window`-level `keydown` listener for
 * its command palette (see `CommandPaletteHost`), and that listener outlives the test unless the
 * composition is explicitly disposed. Undisposed, it keeps answering every later test's synthetic
 * keydowns from a detached, orphaned tree — a stale palette silently reacting to a DIFFERENT
 * test's keystrokes and calling ITS OWN router's `navigate()`, which mutates the one real
 * `window.location` every test shares. Every caller must `composition.dispose()` in its `finally`,
 * alongside `router.dispose()`.
 */
internal fun mountAt(
    path: String,
    isAdmin: Flow<Boolean> = flowOf(false),
    openBookDetail: OpenBookDetail = fixedBookDetail(readyBook()),
    openContributorDetail: OpenContributorDetail = fixedContributorDetail(ContributorDetailUiState.Loading),
    openContributorBooks: OpenContributorBooks = fixedContributorBooks(ContributorBooksUiState.Loading),
    openContributorEdit: OpenContributorEdit = fixedContributorEdit(ContributorEditUiState.Loading),
    openSeriesDetail: OpenSeriesDetail = fixedSeriesDetail(SeriesDetailUiState.Loading),
    openSeriesEdit: OpenSeriesEdit = fixedSeriesEdit(SeriesEditUiState.Loading),
    openReadingOrderEditor: OpenReadingOrderEditor = FakeOrderEditor().open,
    openPartStarter: OpenPartStarter = FakePartStarter().open,
    openPartDialog: OpenPartDialog = FakePartDialog().open,
    openChapterEditor: OpenChapterEditor = fixedChapterEditor(ChapterEditorUiState.Loading),
    matchDetails: MatchDetailsGraph = fixedMatchDetails(),
    openNotifications: OpenNotifications = fixedNotifications(NotificationsUiState.Empty),
    openNotificationPrefs: OpenNotificationPrefs = fixedNotificationPrefs(NotificationPrefsUiState.Loading),
    openProfile: OpenProfile = fixedProfile(UserProfileUiState.Loading),
    openEditProfile: OpenEditProfile = fixedEditProfile(EditProfileUiState.Loading),
    currentUserId: Flow<String?> = flowOf(null),
    openNotificationBell: OpenNotificationBell = fixedNotificationBell(),
    openHome: OpenHome = fixedHome(HomeUiState.Loading),
    openLibrary: OpenLibrary = fakeLibrary(),
    openSettings: OpenSettings = fixedSettings(),
    openSettingsSearch: OpenSettingsSearch = FakeSettingsSearch().open,
    openHardcover: OpenHardcover = fixedHardcover(),
    openLicences: OpenLicences = fixedLicences(LicencesUiState.Ready([])),
    openLibrarySettings: OpenLibrarySettings = fixedLibrarySettings(LibrarySettingsUiState.Loading),
    openAdmin: OpenAdmin = fixedAdmin(),
    openAdminInbox: OpenAdminInbox = fixedAdminInbox(),
    openInboxBadge: OpenInboxBadge = fixedInboxBadge(),
    openRestrictedBooks: OpenRestrictedBooks = fixedRestrictedBooks(),
    openServerSettings: OpenServerSettings = fixedServerSettings(),
    openCategories: OpenCategories = fixedCategories(),
    openCollections: OpenCollections = fixedCollections(),
    openCollectionDetail: OpenCollectionDetail = fixedCollectionDetail(),
    openBackups: OpenBackups = fixedBackups(),
    openRestore: OpenRestore = fixedRestore(),
    openImports: OpenImports = fixedImports(),
    openImportFlow: OpenImportFlow = fixedImportFlow(),
    openSearch: OpenSearch = fixedSearch(SearchUiState.Idle()),
    openBookEdit: OpenBookEdit = fixedBookEdit(BookEditUiState.Loading),
    openMultiSelect: OpenMultiSelect = fixedMultiSelect(),
    openBulkEdit: OpenBulkEdit = fixedBulkEdit(BulkEditUiState.Loading),
    openBrowseFacet: OpenBrowseFacet = fixedBrowseFacet(BrowseFacetUiState.Loading),
    openGenreDestination: OpenGenreDestination = fixedGenreDestination(GenreDestinationUiState.Loading),
    openBookReaders: OpenBookReaders = fixedBookReaders(BookReadersUiState.Loading),
    openBookRatings: OpenBookRatings = fixedBookRatings(BookRatingsUiState.Loading),
    openHardcoverMatch: OpenHardcoverMatch = fixedHardcoverMatch(),
    openBookHardcover: OpenBookHardcover = fixedBookHardcover(),
    openSeeAll: OpenSeeAll = fixedSeeAll(SeeAllSearchUiState.Idle),
    openDeadLetters: OpenDeadLetters = fixedDeadLetters(),
    openSyncIndicator: OpenSyncIndicator = fixedSyncIndicator(),
    openCreateInvite: OpenCreateInvite = fixedCreateInvite(CreateInviteUiState.Ready()),
    openUserDetail: OpenUserDetail = fixedUserDetail(UserDetailUiState.Loading),
    openUpload: OpenUpload = fixedUpload(UploadBooksUiState.Idle),
    openOrganize: OpenOrganize = fixedOrganize(OrganizeSettingsUiState.Loading),
    openDiscover: OpenDiscover = fixedDiscover(),
    openDevices: OpenDevices = fixedDevices(),
    openShelfDetail: OpenShelfDetail = fixedShelfDetail(),
    openShelfEdit: OpenShelfEdit = fixedShelfEdit(),
    openMyShelves: OpenMyShelves = fixedMyShelves(),
    openListeningHistory: OpenListeningHistory = fixedListeningHistory(),
    openBookListening: OpenBookListening = fixedBookListening(),
    onToast: (String) -> Unit = {},
    onActionToast: ShowActionToast = recordedToasts(),
    onSignOut: () -> Unit = {},
    openPlayback: OpenPlayback = fixedPlayback(),
    compositionProbe: (String) -> Unit = {},
    beforeRouteChange: (RouteChange) -> Unit = {},
    into: ViewportFrame? = null,
    /** The app's toasts, for the dialogs to show inside themselves as they do in the app. */
    toasts: ToastQueue? = null,
): Triple<HTMLElement, Router, Composition> {
    // A backstop for the ~60 callers that destructure only `(host, router)` and never dispose: an
    // orphaned shell keeps its palette's window key listener, and once the palette became a modal
    // `<dialog>`, a later spec's ⌘K opened one in every orphan — dozens of modals nobody closes,
    // leaving the whole document inert. No spec holds two shells at once (the two that mount twice
    // dispose the first), so ending every earlier one here is safe.
    liveShells.forEach { it.dispose() }
    liveShells.clear()
    window.history.replaceState(null, "", path)
    val router = Router(beforeRouteChange)
    // In a frame (`into`), at that frame's width and inside the app surface the real page has; else at the runner's.
    val host = into?.host ?: (document.createElement("div") as HTMLElement).also { document.body!!.appendChild(it) }
    val composition =
        renderComposable(root = host) {
            CompositionLocalProvider(LocalCompositionProbe provides compositionProbe, LocalToastQueue provides toasts) {
                InSurfaceWhen(into != null) {
                    WebAppRoot(
                        router = router,
                        graph =
                            WebGraph(
                                openBookDetail = openBookDetail,
                                openBookEdit = openBookEdit,
                                openChapterEditor = openChapterEditor,
                                matchDetails = matchDetails,
                                openContributorDetail = openContributorDetail,
                                openContributorBooks = openContributorBooks,
                                openContributorEdit = openContributorEdit,
                                openSeriesDetail = openSeriesDetail,
                                openSeriesEdit = openSeriesEdit,
                                openReadingOrderEditor = openReadingOrderEditor,
                                openPartStarter = openPartStarter,
                                openPartDialog = openPartDialog,
                                openNotifications = openNotifications,
                                openNotificationPrefs = openNotificationPrefs,
                                openProfile = openProfile,
                                openEditProfile = openEditProfile,
                                openHome = openHome,
                                openDiscover = openDiscover,
                                openActivityFeed = fixedActivityFeed(),
                                openListeningHistory = openListeningHistory,
                                openBookListening = openBookListening,
                                openSettings = openSettings,
                                openSettingsSearch = openSettingsSearch,
                                openLicences = openLicences,
                                openDevices = openDevices,
                                openHardcover = openHardcover,
                                openAdmin = openAdmin,
                                admin =
                                    AdminSessions(
                                        librarySettings = openLibrarySettings,
                                        inbox = openAdminInbox,
                                        serverSettings = openServerSettings,
                                        categories = openCategories,
                                        collections = openCollections,
                                        collectionDetail = openCollectionDetail,
                                        backups = openBackups,
                                        restore = openRestore,
                                        imports = openImports,
                                        importFlow = openImportFlow,
                                        createInvite = openCreateInvite,
                                        userDetail = openUserDetail,
                                        upload = openUpload,
                                        organize = openOrganize,
                                        inboxBadge = openInboxBadge,
                                        restrictedBooks = openRestrictedBooks,
                                    ),
                                openShelfDetail = openShelfDetail,
                                openShelfEdit = openShelfEdit,
                                openMyShelves = openMyShelves,
                                openLibrary = openLibrary,
                                openSearch = openSearch,
                                openMultiSelect = openMultiSelect,
                                openBulkEdit = openBulkEdit,
                                openBrowseFacet = openBrowseFacet,
                                openGenreDestination = openGenreDestination,
                                openBookReaders = openBookReaders,
                                openBookRatings = openBookRatings,
                                openHardcoverMatch = openHardcoverMatch,
                                openBookHardcover = openBookHardcover,
                                openSeeAll = openSeeAll,
                                openDeadLetters = openDeadLetters,
                                openSyncIndicator = openSyncIndicator,
                                openNotificationBell = openNotificationBell,
                                openPlayback = openPlayback,
                                observeIsAdmin = { isAdmin },
                                observeCurrentUserId = { currentUserId },
                                observeCurrentUserName = { flowOf(null) },
                                observeAvatarFrame = { flowOf(null) },
                                coverThemes = NoCoverThemes,
                            ),
                        onToast = onToast,
                        onActionToast = onActionToast,
                        onSignOut = onSignOut,
                    )
                }
            }
        }
    liveShells += composition
    return Triple(host, router, composition)
}

/** [content] inside the app surface when [wrapped], as the real page draws it; else bare, as the runner's specs always have. */
@Composable
private fun InSurfaceWhen(
    wrapped: Boolean,
    content: @Composable () -> Unit,
) {
    if (wrapped) WebAppSurface { content() } else content()
}

/** Every shell [mountAt] has mounted and not yet ended itself. */
private val liveShells = mutableListOf<Composition>()

/**
 * Every composition a spec mounts, and the hosts they own, so one `afterTest` can end them all.
 *
 * A composition outlives its DOM node: `host.remove()` detaches the markup and leaves the
 * composition running, still holding whatever window-level listeners it registered — see
 * [mountAt]'s note on the command palette answering a LATER spec's keystrokes from an orphaned
 * tree. Disposal is the half that actually stops it, and doing both in one place is what keeps
 * 40-odd spec files from each getting it half right.
 *
 * Usage — two lines per spec:
 * ```
 * val mounts = MountRegistry()
 * afterTest { mounts.disposeAll() }
 * ```
 */
internal class MountRegistry {
    private val mounted = mutableListOf<Pair<HTMLElement, Composition>>()

    /** Mounts [content] into a fresh host appended to `document.body`, and returns that host. */
    fun mount(content: @Composable () -> Unit): HTMLElement {
        val host = document.createElement("div") as HTMLElement
        document.body!!.appendChild(host)
        mounted += host to renderComposable(root = host) { content() }
        return host
    }

    /** Disposes every composition, then detaches every host. Safe to call twice. */
    fun disposeAll() {
        mounted.forEach { [host, composition] ->
            composition.dispose()
            host.remove()
        }
        mounted.clear()
    }
}

/**
 * A Search session whose state genuinely reacts to [onQueryChanged] — synchronously and without
 * the real ViewModel's debounce or FTS call, so a spec about a `?q=` URL seam (or the palette's own
 * query field) does not need a database behind it. Always [SearchUiState.Idle]; these specs assert
 * only on `.query`, never on which phase renders — that contract already belongs to
 * `SearchPageTest`.
 */
internal fun reactiveSearch(): OpenSearch {
    val state = MutableStateFlow<SearchUiState>(SearchUiState.Idle())
    return {
        SearchSession(
            state = state,
            onQueryChanged = { query -> state.value = SearchUiState.Idle(query = query) },
            onToggleType = {},
            onClearTypes = {},
            onOpenHit = {},
            retry = {},
            navActions = emptyFlow(),
            close = {},
        )
    }
}

/**
 * A Search session whose [SearchUiState.Results] is fixed but whose hit clicks genuinely emit
 * [SearchNavAction]s — enough to prove [WebAppRoot] (and the command palette it hosts) route them
 * without a real ViewModel or FTS index behind it.
 */
internal fun hitNavigatingSearch(result: SearchResult): OpenSearch {
    val navChannel = Channel<SearchNavAction>(Channel.BUFFERED)
    return {
        SearchSession(
            state =
                MutableStateFlow(
                    SearchUiState.Results(query = result.query, selectedTypes = emptySet(), result = result),
                ),
            onQueryChanged = {},
            onToggleType = {},
            onClearTypes = {},
            onOpenHit = { hit -> navChannel.trySend(navActionFor(hit)) },
            retry = {},
            navActions = navChannel.receiveAsFlow(),
            close = {},
        )
    }
}

/** Mirrors [com.calypsan.listenup.client.presentation.search.SearchViewModel.onResultSelected]'s
 *  own id+type mapping — this fixture only needs to prove the mapping reaches the router. */
internal fun navActionFor(hit: SearchHit): SearchNavAction =
    when (hit.type) {
        SearchHitType.BOOK -> SearchNavAction.NavigateToBook(hit.id)
        SearchHitType.CONTRIBUTOR -> SearchNavAction.NavigateToContributor(hit.id)
        SearchHitType.SERIES -> SearchNavAction.NavigateToSeries(hit.id)
        SearchHitType.TAG -> SearchNavAction.NavigateToTag(hit.id, hit.name)
    }

/** Resolves after the next animation frame — when a scheduled recomposition has applied. */
internal suspend fun awaitFrame() {
    suspendCoroutine { continuation ->
        window.requestAnimationFrame { window.requestAnimationFrame { continuation.resume(Unit) } }
    }
}

/** Waits for one `popstate` on `window` (history back is asynchronous), then a frame for the recomposition. */
internal suspend fun awaitPopstate() {
    suspendCoroutine { continuation ->
        window.addEventListener(
            "popstate",
            { _: org.w3c.dom.events.Event -> continuation.resume(Unit) },
            org.w3c.dom.AddEventListenerOptions(once = true),
        )
    }
    awaitFrame()
}

/** How long a spec waits for a state-flow value to reach the DOM. */
internal const val RECOMPOSE_TIMEOUT_MS = 2_000L

/**
 * Waits until [selector] matches nothing under [host].
 *
 * ⛔ Wait for the DOM condition you are about to assert — never for a proxy of it. A navigation
 * flips `window.location` synchronously, but the recomposition that REMOVES the old page's markup
 * lands a frame later. A spec that waits on the URL and then asserts the DOM is asserting one frame
 * early: reliably green on a fast machine, and intermittently red on a two-core CI runner, which is
 * the worst possible place to find out.
 */
internal suspend fun awaitGone(
    host: HTMLElement,
    selector: String,
) {
    withTimeout(RECOMPOSE_TIMEOUT_MS) {
        while (host.querySelector(selector) != null) delay(FRAME_POLL_MS)
    }
}

/**
 * Waits until [selector] matches something under [host].
 *
 * The mirror of [awaitGone], and wanted for the same reason: a redirect decided in a
 * `LaunchedEffect` lands a composition AFTER the route flips, so a spec that waits one frame and
 * then queries for the destination page is querying one frame early — green here, red on a
 * two-core runner.
 */
internal suspend fun awaitPresent(
    host: HTMLElement,
    selector: String,
): HTMLElement {
    withTimeout(RECOMPOSE_TIMEOUT_MS) {
        while (host.querySelector(selector) == null) delay(FRAME_POLL_MS)
    }
    return host.querySelector(selector) as HTMLElement
}

private const val FRAME_POLL_MS = 10L

/** An [OpenSeriesDetail] that records every id it was asked to open, in the order asked. */
internal class RecordingSeriesDetail {
    val requestedIds = mutableListOf<String>()

    /** Every order it was asked to show without following it. */
    val lookedAt = mutableListOf<String>()
    val open: OpenSeriesDetail = { id ->
        requestedIds += id
        SeriesDetailSession(
            state = MutableStateFlow(readySeries(seriesId = id, seriesName = "Series $id")),
            events = emptyFlow(),
            orderMade = emptyFlow(),
            addSubSeries = MutableStateFlow(AddSubSeriesUiState.Closed()),
            onToggleSection = {},
            onLookAtOrder = { lookedAt += it },
            onChooseOrder = {},
            onUndoChoice = {},
            onToggleNotInOrder = {},
            onOpenNewOrder = {},
            onCreateOrder = {},
            onClearNewOrderError = {},
            onDismissNewOrder = {},
            onAddSubSeriesEvent = {},
            close = {},
        )
    }
}

/**
 * A Chapter Editor session that remembers which books were asked for, and lets a spec push a
 * save outcome through the same channel the ViewModel uses.
 */
internal class RecordingChapterEditor(
    private val events: Flow<ChapterEditorEvent> = emptyFlow(),
    private val chapters: List<Chapter> = [],
) {
    val requestedIds = mutableListOf<String>()
    val resets = mutableListOf<Unit>()
    val open: OpenChapterEditor = { id ->
        requestedIds += id
        ChapterEditorSession(
            state =
                MutableStateFlow(
                    ChapterEditorUiState.Editing(
                        bookTitle = "Book $id",
                        chapters = chapters,
                        bookDurationMs = 180_000L,
                        isDirty = chapters.isNotEmpty(),
                    ),
                ),
            events = events,
            onSelect = {},
            onNudge = { _, _ -> },
            onSnapToPlayhead = { _, _ -> },
            onRetitle = { _, _ -> },
            onRemove = {},
            onAddAt = { _, _ -> },
            onRetime = { _, _ -> },
            onInsertBelow = { _, _ -> },
            onPlayFrom = {},
            onToggleLock = {},
            onBeginDrift = {},
            onPinAnchor = { _, _ -> },
            onApplyDrift = {},
            onCancelDrift = {},
            onUndo = {},
            onResetToSource = { resets += Unit },
            onSave = {},
            markers = chapterMarkerCalls(),
            close = {},
        )
    }
}

/**
 * A Series Edit session that remembers which series were asked for, and lets a spec push a
 * navigation action through the same channel the ViewModel uses.
 */
internal class RecordingSeriesEdit(
    private val navActions: Flow<SeriesEditNavAction> = emptyFlow(),
) {
    val requestedIds = mutableListOf<String>()
    val open: OpenSeriesEdit = { id ->
        requestedIds += id
        SeriesEditSession(
            state =
                MutableStateFlow(
                    SeriesEditForm(seriesId = id, name = "Series $id").let {
                        SeriesEditUiState.Editing(form = it, original = it)
                    },
                ),
            mergeCandidates = MutableStateFlow([]),
            mergeHistory = MutableStateFlow(MergeHistoryState.Ready([])),
            navActions = navActions,
            onEvent = {},
            onMergeQuery = {},
            parentPickerRows = MutableStateFlow([]),
            addSubSeries = MutableStateFlow(AddSubSeriesUiState.Closed()),
            onAddSubSeriesEvent = {},
            close = {},
        )
    }
}

/**
 * A Contributor Edit session that remembers which people were asked for, and lets a spec push a
 * navigation action through the same channel the ViewModel uses.
 */
internal class RecordingContributorEdit(
    private val navActions: Flow<ContributorEditNavAction> = emptyFlow(),
) {
    val requestedIds = mutableListOf<String>()
    val open: OpenContributorEdit = { id ->
        requestedIds += id
        ContributorEditSession(
            state =
                MutableStateFlow(
                    ContributorEditForm(contributorId = id, name = "Person $id").let {
                        ContributorEditUiState.Editing(form = it, original = it)
                    },
                ),
            mergeCandidates = MutableStateFlow([]),
            navActions = navActions,
            onEvent = {},
            onMergeQuery = {},
            close = {},
        )
    }
}

/**
 * An [OpenContributorBooks] that records every (id, role) pair it was asked for.
 *
 * Records both halves deliberately: the route carries the role in a query parameter, and a bug
 * that drops it would still open a plausible-looking page — the person's Author books under a
 * heading the reader asked to say something else.
 */
internal class RecordingContributorBooks {
    val requested = mutableListOf<Pair<String, String>>()
    val open: OpenContributorBooks = { id, role ->
        requested += id to role
        ContributorBooksSession(
            state =
                MutableStateFlow(
                    ContributorBooksUiState.Ready(
                        contributorName = "Contributor $id",
                        roleDisplayName = "Role $role",
                        seriesGroups = [],
                        standaloneBooks = [],
                        bookProgress = emptyMap(),
                        bookCreditedAs = emptyMap(),
                    ),
                ),
            close = {},
        )
    }
}

/** An [OpenContributorDetail] that records every id it was asked to open, in the order asked. */
internal class RecordingContributorDetail {
    val requestedIds = mutableListOf<String>()
    val open: OpenContributorDetail = { id ->
        requestedIds += id
        ContributorDetailSession(
            state = MutableStateFlow(readyContributor(name = "Contributor $id")),
            onConfirmDelete = {},
            onMarkAiVoice = {},
            onDismissDeleteError = {},
            onAdjustPhoto = {},
            navActions = emptyFlow(),
            close = {},
        )
    }
}
