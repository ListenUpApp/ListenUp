package com.calypsan.listenup.web.features.bookdetail

import com.calypsan.listenup.web.features.readingorder.FakeOrderEditor
import com.calypsan.listenup.web.design.recordedToasts
import com.calypsan.listenup.web.NoCoverThemes
import com.calypsan.listenup.web.WebGraph
import com.calypsan.listenup.web.features.discover.fixedActivityFeed
import com.calypsan.listenup.web.features.admin.fixedInboxBadge
import com.calypsan.listenup.web.features.admin.fixedRestrictedBooks
import androidx.compose.runtime.Composition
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
import com.calypsan.listenup.web.WebAppRoot
import com.calypsan.listenup.web.nav.Router
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import kotlinx.coroutines.flow.flowOf
import kotlinx.browser.window
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.KeyboardEventInit
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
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
 * The chapters workbench through its URL contract: `/book/{id}/map?sel=9,10` names the selection,
 * selection changes replace the history entry, and the inspector follows a single selection.
 */
class ChaptersPaneTest :
    FunSpec({

        // Every WebAppRoot owns a window-level keydown listener (the command palette's). Left
        // undisposed, an orphan answers a LATER spec's ⌘K by opening a modal nobody closes, and
        // that modal makes the whole document inert for every spec after it.
        val compositions = mutableListOf<Composition>()
        var originalUrl = ""

        beforeTest {
            originalUrl = window.location.pathname + window.location.search
        }

        afterTest {
            window.history.replaceState(null, "", originalUrl)
            disposeAll(compositions)
        }

        fun mountAt(path: String): Pair<HTMLElement, Router> {
            window.history.replaceState(null, "", path)
            val router = Router()
            val host = document.createElement("div") as HTMLElement
            document.body!!.appendChild(host)
            compositions +=
                renderComposable(root = host) {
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
            return host to router
        }

        test("the chapters pane is a selectable table of every chapter") {
            val [host, router] = mountAt("/book/42/map")

            try {
                host.querySelectorAll(".tbl tbody tr").length shouldBe CHAPTER_COUNT
                host.querySelectorAll(".tbl .cbx").length shouldBeGreaterThan CHAPTER_COUNT
                host.querySelectorAll(".tbl input[type=checkbox]").length shouldBe CHAPTER_COUNT + 1
                host.querySelectorAll(".bulk").length shouldBe 0
            } finally {
                router.dispose()
            }
        }

        test("the selection comes from the URL") {
            val [host, router] = mountAt("/book/42/map?sel=9,10")

            try {
                host.querySelectorAll(".tbl tbody tr.sel").length shouldBe 2
                (host.querySelector(".bulk") as HTMLElement).textContent.orEmpty() shouldContain "2 selected"
                host.querySelectorAll(".chmap button.on").length shouldBe 2
            } finally {
                router.dispose()
            }
        }

        test("toggling a row rewrites sel without growing history") {
            val [host, router] = mountAt("/book/42/map?sel=9")
            val depth = window.history.length

            try {
                // Row 10 is index 9; its first cell holds the checkbox.
                val row = host.querySelectorAll(".tbl tbody tr").item(9) as HTMLElement
                (row.querySelector("td input[type=checkbox]") as HTMLElement).click()

                window.location.search shouldContain "sel=9,10"
                window.history.length shouldBe depth
            } finally {
                router.dispose()
            }
        }

        test("clear empties the selection and drops the param") {
            val [host, router] = mountAt("/book/42/map?sel=9,10")

            try {
                (host.querySelector(".bulk-x") as HTMLElement).click()

                window.location.search shouldNotContain "sel"
                awaitFrame()
                host.querySelectorAll(".bulk").length shouldBe 0
            } finally {
                router.dispose()
            }
        }

        test("select all from the header, then again to clear") {
            val [host, router] = mountAt("/book/42/map")

            try {
                (host.querySelector(".tbl thead input[type=checkbox]") as HTMLElement).click()
                window.location.search shouldContain "sel="
                awaitFrame()
                host.querySelectorAll(".tbl tbody tr.sel").length shouldBe CHAPTER_COUNT

                (host.querySelector(".tbl thead input[type=checkbox]") as HTMLElement).click()
                window.location.search shouldNotContain "sel"
            } finally {
                router.dispose()
            }
        }

        test("a single selection opens the inspector on that chapter") {
            val [host, router] = mountAt("/book/42/map?sel=12")

            try {
                val inspector = host.querySelector(".bd-side") as HTMLElement
                inspector.textContent.orEmpty() shouldContain "Chapter 12"
                inspector.querySelectorAll(".meta-r").length shouldBeGreaterThan 2
            } finally {
                router.dispose()
            }
        }

        test("a multi-selection keeps the inspector honest") {
            val [host, router] = mountAt("/book/42/map?sel=9,10,11")

            try {
                (host.querySelector(".bd-side") as HTMLElement)
                    .textContent
                    .orEmpty() shouldContain "3 chapters selected"
            } finally {
                router.dispose()
            }
        }

        test("the chapter map draws one segment per chapter") {
            val [host, router] = mountAt("/book/42/map")

            try {
                host.querySelectorAll(".chmap button").length shouldBe CHAPTER_COUNT
            } finally {
                router.dispose()
            }
        }
        test("the chapter map is one tab stop of labelled toggle buttons") {
            // ⛔ Its segments were `<i onClick>`: the map could only be used with a mouse.
            val [host, router] = mountAt("/book/42/map?sel=2")

            try {
                val map = host.querySelector(".chmap") as HTMLElement
                map.getAttribute("role") shouldBe "group"
                map.getAttribute("aria-label") shouldBe "Chapter map"
                val segments = map.querySelectorAll("button").asList().filterIsInstance<HTMLElement>()
                segments[1].getAttribute("aria-pressed") shouldBe "true"
                segments[0].getAttribute("aria-pressed") shouldBe "false"
                segments[0].getAttribute("aria-label").orEmpty() shouldContain "Chapter 1"
                // Thirty-three tab stops ahead of the table would bury it; one stop, arrows inside.
                segments.count { it.getAttribute("tabindex") == "0" } shouldBe 1
            } finally {
                router.dispose()
            }
        }

        test("arrow keys walk the chapter map, and pressing a segment toggles it") {
            val [host, router] = mountAt("/book/42/map")

            try {
                val segments = host.querySelectorAll(".chmap button").asList().filterIsInstance<HTMLElement>()
                segments[0].focus()
                segments[0].dispatchEvent(
                    KeyboardEvent("keydown", KeyboardEventInit(key = "ArrowRight", bubbles = true, cancelable = true)),
                )
                awaitFrame()
                document.activeElement shouldBe segments[1]

                segments[1].click()
                window.location.search shouldContain "sel=2"
            } finally {
                router.dispose()
            }
        }
    })

private const val CHAPTER_COUNT = 33

/** Resolves after the next animation frame — when a scheduled recomposition has applied. */
private suspend fun awaitFrame() {
    suspendCoroutine { continuation ->
        window.requestAnimationFrame { window.requestAnimationFrame { continuation.resume(Unit) } }
    }
}
