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
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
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
import com.calypsan.listenup.web.WebAppRoot
import com.calypsan.listenup.web.nav.Router
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import com.calypsan.listenup.web.awaitFrame
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.w3c.dom.asList
import org.w3c.dom.HTMLAnchorElement
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import kotlinx.coroutines.flow.flowOf
import kotlinx.browser.window
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.HTMLElement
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
 * The Files pane and the states with no book.
 *
 * Both are renders of what the contract already carries — `BookDetail.audioFiles` and the shared
 * `audioFormatDisplay` — rather than new capability. The absences are the other half of the
 * design: no Resume or Download (web has no playback, and its download enqueuer refuses by
 * design), no filesystem path (the contract carries `folderId`, not a per-book path), and no sync
 * button (web sync is unwritten). Each would be a control that cannot keep its promise, so each is
 * pinned absent here.
 */
class BookDetailPanesTest :
    FunSpec({

        // Every WebAppRoot owns a window-level keydown listener (the command palette's). Left
        // undisposed, an orphan answers a LATER spec's ⌘K by opening a modal nobody closes, and
        // that modal makes the whole document inert for every spec after it.
        val compositions = mutableListOf<Composition>()
        var originalUrl = ""

        beforeTest { originalUrl = window.location.pathname + window.location.search }

        afterTest {
            window.history.replaceState(null, "", originalUrl)
            disposeAll(compositions)
        }

        fun mountAt(
            path: String,
            source: OpenBookDetail = fixedBookDetail(readyBook()),
        ): Pair<HTMLElement, Router> {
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
                                openBookDetail = source,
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

        test("the book is one page: no tabs, and the chapters and the files a link away") {
            val [host, router] = mountAt("/book/42")

            try {
                host.querySelectorAll(".tab").length shouldBe 0
                (host.querySelector("a.bd-chmap-link") as HTMLElement).getAttribute("href") shouldBe "/book/42/map"
                (host.querySelector("a.bd-detail-link[href='/book/42/files']") as HTMLElement).getAttribute("href") shouldBe
                    "/book/42/files"
            } finally {
                router.dispose()
            }
        }

        test("the files pane lists every file with the numbers an operator came to check") {
            val [host, router] = mountAt("/book/42/files")

            try {
                host.querySelectorAll(".bd-main .tbl tbody tr").length shouldBe 3
                val main = (host.querySelector(".bd-main") as HTMLElement).textContent.orEmpty()
                main shouldContain "the-institute-part-1.m4b"
                main shouldContain "178 MB"
            } finally {
                router.dispose()
            }
        }

        test("the files rail reports the audio specs the primary file carries") {
            val [host, router] = mountAt("/book/42/files")

            try {
                val rail = (host.querySelector(".bd-side") as HTMLElement).textContent.orEmpty()
                rail shouldContain "64 kbps"
                rail shouldContain "Files"
            } finally {
                router.dispose()
            }
        }

        test("a book whose files never got scanned says so rather than drawing an empty table") {
            val [host, router] =
                mountAt("/book/42/files", fixedBookDetail(readyBook(audioFiles = [])))

            try {
                (host.querySelector(".bd .tblwrap") == null) shouldBe true
                (host.querySelector(".bd") as HTMLElement)
                    .textContent
                    .orEmpty() shouldContain "no audio files"
            } finally {
                router.dispose()
            }
        }

        test("the files page holds the documents as well as the audio") {
            val [host, router] =
                mountAt("/book/42/files", fixedBookDetail(readyBook(), documents = sampleDocuments()))

            try {
                host.querySelector(".bd-files") shouldNotBe null
                (host.querySelector(".bd-files") as HTMLElement).textContent.orEmpty() shouldContain "institute-map.pdf"
            } finally {
                router.dispose()
            }
        }

        test("an unreachable server says so, instead of letting the page look fine") {
            // ⛔ The silence this ends. Web's library reads from OPFS, so a book page renders
            // perfectly while the server is gone — nothing looks wrong until Play fails with no
            // explanation. `showServerWarning` has carried the fact all along; web drew nothing.
            val [host, router] =
                mountAt("/book/42", fixedBookDetail(offlineBook()))

            try {
                val banner = (host.querySelector(".bd-head .bd-offline") as? HTMLElement).shouldNotBeNull()
                banner.textContent.orEmpty() shouldContain "Can’t reach your server, so this book can’t stream right now."
                // ⛔ NOT the shared copy: Android promises "Downloaded books still play", and this
                // client has no downloads at all.
                banner.textContent.orEmpty() shouldNotContain "Downloaded"
                banner.getAttribute("aria-live") shouldBe "polite"
            } finally {
                router.dispose()
            }
        }

        test("Retry asks the server again") {
            var retried = 0
            val [host, router] =
                mountAt(
                    "/book/42",
                    fixedBookDetail(offlineBook(), onRetryConnection = { retried++ }),
                )

            try {
                (host.querySelector(".bd-offline button") as HTMLElement).click()
                awaitFrame()
                retried shouldBe 1
            } finally {
                router.dispose()
            }
        }

        test("a reachable server draws no banner at all") {
            val [host, router] = mountAt("/book/42")

            try {
                host.querySelector(".bd-offline") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("the documents pane lists what shipped beside the audio") {
            // ⛔ The gap this closes. `BookDetailViewModel.documents` has always existed and web
            // read it nowhere, so a PDF the server had found was invisible in the browser.
            val [host, router] =
                mountAt("/book/42/files", fixedBookDetail(readyBook(), documents = sampleDocuments()))

            try {
                val main = (host.querySelector(".bd-main") as HTMLElement).textContent.orEmpty()
                main shouldContain "Documents"
                // The basename, not the book-root-relative path the fixture carries.
                main shouldContain "institute-map.pdf"
                main shouldNotContain "extras/"
                main shouldContain "PDF"
                main shouldContain "EPUB"
                main shouldContain "2 MB"
            } finally {
                router.dispose()
            }
        }

        test("a PDF is opened in a tab and everything else is handed over") {
            val [host, router] =
                mountAt("/book/42/files", fixedBookDetail(readyBook(), documents = sampleDocuments()))

            try {
                val links =
                    host
                        .querySelectorAll(".doc-open")
                        .asList()
                        .filterIsInstance<HTMLAnchorElement>()
                links.size shouldBe 2

                // ⛔ Real hrefs, not click handlers: this is what makes a document middle-clickable,
                // and the server's own access cookie rides an anchor for free.
                val pdf = links[0]
                pdf.getAttribute("href") shouldBe "/api/v1/books/42/documents/doc-1"
                pdf.getAttribute("target") shouldBe "_blank"
                pdf.getAttribute("rel") shouldBe "noopener"
                pdf.hasAttribute("download") shouldBe false

                // An epub in a tab is raw bytes on screen, which helps nobody — so it downloads.
                val epub = links[1]
                epub.getAttribute("href") shouldBe "/api/v1/books/42/documents/doc-2"
                epub.getAttribute("download") shouldBe "bonus-chapter.epub"
                epub.hasAttribute("target") shouldBe false
            } finally {
                router.dispose()
            }
        }

        test("a book with no documents draws no documents panel at all") {
            val [host, router] = mountAt("/book/42/files")

            try {
                (host.querySelector(".doc-open") == null) shouldBe true
                (host.querySelector(".bd-main") as HTMLElement)
                    .textContent
                    .orEmpty() shouldNotContain "Documents"
            } finally {
                router.dispose()
            }
        }

        test("a document shows even when the audio has not been scanned yet") {
            // ⛔ This is why the empty-audio branch is not an early return. A book the scanner has
            // found a PDF for but no audio is exactly when someone opens this tab to ask what the
            // server actually has.
            val [host, router] =
                mountAt(
                    "/book/42/files",
                    fixedBookDetail(readyBook(audioFiles = []), documents = sampleDocuments()),
                )

            try {
                val bd = (host.querySelector(".bd") as HTMLElement).textContent.orEmpty()
                bd shouldContain "no audio files"
                bd shouldContain "institute-map.pdf"
            } finally {
                router.dispose()
            }
        }

        test("a missing book offers the way back rather than only naming the problem") {
            val [host, router] =
                mountAt("/book/99", fixedBookDetail(BookDetailUiState.Error(BookError.NotFound())))

            try {
                val empty = host.querySelector(".bd .empty") as HTMLElement
                (empty.querySelector(".ico") != null) shouldBe true
                empty.textContent.orEmpty() shouldContain BookError.NotFound().message
                ("Back to Library" in empty.querySelectorAll("button").asList().map { it.textContent.orEmpty().trim() }) shouldBe
                    true
            } finally {
                router.dispose()
            }
        }

        test("the way back out of a missing book actually goes to the library") {
            val [host, router] =
                mountAt("/book/99", fixedBookDetail(BookDetailUiState.Error(BookError.NotFound())))

            try {
                // Retry comes first; Back to Library is the second button.
                host
                    .querySelectorAll(".bd .empty button")
                    .asList()
                    .map { it as HTMLElement }
                    .first { it.textContent?.trim() == "Back to Library" }
                    .click()

                window.location.pathname shouldBe "/library"
            } finally {
                router.dispose()
            }
        }

        test("no control is offered for a capability this client doesn't have") {
            val [host, router] = mountAt("/book/42")

            try {
                val page = (host.querySelector(".bd") as HTMLElement).textContent.orEmpty()
                page.contains("Resume") shouldBe false
                page.contains("Download") shouldBe false
            } finally {
                router.dispose()
            }
        }
    })

/** A book this client cannot play: the server is unreachable and nothing of it is on the device. */
private fun offlineBook() =
    readyBook(showServerWarning = true).copy(
        canPlay = false,
        primaryAction = com.calypsan.listenup.client.presentation.bookdetail.PrimaryAction.UnavailableOffline,
    )
