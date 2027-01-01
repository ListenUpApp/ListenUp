package com.calypsan.listenup.web.features.auth

import kotlinx.coroutines.CompletableDeferred
import org.w3c.dom.Element
import com.calypsan.listenup.web.features.readingorder.FakeOrderEditor
import com.calypsan.listenup.web.NoCoverThemes
import com.calypsan.listenup.web.WebGraph
import com.calypsan.listenup.web.features.discover.fixedActivityFeed
import com.calypsan.listenup.web.features.admin.fixedInboxBadge
import com.calypsan.listenup.web.features.admin.fixedRestrictedBooks
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.StoreDegradedBanner
import com.calypsan.listenup.web.TABLET
import com.calypsan.listenup.web.ViewportFrames
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.web.features.settings.FakeSettingsSearch
import com.calypsan.listenup.web.features.settings.fixedSettings
import com.calypsan.listenup.web.features.shelf.fixedShelfDetail
import com.calypsan.listenup.web.features.shelf.fixedShelfEdit
import com.calypsan.listenup.web.features.discover.fixedDiscover
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.web.features.home.fixedHome
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.presentation.connection.ConnectionHealthUi
import com.calypsan.listenup.client.presentation.bookedit.BookEditUiState
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorUiState
import com.calypsan.listenup.web.features.bookdetail.fixedBookDetail
import com.calypsan.listenup.web.features.bookedit.fixedBookEdit
import com.calypsan.listenup.web.features.chaptereditor.fixedChapterEditor
import com.calypsan.listenup.web.features.match.fixedMatchDetails
import com.calypsan.listenup.web.features.bookdetail.readyBook
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.client.presentation.setup.LibrarySetupUiState
import com.calypsan.listenup.client.presentation.startup.LibraryReadiness
import com.calypsan.listenup.web.features.setup.fixedLibraryReadiness
import com.calypsan.listenup.web.features.setup.OpenLibraryReadiness
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.browser.window
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditUiState
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.web.features.seriesedit.fixedSeriesEdit
import com.calypsan.listenup.client.presentation.notifications.NotificationsUiState
import com.calypsan.listenup.web.features.notifications.fixedNotificationBell
import com.calypsan.listenup.web.features.notifications.fixedNotifications
import com.calypsan.listenup.client.presentation.notifications.NotificationPrefsUiState
import com.calypsan.listenup.web.features.notifications.fixedNotificationPrefs
import com.calypsan.listenup.client.presentation.setup.LibrarySetupNavAction
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.web.RECOMPOSE_TIMEOUT_MS
import com.calypsan.listenup.web.features.setup.OpenLibrarySetup
import com.calypsan.listenup.web.features.setup.fixedLibrarySetup
import com.calypsan.listenup.web.features.setup.setupState
import io.kotest.matchers.nulls.shouldNotBeNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withTimeout
import com.calypsan.listenup.client.presentation.profile.UserProfileUiState
import com.calypsan.listenup.client.presentation.profile.EditProfileUiState
import com.calypsan.listenup.web.features.profile.fixedEditProfile
import com.calypsan.listenup.web.features.profile.fixedProfile
import com.calypsan.listenup.client.presentation.contributordetail.ContributorBooksUiState
import com.calypsan.listenup.web.features.contributordetail.fixedContributorBooks
import com.calypsan.listenup.web.features.contributordetail.fixedContributorDetail
import com.calypsan.listenup.web.features.contributoredit.fixedContributorEdit
import com.calypsan.listenup.client.presentation.search.SearchUiState
import com.calypsan.listenup.web.features.library.fakeLibrary
import com.calypsan.listenup.web.features.nowplaying.fixedPlayback
import com.calypsan.listenup.web.features.books.fixedMultiSelect
import com.calypsan.listenup.web.features.bulkedit.fixedBulkEdit
import com.calypsan.listenup.client.presentation.bulkedit.BulkEditUiState
import com.calypsan.listenup.web.features.search.fixedSearch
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
import org.w3c.dom.asList
import org.w3c.dom.HTMLDialogElement
import com.calypsan.listenup.web.features.sync.fixedDeadLetters
import com.calypsan.listenup.web.features.sync.fixedSyncIndicator
import com.calypsan.listenup.web.features.shelf.fixedMyShelves
import com.calypsan.listenup.web.features.listeninghistory.fixedListeningHistory
import com.calypsan.listenup.web.features.listeninghistory.fixedBookListening

private const val DESKTOP_WIDTH = 1440

/** A signed-in session. The ids are arbitrary — the gate only ever branches on the state's type. */
private fun authenticated() = AuthState.Authenticated(UserId("u1"), SessionId("s1"))

/**
 * Routers created by [mountGate], disposed together after the spec.
 *
 * `Router`'s constructor attaches a global `popstate` listener, so an undisposed one keeps
 * listening for the rest of the browser run — and this spec builds one per test, one of which
 * asserts on `window.location`. `WebAppRootTest` disposes in a `finally` for the same reason.
 */
private val routers = mutableListOf<Router>()

/** Signed in, the gate mounts the whole shell, and with it the palette's window key listener. */
private val compositions = mutableListOf<Composition>()

private fun mountGate(
    graph: FakeAuthGraph,
    themeMode: Flow<ThemeMode> = flowOf(ThemeMode.SYSTEM),
    inviteCode: String? = null,
    errors: Flow<AppError> = emptyFlow(),
    openLibrarySetup: OpenLibrarySetup = fixedLibrarySetup(setupState()),
    openConnectionHealth: OpenConnectionHealth = fixedConnectionHealth(),
    notice: @Composable () -> Unit = {},
    openLibraryReadiness: OpenLibraryReadiness = fixedLibraryReadiness(),
): HTMLElement {
    val host = document.createElement("div") as HTMLElement
    document.body!!.appendChild(host)
    compositions +=
        renderComposable(root = host) {
            Gate(graph, themeMode, inviteCode, errors, openLibrarySetup, openConnectionHealth, notice, openLibraryReadiness)
        }
    return host
}

/** Signs out from the account menu, as the reader does. */
private suspend fun HTMLElement.chooseSignOut() {
    (querySelector("button[aria-label=Account]") as HTMLElement).click()
    awaitFrame()
    querySelectorAll(".menu-i")
        .asList()
        .filterIsInstance<HTMLElement>()
        .first { "Sign out" in it.textContent.orEmpty() }
        .click()
    awaitFrame()
    awaitFrame()
}

private fun Element.button(label: String): HTMLElement =
    querySelectorAll("button").asList().filterIsInstance<HTMLElement>().first { it.textContent == label }

/** The gate with every destination faked — what [mountGate] renders, and a viewport frame can too. */
@Composable
private fun Gate(
    graph: FakeAuthGraph,
    themeMode: Flow<ThemeMode> = flowOf(ThemeMode.SYSTEM),
    inviteCode: String? = null,
    errors: Flow<AppError> = emptyFlow(),
    openLibrarySetup: OpenLibrarySetup = fixedLibrarySetup(setupState()),
    openConnectionHealth: OpenConnectionHealth = fixedConnectionHealth(),
    notice: @Composable () -> Unit = {},
    openLibraryReadiness: OpenLibraryReadiness = fixedLibraryReadiness(),
) {
    val router = remember { Router().also { routers += it } }
    AuthGate(
        authGraph = graph,
        router = router,
        openLibrarySetup = openLibrarySetup,
        openLibraryReadiness = openLibraryReadiness,
        openConnectionHealth = openConnectionHealth,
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
                openNotificationBell = fixedNotificationBell(),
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
                openPlayback = fixedPlayback(),
                observeIsAdmin = { flowOf(false) },
                observeCurrentUserId = { flowOf(null) },
                observeCurrentUserName = { flowOf(null) },
                observeAvatarFrame = { flowOf(null) },
                coverThemes = NoCoverThemes,
            ),
        observeThemeMode = { themeMode },
        initialInviteCode = inviteCode,
        observeErrors = { errors },
        notice = notice,
    )
}

class AuthGateTest :
    FunSpec({

        afterSpec {
            routers.forEach { it.dispose() }
            routers.clear()
            compositions.forEach { it.dispose() }
            compositions.clear()
        }

        // A signed-in admin whose server was never pointed at anything reaches a shell with an
        // empty library and no control in it that would help.
        test("a server with no folders shows the wizard instead of the app") {
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openLibraryReadiness = fixedLibraryReadiness(MutableStateFlow(LibraryReadiness.NeedsSetup)),
                )

            host.querySelector(".lsetup").shouldNotBeNull()
            host.querySelector(".shell") shouldBe null
        }

        // ⛔ The storage notice used to render beside the gate, outside the app's surface, so it was
        // ADDED to a shell that is already one viewport tall: the whole document scrolled by the
        // notice's height, at every width. Inside the surface it divides the screen with the shell,
        // the way the lapsed-session banner does.
        [PHONE, TABLET, DESKTOP_WIDTH].forEach { width ->
            test("at ${width}px the storage notice and the app share one screen") {
                val frames = ViewportFrames()
                try {
                    val frame =
                        frames.mount(width) {
                            Gate(FakeAuthGraph(authenticated()), notice = { StoreDegradedBanner("A reason.") {} })
                        }
                    awaitFrame()

                    frame.find(".luw > .lapse.is-hint")
                    frame.verticalOverflow() shouldBe 0
                    frame.rect(frame.find(".lapse.is-hint")).bottom shouldBeLessThanOrEqual
                        frame.rect(frame.find(".shell")).top
                    frame.rect(frame.find(".shell")).bottom shouldBe frame.height.toDouble()
                } finally {
                    frames.disposeAll()
                }
            }
        }

        test("a lapsed session keeps the app and says how to get back in") {
            // ⛔ The regression this pins. This branch used to render the ordinary signed-in shell
            // with no banner at all, so a reader whose refresh token died just watched requests
            // fail with nothing on screen explaining why or offering a way back. The shell stays —
            // the library is in OPFS and still reads — but silence was never the right half to keep.
            // The projection is set alongside the auth state deliberately. Production derives
            // `SessionExpired` from this very `AuthState` inside `ConnectionHealthViewModel`, so the
            // two cannot disagree there; teaching this fake to derive it too would mean the harness
            // carried its own copy of that rule and kept these green if the real one broke.
            val host =
                mountGate(
                    FakeAuthGraph(AuthState.SessionLapsed(UserId("u1"))),
                    openLibrarySetup = fixedLibrarySetup(setupState()),
                    openConnectionHealth = fixedConnectionHealth(ConnectionHealthUi.SessionExpired),
                )

            host.querySelector(".shell").shouldNotBeNull()
            val banner = (host.querySelector(".lapse") as? HTMLElement).shouldNotBeNull()
            banner.textContent.orEmpty() shouldContain "Signed out"
            // ⛔ Not the shared copy verbatim — it promises downloads, which this client has none of.
            banner.textContent.orEmpty() shouldNotContain "downloads"
            banner.getAttribute("aria-live") shouldBe "polite"
        }

        test("the banner offers no way to dismiss it, because it is the only way back") {
            // Android's own banner carries this reasoning: a close button removes the reader's sole
            // route to sign-in from an authenticated shell.
            val host =
                mountGate(
                    FakeAuthGraph(AuthState.SessionLapsed(UserId("u1"))),
                    openLibrarySetup = fixedLibrarySetup(setupState()),
                    openConnectionHealth = fixedConnectionHealth(ConnectionHealthUi.SessionExpired),
                )

            val banner = host.querySelector(".lapse") as HTMLElement
            val labels =
                banner
                    .querySelectorAll("button")
                    .asList()
                    .filterIsInstance<HTMLElement>()
                    .map { it.textContent?.trim() }
            labels shouldBe ["Sign in"]
        }

        test("Sign in opens the form over the app rather than replacing it") {
            val host =
                mountGate(
                    FakeAuthGraph(AuthState.SessionLapsed(UserId("u1"))),
                    openLibrarySetup = fixedLibrarySetup(setupState()),
                    openConnectionHealth = fixedConnectionHealth(ConnectionHealthUi.SessionExpired),
                )

            (host.querySelector(".lapse-go") as HTMLElement).click()
            awaitFrame()

            val sheet = (host.querySelector("dialog") as? HTMLDialogElement).shouldNotBeNull()
            host.querySelector("#auth-password").shouldNotBeNull()
            // The app is still underneath — a lapse is not a sign-out.
            host.querySelector(".shell").shouldNotBeNull()

            // ⛔ Closed before this spec ends. `showModal()` makes the whole document inert, and a
            // dialog left open outlives the composition that owns it — it took the command palette's
            // focus specs down with it, which is precisely the leak `ClassContractTest` closes
            // dialogs to avoid.
            sheet.close()
        }

        test("an outdated client says which versions disagree and what it costs") {
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openConnectionHealth =
                        fixedConnectionHealth(ConnectionHealthUi.Outdated("1.2.0", "1.4.0")),
                )

            val banner = (host.querySelector(".lapse") as? HTMLElement).shouldNotBeNull()
            val text = banner.textContent.orEmpty()
            text shouldContain "Update available"
            // ⛔ Both versions, not just one. A reader told only "you are out of date" cannot tell
            // whether the fix is on their side or the server's — and on a self-hosted server it is
            // usually theirs to make.
            text shouldContain "1.2.0"
            text shouldContain "1.4.0"
            text shouldContain "may not sync"
            banner.getAttribute("aria-live") shouldBe "polite"
        }

        test("an outdated client can be dismissed, unlike a lapsed session") {
            // ⛔ The distinction the two banners exist to draw: nothing is broken here, so a reader
            // who has read it once should not keep being told. A lapse has no such button.
            var dismissed = 0
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openConnectionHealth =
                        fixedConnectionHealth(
                            ConnectionHealthUi.Outdated("1.2.0", "1.4.0"),
                            onDismiss = { dismissed++ },
                        ),
                )

            val labels =
                (host.querySelector(".lapse") as HTMLElement)
                    .querySelectorAll("button")
                    .asList()
                    .filterIsInstance<HTMLElement>()
                    .map { it.textContent?.trim() }
            labels shouldBe ["Dismiss"]

            (host.querySelector(".lapse-act") as HTMLElement).click()
            awaitFrame()
            dismissed shouldBe 1
        }

        test("a healthy connection shows no banner at all") {
            val host = mountGate(FakeAuthGraph(authenticated()))

            host.querySelector(".shell").shouldNotBeNull()
            host.querySelector(".lapse") shouldBe null
        }

        test("an authenticated session shows no banner at all") {
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openLibrarySetup = fixedLibrarySetup(setupState()),
                )

            host.querySelector(".lapse") shouldBe null
        }

        test("a server that is already set up goes straight to the app") {
            val host = mountGate(FakeAuthGraph(authenticated()))

            host.querySelector(".shell").shouldNotBeNull()
            host.querySelector(".lsetup") shouldBe null
        }

        // Flashing an empty library at precisely the person about to be told why it is empty.
        test("neither branch renders while readiness is still checking") {
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openLibraryReadiness = fixedLibraryReadiness(MutableStateFlow(LibraryReadiness.Checking)),
                )

            host.querySelector(".lsetup") shouldBe null
            host.querySelector(".shell") shouldBe null
            host.querySelectorAll(".auth-boot").length shouldBe 1
        }

        // Android's `SetupCheckFailedScreen`: an honest failure and the one move that can fix it. When
        // a local library or a lapsed session should open the app instead is the shared ViewModel's
        // rule (AppStartupViewModelTest), not this gate's.
        test("a failed readiness check offers to check again instead of an empty app") {
            var retries = 0
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openLibraryReadiness =
                        fixedLibraryReadiness(MutableStateFlow(LibraryReadiness.CheckFailed), onRetry = { retries++ }),
                )

            host.querySelector(".shell") shouldBe null
            (host.querySelector(".setup-check-retry") as HTMLElement).click()

            retries shouldBe 1
        }

        // The wizard asks the server again itself. Its failure used to leave Android on a spinner
        // forever; here, as there, it is the same honest failure with a retry.
        test("the wizard's own failed check offers to check again, wired to the wizard") {
            var retries = 0
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openLibraryReadiness = fixedLibraryReadiness(MutableStateFlow(LibraryReadiness.NeedsSetup)),
                    openLibrarySetup =
                        fixedLibrarySetup(LibrarySetupUiState.CheckFailed(InternalError()), onRetry = { retries++ }),
                )

            host.querySelector(".lsetup") shouldBe null
            (host.querySelector(".setup-check-retry") as HTMLElement).click()

            retries shouldBe 1
        }

        test("a wizard that finds nothing to set up hands back to readiness") {
            val readiness = MutableStateFlow<LibraryReadiness>(LibraryReadiness.NeedsSetup)
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openLibraryReadiness =
                        fixedLibraryReadiness(readiness, onSetupComplete = { readiness.value = LibraryReadiness.Ready }),
                    openLibrarySetup = fixedLibrarySetup(LibrarySetupUiState.NotNeeded),
                )

            withTimeout(RECOMPOSE_TIMEOUT_MS) {
                while (host.querySelector(".shell") == null) delay(10)
            }
        }

        // ⛔ The wizard stays on its picker when setup succeeds — its last act is to start the scan and
        // emit the one-shot. The event is what tells readiness setup is done.
        test("finishing setup tells readiness, which then opens the app") {
            val finished = MutableSharedFlow<LibrarySetupNavAction>(replay = 1)
            finished.tryEmit(LibrarySetupNavAction.Finished)
            val readiness = MutableStateFlow<LibraryReadiness>(LibraryReadiness.NeedsSetup)
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openLibraryReadiness =
                        fixedLibraryReadiness(readiness, onSetupComplete = { readiness.value = LibraryReadiness.Ready }),
                    openLibrarySetup = fixedLibrarySetup(setupState(), navActions = finished),
                )

            withTimeout(RECOMPOSE_TIMEOUT_MS) {
                while (host.querySelector(".shell") == null) delay(10)
            }
            host.querySelector(".lsetup") shouldBe null
        }

        test("the first scan holds the app on Building your library, with Continue once it stalls") {
            var continued = 0
            val readiness = MutableStateFlow<LibraryReadiness>(LibraryReadiness.Populating(progress = null))
            val host =
                mountGate(
                    FakeAuthGraph(authenticated()),
                    openLibraryReadiness =
                        fixedLibraryReadiness(readiness, onContinueToPartialLibrary = { continued++ }),
                )

            host.querySelector(".shell") shouldBe null
            host.textContent.orEmpty() shouldContain "Building your library"
            host.querySelector(".populating-continue") shouldBe null

            readiness.value = LibraryReadiness.Populating(progress = null, stalled = true)
            val go =
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    var found: HTMLElement? = null
                    while (found == null) {
                        found = host.querySelector(".populating-continue") as? HTMLElement
                        if (found == null) delay(10)
                    }
                    found
                }
            go.click()

            continued shouldBe 1
        }

        // ⛔ The re-auth wall. A plain-http reload into a lapsed session could not check the library,
        // and the gate used to keep that stale failure through the sign-in that revived the session:
        // "Couldn't check library setup" in front of a reader who had just signed in. Readiness is now
        // the shared ViewModel's, opened ONCE by a branch that stays mounted across the sign-in — so
        // it sees the transition and re-checks, and the gate renders its new answer.
        test("signing back in from a lapsed session reaches the shell, not the setup wall") {
            var opened = 0
            val readiness = MutableStateFlow<LibraryReadiness>(LibraryReadiness.Ready)
            val graph = FakeAuthGraph(AuthState.SessionLapsed(UserId("u1")))
            val host =
                mountGate(
                    graph,
                    openLibraryReadiness = {
                        opened++
                        fixedLibraryReadiness(readiness)()
                    },
                    openConnectionHealth = fixedConnectionHealth(ConnectionHealthUi.SessionExpired),
                )
            withTimeout(RECOMPOSE_TIMEOUT_MS) {
                while (host.querySelector(".shell") == null) delay(10)
            }

            // Signing in: the ViewModel re-runs its provisional check, then answers Ready.
            graph.state.value = authenticated()
            readiness.value = LibraryReadiness.Checking
            withTimeout(RECOMPOSE_TIMEOUT_MS) {
                while (host.querySelector(".auth-boot") == null) delay(10)
            }
            readiness.value = LibraryReadiness.Ready
            withTimeout(RECOMPOSE_TIMEOUT_MS) {
                while (host.querySelector(".shell") == null) delay(10)
            }

            host.querySelector(".setup-check-retry") shouldBe null
            host.textContent.orEmpty() shouldNotContain "Couldn't check library setup"
            opened shouldBe 1
        }

        test("initializing shows the boot surface, never a login form") {
            // Flashing a sign-in form at a user who has a perfectly good stored session is the
            // single most visible way this gate can lie.
            val host = mountGate(FakeAuthGraph(AuthState.Initializing))

            host.querySelectorAll(".auth-boot").length shouldBe 1
            host.querySelectorAll(".f-input").length shouldBe 0
        }

        test("checking the server also shows the boot surface") {
            val host = mountGate(FakeAuthGraph(AuthState.CheckingServer))

            host.querySelectorAll(".auth-boot").length shouldBe 1
        }

        test("an unreachable state is inert rather than fatal") {
            // NeedsServerUrl cannot happen on web — main() seeds the URL from the page origin
            // before mounting. It still must not throw or render an empty page.
            val host = mountGate(FakeAuthGraph(AuthState.NeedsServerUrl))

            host.querySelectorAll(".auth-boot").length shouldBe 1
        }

        test("a server with no users asks for the first admin") {
            val host = mountGate(FakeAuthGraph(AuthState.NeedsSetup))

            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "admin"
            host.querySelectorAll("#auth-confirm").length shouldBe 1
        }

        test("needing a login shows sign in") {
            val host = mountGate(FakeAuthGraph(AuthState.NeedsLogin()))

            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Sign in"
        }

        test("the create-account link follows the server's registration setting") {
            // Named rather than counted. The sign-in footer also carries recovery and the
            // invite redeem link, both offered whatever the server says about new accounts, so a
            // link COUNT answers a different question than the one this test is asking.
            val closed = mountGate(FakeAuthGraph(AuthState.NeedsLogin(openRegistration = false)))
            val open = mountGate(FakeAuthGraph(AuthState.NeedsLogin(openRegistration = true)))

            closed.textContent.orEmpty() shouldNotContain "Create account"
            open.textContent.orEmpty() shouldContain "Create account"
        }

        test("choosing create account swaps the form without touching the URL") {
            // Register is a sub-state of NeedsLogin, not a route: no /register entry means Back
            // leaves the app rather than unwinding a form.
            val before = window.location.pathname
            val host = mountGate(FakeAuthGraph(AuthState.NeedsLogin(openRegistration = true)))

            host.linkNamed("Create account").click()
            awaitFrame()

            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Create"
            window.location.pathname shouldBe before
        }

        test("choosing forgot password swaps the form without touching the URL") {
            // Same rule as register: a sub-state of NeedsLogin, not a route. "I forgot my
            // password" is not a place, and a URL for it would be a second source of truth for a
            // question only AuthState can answer.
            val before = window.location.pathname
            val host = mountGate(FakeAuthGraph(AuthState.NeedsLogin()))

            (host.querySelector(".auth-aside .lnk") as HTMLElement).click()
            awaitFrame()

            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Reset"
            window.location.pathname shouldBe before
        }

        test("the reset flow reaches the shared ViewModel with the address typed into it") {
            // The wiring nothing else covers: the panel is proved to call its callback and the
            // ViewModel is proved to open a request, but a session wired to the wrong function
            // would leave both green and the screen inert.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            val host = mountGate(graph)

            (host.querySelector(".auth-aside .lnk") as HTMLElement).click()
            awaitFrame()
            val input = host.querySelector("#auth-reset-email") as HTMLInputElement
            input.value = "ada@example.com"
            input.dispatchEvent(Event("input", EventInit(bubbles = true)))
            (host.querySelector("button[type=submit]") as HTMLElement).click()

            graph.resetRequestedFor shouldBe "ada@example.com"
        }

        test("arriving with an invite code opens the claim pane and looks it up") {
            // The whole point of the URL entry: someone who followed an invite link lands on
            // "X invited you to Y", not on a field asking them to retype what they just clicked.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            val host = mountGate(graph, inviteCode = "TREEHOUSE-42")
            awaitFrame()

            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Join"
            graph.invitesLookedUp shouldBe ["TREEHOUSE-42"]
        }

        test("an arriving code is looked up once, not on every recomposition") {
            // The lookup is a network call keyed on the code. Unkeyed it would re-fire on any
            // recomposition of the branch and ask the server the same question repeatedly.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            mountGate(graph, inviteCode = "TREEHOUSE-42")
            awaitFrame()
            awaitFrame()

            graph.invitesLookedUp shouldBe ["TREEHOUSE-42"]
        }

        test("with no code the gate opens on sign in, not on the claim pane") {
            val host = mountGate(FakeAuthGraph(AuthState.NeedsLogin()))
            awaitFrame()

            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Sign in"
        }

        test("the redeem link opens the claim pane with nothing looked up") {
            // The manual path: told a code rather than sent a link. Nothing to look up until it
            // is typed, so a lookup here would be a call with no code behind it.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            val host = mountGate(graph)

            host.linkNamed("Redeem it").click()
            awaitFrame()

            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Join"
            graph.invitesLookedUp shouldBe []
        }

        test("leaving NeedsLogin clears the claim sub-state, and tears its ViewModel down") {
            // The code is one-shot. This caught the real bug: held as a plain parameter, a code
            // redeemed minutes ago re-opened the claim pane every single time the reader came
            // back to sign-in — the branch remembers which pane it is on, but it re-derives the
            // OPENING pane each time it remounts, and the parameter was still sitting there.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            val host = mountGate(graph, inviteCode = "TREEHOUSE-42")
            awaitFrame()

            graph.state.value = AuthState.Authenticated(UserId("u1"), SessionId("s1"))
            awaitFrame()
            graph.state.value = AuthState.NeedsLogin()
            awaitFrame()

            graph.closed shouldContain "invite"
            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Sign in"
        }

        test("leaving NeedsLogin clears the register sub-state") {
            // Otherwise signing out later would drop the user straight back onto a registration
            // form they abandoned minutes ago.
            val graph = FakeAuthGraph(AuthState.NeedsLogin(openRegistration = true))
            val host = mountGate(graph)
            host.linkNamed("Create account").click()
            awaitFrame()

            graph.state.value = AuthState.Authenticated(UserId("u1"), SessionId("s1"))
            awaitFrame()
            graph.state.value = AuthState.NeedsLogin(openRegistration = true)
            awaitFrame()

            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Sign in"
        }

        test("leaving NeedsLogin clears the reset sub-state, and tears its ViewModel down") {
            // The reset ViewModel holds a status stream AND a poll loop that never stops on its
            // own while awaiting approval. Abandoning it un-closed would leave both running for
            // the life of the tab, on a ticket nobody is watching.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            val host = mountGate(graph)
            (host.querySelector(".auth-aside .lnk") as HTMLElement).click()
            awaitFrame()

            graph.state.value = AuthState.Authenticated(UserId("u1"), SessionId("s1"))
            awaitFrame()
            graph.state.value = AuthState.NeedsLogin()
            awaitFrame()

            graph.closed shouldContain "forgot"
            (host.querySelector(".page-t") as HTMLElement).textContent.orEmpty() shouldContain "Sign in"
        }

        test("pending approval shows the waiting room with the registered email") {
            val host = mountGate(FakeAuthGraph(AuthState.PendingApproval(UserId("u1"), "ada@example.com")))

            host.textContent.orEmpty() shouldContain "ada@example.com"
        }

        test("authenticating renders the shell") {
            val host = mountGate(FakeAuthGraph(AuthState.Authenticated(UserId("u1"), SessionId("s1"))))

            host.querySelectorAll(".shell").length shouldBe 1
            host.querySelectorAll(".auth").length shouldBe 0
        }

        test("a lapsed session keeps the shell rather than walling the user out") {
            // Matches ListenUpNavigation.kt's shell branch. The dedicated
            // re-auth affordance is deferred on every platform — see AuthState.SessionLapsed.
            val host = mountGate(FakeAuthGraph(AuthState.SessionLapsed(UserId("u1"))))

            host.querySelectorAll(".shell").length shouldBe 1
        }

        test("signing out asks nothing when nothing would be lost") {
            val graph = FakeAuthGraph(authenticated())
            val host = mountGate(graph)

            host.chooseSignOut()

            graph.signOutCalls shouldBe 1
            host.querySelector("dialog.dlg") shouldBe null
        }

        test("while it is at work it says so, over a page that can't be changed any more") {
            val graph = FakeAuthGraph(authenticated())
            val answer = CompletableDeferred<Unit>()
            graph.signOutAnswer = answer
            val host = mountGate(graph)

            host.chooseSignOut()

            val wait = host.querySelector("dialog.dlg").shouldNotBeNull()
            wait.matches(":modal") shouldBe true
            wait.querySelector(".dlg-t")?.textContent shouldBe "Signing out…"
            wait.contains(document.activeElement) shouldBe true

            answer.complete(Unit)
            awaitFrame()
            awaitFrame()
            graph.signOutCalls shouldBe 1
            host.querySelector("dialog.dlg") shouldBe null
        }

        test("changes that can't be sent are asked about before they are lost, and Cancel keeps everything") {
            val graph = FakeAuthGraph(authenticated())
            graph.hasUnsent = true
            val host = mountGate(graph)

            host.chooseSignOut()

            val question = host.querySelector("dialog.dlg").shouldNotBeNull()
            question.querySelector(".dlg-t")?.textContent shouldBe "Sign out anyway?"
            question.textContent.orEmpty() shouldContain
                "Some of your changes haven’t reached your server yet. Signing out now loses them."
            (document.activeElement as HTMLElement).textContent shouldBe "Cancel"

            question.button("Cancel").click()
            awaitFrame()
            host.querySelector("dialog.dlg") shouldBe null
            graph.signOutCalls shouldBe 0
            host.querySelectorAll(".shell").length shouldBe 1
        }

        test("Sign out anyway always signs out, once, and holds still until it has") {
            val graph = FakeAuthGraph(authenticated())
            graph.hasUnsent = true
            val host = mountGate(graph)
            host.chooseSignOut()
            val answer = CompletableDeferred<Unit>()
            graph.signOutAnswer = answer
            val question = host.querySelector("dialog.dlg").shouldNotBeNull()

            question.button("Sign out anyway").click()
            awaitFrame()
            question.button("Sign out anyway").click()
            question.button("Cancel").click()
            awaitFrame()
            host.querySelectorAll("dialog.dlg").length shouldBe 1
            host.querySelector(".dlg-t")?.textContent shouldBe "Signing out…"

            answer.complete(Unit)
            awaitFrame()
            awaitFrame()
            graph.signOutCalls shouldBe 1
            host.querySelector("dialog.dlg") shouldBe null
        }

        test("the surface wrapper is applied exactly once") {
            // WebAppSurface moved up to the gate; if WebAppRoot still applied its own, the
            // authenticated branch would nest .luw inside .luw and the sheet's scoping would
            // silently double up.
            val host = mountGate(FakeAuthGraph(AuthState.Authenticated(UserId("u1"), SessionId("s1"))))

            host.querySelectorAll(".luw").length shouldBe 1
        }

        test("the gate resolves auth state on mount") {
            val graph = FakeAuthGraph(AuthState.Initializing)
            mountGate(graph)
            // LaunchedEffect is scheduled, not synchronous with the first composition.
            awaitFrame()

            graph.initializeCalls shouldBe 1
        }

        test("the gate does not resolve auth state again when it is already resolved") {
            // A first visit seeds the server URL from the page origin before the gate mounts, and
            // seeding already probes the server. Resolving again sends the state back through
            // CheckingServer, so the sign-in form flashes to "Checking your session…" and back.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            mountGate(graph)
            awaitFrame()

            graph.initializeCalls shouldBe 0
        }

        test("entering sign-in re-reads whether registration is open") {
            // The flag is cached in AuthState from whenever it was last read. An admin who turns
            // registration on should not have to wait for a reader to reload the tab before the
            // "Create account" link appears — OnboardingNavigation.kt's sign-in refreshes for the same reason.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            mountGate(graph)
            awaitFrame()

            graph.refreshOpenRegistrationCalls shouldBe 1
        }

        test("an error emitted anywhere reaches the reader") {
            // The link nothing else covers, and the reason this exists at all: 96 `errorBus.emit`
            // calls across the shared ViewModels fed a bus that NOTHING on web subscribed to, so
            // every failure the shared layer reported was silent in a browser. ToastQueue is
            // proved on its own and the sheet styles `.toast`; only this proves they are joined.
            val errors = MutableSharedFlow<AppError>(extraBufferCapacity = 4)
            val host = mountGate(FakeAuthGraph(AuthState.NeedsLogin()), errors = errors)
            awaitFrame()

            errors.tryEmit(TransportError.NetworkUnavailable())
            awaitFrame()

            (host.querySelector(".toast") as HTMLElement)
                .textContent
                .orEmpty() shouldContain "No internet connection."
        }

        test("a delete refused because of a shared folder is left to its own dialog; the next error still shows") {
            val errors = MutableSharedFlow<AppError>(extraBufferCapacity = 4)
            val host = mountGate(FakeAuthGraph(AuthState.NeedsLogin()), errors = errors)
            awaitFrame()

            errors.tryEmit(BookError.FolderNotExclusive(otherBookId = "b-2", otherBookTitle = "Joyland"))
            errors.tryEmit(InternalError(correlationId = "1a2b3c4d-5e6f"))
            awaitFrame()

            host.querySelectorAll(".toast").asList().map { it.textContent } shouldBe
                ["Something went wrong on the server. Reference 1a2b3c4d."]
        }

        test("errors reach the reader on the signed-out screens too") {
            // Where it matters most: someone who cannot sign in is driven by shared ViewModels
            // that report through the same bus, and a toast layer living inside the shell would
            // drop exactly those.
            val errors = MutableSharedFlow<AppError>(extraBufferCapacity = 4)
            val host =
                mountGate(
                    FakeAuthGraph(AuthState.PendingApproval(UserId("u1"), "ada@example.com")),
                    errors = errors,
                )
            awaitFrame()

            errors.tryEmit(AuthError.RateLimited(retryAfterSeconds = 30))
            awaitFrame()

            (host.querySelector(".toast") as HTMLElement)
                .textContent
                .orEmpty() shouldContain "Try again in 30s."
        }

        test("a closed screen tears its ViewModel down") {
            // Every visited screen would otherwise leave its flows collecting for the life of
            // the tab — the browser has no ViewModelStore owner to do it for us.
            val graph = FakeAuthGraph(AuthState.NeedsLogin())
            mountGate(graph)

            graph.state.value = AuthState.Authenticated(UserId("u1"), SessionId("s1"))
            // Disposal rides the recomposition that swaps the branch out.
            awaitFrame()

            graph.closed shouldBe ["login"]
        }
        test("the reader's theme reaches the document, from the gate up") {
            // The link nothing else covers. `shouldUseDarkTheme` and `applyTheme` are proved on
            // their own, and the Settings page is proved to report a chosen mode — but a
            // ThemeEffect that was never mounted, or a flow nothing collected, would leave every
            // one of those green while the page stayed stubbornly light.
            document.documentElement?.removeAttribute("data-theme")

            mountGate(FakeAuthGraph(AuthState.NeedsLogin()), themeMode = flowOf(ThemeMode.DARK))
            awaitFrame()

            document.documentElement?.getAttribute("data-theme") shouldBe "dark"
        }

        test("dark applies on the sign-in screen, not only inside the shell") {
            // Deliberately asserted against NeedsLogin: a ThemeEffect placed inside the
            // authenticated branch would pass every other spec and still flash a white sign-in
            // screen at someone who chose dark.
            document.documentElement?.removeAttribute("data-theme")

            val host = mountGate(FakeAuthGraph(AuthState.NeedsLogin()), themeMode = flowOf(ThemeMode.DARK))
            awaitFrame()

            host.textContent.orEmpty() shouldContain "Sign in"
            document.documentElement?.getAttribute("data-theme") shouldBe "dark"
        }

        test("choosing light takes the attribute back off again") {
            document.documentElement?.setAttribute("data-theme", "dark")

            mountGate(FakeAuthGraph(AuthState.NeedsLogin()), themeMode = flowOf(ThemeMode.LIGHT))
            awaitFrame()

            document.documentElement?.hasAttribute("data-theme") shouldBe false
        }

        test("the theme index.html painted stands until the reader's mode arrives") {
            // index.html seeds `data-theme` before first paint. The gate's own starting guess
            // (SYSTEM) must not overwrite it in the moment before the stored mode is read: on a
            // dark OS with Light chosen, or the reverse, that guess is exactly the flash the seed
            // exists to prevent.
            document.documentElement?.setAttribute("data-theme", "dark")

            mountGate(FakeAuthGraph(AuthState.NeedsLogin()), themeMode = MutableSharedFlow())
            awaitFrame()

            document.documentElement?.getAttribute("data-theme") shouldBe "dark"
            document.documentElement?.removeAttribute("data-theme")
        }

        test("a later change reaches the document too, not just the first value") {
            // A `LaunchedEffect(Unit)` that read one value and stopped would pass the specs above
            // and leave the switcher dead after its first use.
            document.documentElement?.removeAttribute("data-theme")
            val modes = MutableStateFlow(ThemeMode.LIGHT)

            mountGate(FakeAuthGraph(AuthState.NeedsLogin()), themeMode = modes)
            awaitFrame()
            document.documentElement?.hasAttribute("data-theme") shouldBe false

            modes.value = ThemeMode.DARK
            awaitFrame()

            document.documentElement?.getAttribute("data-theme") shouldBe "dark"
        }
    })

/** Resolves after the next animation frame — when a scheduled recomposition has applied. */
private suspend fun awaitFrame() {
    suspendCoroutine { continuation ->
        window.requestAnimationFrame { window.requestAnimationFrame { continuation.resume(Unit) } }
    }
}

/**
 * The footer link with exactly this text.
 *
 * Sign-in's footer now carries three links, so a positional or count-based selector answers a
 * different question than the caller is asking — and does it silently, by picking the wrong one.
 */
private fun HTMLElement.linkNamed(text: String): HTMLElement {
    val links = querySelectorAll(".lnk")
    for (i in 0 until links.length) {
        val link = links.item(i) as? HTMLElement ?: continue
        if (link.textContent?.trim() == text) return link
    }
    error("no link named \"$text\"")
}
