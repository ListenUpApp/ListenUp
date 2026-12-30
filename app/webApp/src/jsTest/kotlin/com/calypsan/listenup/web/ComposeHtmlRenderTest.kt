package com.calypsan.listenup.web

import com.calypsan.listenup.web.features.readingorder.FakeOrderEditor
import com.calypsan.listenup.web.design.recordedToasts
import com.calypsan.listenup.web.features.admin.fixedInboxBadge
import com.calypsan.listenup.web.features.discover.fixedActivityFeed
import com.calypsan.listenup.web.features.admin.fixedRestrictedBooks
import com.calypsan.listenup.web.features.hardcover.fixedBookHardcover
import com.calypsan.listenup.web.features.hardcover.fixedHardcoverMatch
import com.calypsan.listenup.web.features.licences.fixedLicences
import com.calypsan.listenup.web.features.licences.OpenLicences
import com.calypsan.listenup.web.features.licences.LicencesUiState
import com.calypsan.listenup.web.features.admin.fixedAdmin
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsUiState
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
import com.calypsan.listenup.web.features.devices.fixedDevices
import com.calypsan.listenup.web.features.hardcover.fixedHardcover
import com.calypsan.listenup.web.features.readingorder.FakePartDialog
import com.calypsan.listenup.web.features.readingorder.FakePartStarter
import com.calypsan.listenup.web.features.settings.FakeSettingsSearch
import com.calypsan.listenup.web.features.settings.fixedSettings
import com.calypsan.listenup.web.features.shelf.fixedShelfDetail
import com.calypsan.listenup.web.features.shelf.fixedShelfEdit
import com.calypsan.listenup.web.features.discover.fixedDiscover
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.web.features.home.fixedHome
import com.calypsan.listenup.client.presentation.bookedit.BookEditUiState
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorUiState
import com.calypsan.listenup.web.features.bookedit.fixedBookEdit
import com.calypsan.listenup.web.features.chaptereditor.fixedChapterEditor
import com.calypsan.listenup.web.features.match.fixedMatchDetails
import com.calypsan.listenup.web.features.bookdetail.fixedBookDetail
import com.calypsan.listenup.web.features.bookdetail.readyBook
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditUiState
import com.calypsan.listenup.client.presentation.notifications.NotificationsUiState
import com.calypsan.listenup.client.presentation.notifications.NotificationPrefsUiState
import com.calypsan.listenup.web.features.notifications.fixedNotificationPrefs
import com.calypsan.listenup.client.presentation.profile.UserProfileUiState
import com.calypsan.listenup.client.presentation.profile.EditProfileUiState
import com.calypsan.listenup.web.features.profile.fixedEditProfile
import com.calypsan.listenup.web.features.profile.fixedProfile
import com.calypsan.listenup.web.features.notifications.fixedNotificationBell
import com.calypsan.listenup.web.features.notifications.fixedNotifications
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditUiState
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.web.features.seriesedit.fixedSeriesEdit
import com.calypsan.listenup.client.presentation.contributordetail.ContributorBooksUiState
import com.calypsan.listenup.web.features.contributordetail.fixedContributorBooks
import com.calypsan.listenup.web.features.contributordetail.fixedContributorDetail
import com.calypsan.listenup.web.features.contributoredit.fixedContributorEdit
import androidx.compose.runtime.Composable
import com.calypsan.listenup.web.design.WebAppSurface
import com.calypsan.listenup.web.nav.Router
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.flow.flowOf
import org.w3c.dom.HTMLElement
import com.calypsan.listenup.web.features.library.fakeLibrary
import com.calypsan.listenup.web.features.books.fixedMultiSelect
import com.calypsan.listenup.web.features.bulkedit.fixedBulkEdit
import com.calypsan.listenup.client.presentation.bulkedit.BulkEditUiState
import com.calypsan.listenup.web.features.search.fixedSearch
import com.calypsan.listenup.client.presentation.search.SearchUiState
import com.calypsan.listenup.web.features.nowplaying.fixedPlayback
import com.calypsan.listenup.client.presentation.browsefacet.BrowseFacetUiState
import com.calypsan.listenup.client.presentation.genredestination.GenreDestinationUiState
import com.calypsan.listenup.web.features.browse.fixedBrowseFacet
import com.calypsan.listenup.web.features.browse.fixedGenreDestination
import com.calypsan.listenup.client.presentation.bookdetail.BookRatingsUiState
import com.calypsan.listenup.client.presentation.bookdetail.BookReadersUiState
import com.calypsan.listenup.client.presentation.search.SeeAllSearchUiState
import com.calypsan.listenup.web.features.ratings.fixedBookRatings
import com.calypsan.listenup.web.features.readers.fixedBookReaders
import com.calypsan.listenup.web.features.search.fixedSeeAll
import com.calypsan.listenup.client.presentation.admin.CreateInviteUiState
import com.calypsan.listenup.client.presentation.admin.UserDetailUiState
import com.calypsan.listenup.web.features.admin.fixedCreateInvite
import com.calypsan.listenup.web.features.admin.fixedUserDetail
import com.calypsan.listenup.web.features.admin.AdminSessions
import com.calypsan.listenup.client.presentation.admin.OrganizeSettingsUiState
import com.calypsan.listenup.client.presentation.admin.upload.UploadBooksUiState
import com.calypsan.listenup.web.features.admin.fixedOrganize
import com.calypsan.listenup.web.features.admin.fixedUpload
import com.calypsan.listenup.web.features.sync.fixedDeadLetters
import com.calypsan.listenup.web.features.sync.fixedSyncIndicator
import com.calypsan.listenup.web.features.shelf.fixedMyShelves
import com.calypsan.listenup.web.features.listeninghistory.fixedListeningHistory
import com.calypsan.listenup.web.features.listeninghistory.fixedBookListening

/**
 * Proves Compose HTML actually drives the DOM in this build — the composition runs, emits real
 * elements, and recomposes when state changes.
 *
 * Worth asserting rather than assuming: the Compose compiler plugin is applied per-module, and a
 * misconfigured one fails by producing a composition that never runs rather than by failing the
 * build. Rendering nothing looks identical to rendering an empty screen.
 */
class ComposeHtmlRenderTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        // AuthGate applies WebAppSurface in production, so the spec supplies it here the way
        // ShellTest does — WebAppRoot itself no longer carries the `.luw` scope.
        fun mount(content: @Composable () -> Unit): HTMLElement = mounts.mount { WebAppSurface { content() } }

        test("a composable emits real DOM elements") {
            val router = Router()
            val host =
                mount {
                    WebAppRoot(
                        router = router,
                        graph =
                            WebGraph(
                                openBookDetail = fixedBookDetail(readyBook()),
                                openBookEdit = fixedBookEdit(BookEditUiState.Loading),
                                openChapterEditor = fixedChapterEditor(ChapterEditorUiState.Loading),
                                matchDetails = fixedMatchDetails(),
                                openContributorDetail = fixedContributorDetail(ContributorDetailUiState.Loading),
                                openContributorBooks = fixedContributorBooks(ContributorBooksUiState.Loading),
                                openContributorEdit = fixedContributorEdit(ContributorEditUiState.Loading),
                                openSeriesDetail = fixedSeriesDetail(SeriesDetailUiState.Loading),
                                openSeriesEdit = fixedSeriesEdit(SeriesEditUiState.Loading),
                                openReadingOrderEditor = FakeOrderEditor().open,
                                openPartStarter = FakePartStarter().open,
                                openPartDialog = FakePartDialog().open,
                                openNotifications = fixedNotifications(NotificationsUiState.Empty),
                                openNotificationPrefs = fixedNotificationPrefs(NotificationPrefsUiState.Loading),
                                openProfile = fixedProfile(UserProfileUiState.Loading),
                                openEditProfile = fixedEditProfile(EditProfileUiState.Loading),
                                openHome = fixedHome(HomeUiState.Loading),
                                openDiscover = fixedDiscover(),
                                openActivityFeed = fixedActivityFeed(),
                                openListeningHistory = fixedListeningHistory(),
                                openBookListening = fixedBookListening(),
                                openSettings = fixedSettings(),
                                openSettingsSearch = FakeSettingsSearch().open,
                                openLicences = fixedLicences(LicencesUiState.Ready([])),
                                openDevices = fixedDevices(),
                                openHardcover = fixedHardcover(),
                                openAdmin = fixedAdmin(),
                                admin =
                                    AdminSessions(
                                        librarySettings = fixedLibrarySettings(LibrarySettingsUiState.Loading),
                                        inbox = fixedAdminInbox(),
                                        serverSettings = fixedServerSettings(),
                                        categories = fixedCategories(),
                                        collections = fixedCollections(),
                                        collectionDetail = fixedCollectionDetail(),
                                        backups = fixedBackups(),
                                        restore = fixedRestore(),
                                        imports = fixedImports(),
                                        importFlow = fixedImportFlow(),
                                        createInvite = fixedCreateInvite(CreateInviteUiState.Ready()),
                                        userDetail = fixedUserDetail(UserDetailUiState.Loading),
                                        upload = fixedUpload(UploadBooksUiState.Idle),
                                        organize = fixedOrganize(OrganizeSettingsUiState.Loading),
                                        inboxBadge = fixedInboxBadge(),
                                        restrictedBooks = fixedRestrictedBooks(),
                                    ),
                                openShelfDetail = fixedShelfDetail(),
                                openShelfEdit = fixedShelfEdit(),
                                openMyShelves = fixedMyShelves(),
                                openLibrary = fakeLibrary(),
                                openSearch = fixedSearch(SearchUiState.Idle()),
                                openMultiSelect = fixedMultiSelect(),
                                openBulkEdit = fixedBulkEdit(BulkEditUiState.Loading),
                                openBrowseFacet = fixedBrowseFacet(BrowseFacetUiState.Loading),
                                openGenreDestination = fixedGenreDestination(GenreDestinationUiState.Loading),
                                openBookReaders = fixedBookReaders(BookReadersUiState.Loading),
                                openBookRatings = fixedBookRatings(BookRatingsUiState.Loading),
                                openHardcoverMatch = fixedHardcoverMatch(),
                                openBookHardcover = fixedBookHardcover(),
                                openSeeAll = fixedSeeAll(SeeAllSearchUiState.Idle),
                                openDeadLetters = fixedDeadLetters(),
                                openSyncIndicator = fixedSyncIndicator(),
                                openNotificationBell = fixedNotificationBell(),
                                openPlayback = fixedPlayback(),
                                observeIsAdmin = { flowOf(false) },
                                observeCurrentUserId = { flowOf(null) },
                                observeCurrentUserName = { flowOf(null) },
                                observeAvatarFrame = { flowOf(null) },
                                coverThemes = NoCoverThemes,
                            ),
                        onToast = {},
                        onActionToast = recordedToasts(),
                        onSignOut = {},
                    )
                }
            router.dispose()

            val brand = host.querySelector(".sb-name")
            brand.shouldNotBeNullAndContain("ListenUp")
        }

        test("the design system's class contract reaches the DOM") {
            // web.css keys everything off `.luw` plus a direction class; if those do not land on
            // the root element, every token lookup silently falls back and the page renders
            // unstyled rather than broken.
            val router = Router()
            val host =
                mount {
                    WebAppRoot(
                        router = router,
                        graph =
                            WebGraph(
                                openBookDetail = fixedBookDetail(readyBook()),
                                openBookEdit = fixedBookEdit(BookEditUiState.Loading),
                                openChapterEditor = fixedChapterEditor(ChapterEditorUiState.Loading),
                                matchDetails = fixedMatchDetails(),
                                openContributorDetail = fixedContributorDetail(ContributorDetailUiState.Loading),
                                openContributorBooks = fixedContributorBooks(ContributorBooksUiState.Loading),
                                openContributorEdit = fixedContributorEdit(ContributorEditUiState.Loading),
                                openSeriesDetail = fixedSeriesDetail(SeriesDetailUiState.Loading),
                                openSeriesEdit = fixedSeriesEdit(SeriesEditUiState.Loading),
                                openReadingOrderEditor = FakeOrderEditor().open,
                                openPartStarter = FakePartStarter().open,
                                openPartDialog = FakePartDialog().open,
                                openNotifications = fixedNotifications(NotificationsUiState.Empty),
                                openNotificationPrefs = fixedNotificationPrefs(NotificationPrefsUiState.Loading),
                                openProfile = fixedProfile(UserProfileUiState.Loading),
                                openEditProfile = fixedEditProfile(EditProfileUiState.Loading),
                                openHome = fixedHome(HomeUiState.Loading),
                                openDiscover = fixedDiscover(),
                                openActivityFeed = fixedActivityFeed(),
                                openListeningHistory = fixedListeningHistory(),
                                openBookListening = fixedBookListening(),
                                openSettings = fixedSettings(),
                                openSettingsSearch = FakeSettingsSearch().open,
                                openLicences = fixedLicences(LicencesUiState.Ready([])),
                                openDevices = fixedDevices(),
                                openHardcover = fixedHardcover(),
                                openAdmin = fixedAdmin(),
                                admin =
                                    AdminSessions(
                                        librarySettings = fixedLibrarySettings(LibrarySettingsUiState.Loading),
                                        inbox = fixedAdminInbox(),
                                        serverSettings = fixedServerSettings(),
                                        categories = fixedCategories(),
                                        collections = fixedCollections(),
                                        collectionDetail = fixedCollectionDetail(),
                                        backups = fixedBackups(),
                                        restore = fixedRestore(),
                                        imports = fixedImports(),
                                        importFlow = fixedImportFlow(),
                                        createInvite = fixedCreateInvite(CreateInviteUiState.Ready()),
                                        userDetail = fixedUserDetail(UserDetailUiState.Loading),
                                        upload = fixedUpload(UploadBooksUiState.Idle),
                                        organize = fixedOrganize(OrganizeSettingsUiState.Loading),
                                        inboxBadge = fixedInboxBadge(),
                                        restrictedBooks = fixedRestrictedBooks(),
                                    ),
                                openShelfDetail = fixedShelfDetail(),
                                openShelfEdit = fixedShelfEdit(),
                                openMyShelves = fixedMyShelves(),
                                openLibrary = fakeLibrary(),
                                openSearch = fixedSearch(SearchUiState.Idle()),
                                openMultiSelect = fixedMultiSelect(),
                                openBulkEdit = fixedBulkEdit(BulkEditUiState.Loading),
                                openBrowseFacet = fixedBrowseFacet(BrowseFacetUiState.Loading),
                                openGenreDestination = fixedGenreDestination(GenreDestinationUiState.Loading),
                                openBookReaders = fixedBookReaders(BookReadersUiState.Loading),
                                openBookRatings = fixedBookRatings(BookRatingsUiState.Loading),
                                openHardcoverMatch = fixedHardcoverMatch(),
                                openBookHardcover = fixedBookHardcover(),
                                openSeeAll = fixedSeeAll(SeeAllSearchUiState.Idle),
                                openDeadLetters = fixedDeadLetters(),
                                openSyncIndicator = fixedSyncIndicator(),
                                openNotificationBell = fixedNotificationBell(),
                                openPlayback = fixedPlayback(),
                                observeIsAdmin = { flowOf(false) },
                                observeCurrentUserId = { flowOf(null) },
                                observeCurrentUserName = { flowOf(null) },
                                observeAvatarFrame = { flowOf(null) },
                                coverThemes = NoCoverThemes,
                            ),
                        onToast = {},
                        onActionToast = recordedToasts(),
                        onSignOut = {},
                    )
                }
            router.dispose()

            val root = host.querySelector(".luw") as? HTMLElement
            (root != null) shouldBe true
            root!!.className shouldContain "dir-a"
        }
    })

private fun org.w3c.dom.Element?.shouldNotBeNullAndContain(text: String) {
    (this != null) shouldBe true
    this!!.textContent.orEmpty() shouldContain text
}
