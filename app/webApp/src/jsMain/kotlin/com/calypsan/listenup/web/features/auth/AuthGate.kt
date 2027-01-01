package com.calypsan.listenup.web.features.auth

import com.calypsan.listenup.client.presentation.auth.SignOutStep
import com.calypsan.listenup.web.design.ConfirmDialog
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.nav.rememberSession
import com.calypsan.listenup.web.WebGraph
import com.calypsan.listenup.web.features.admin.OpenAdmin
import com.calypsan.listenup.web.features.devices.OpenDevices
import com.calypsan.listenup.web.features.hardcover.OpenBookHardcover
import com.calypsan.listenup.web.features.hardcover.OpenHardcover
import com.calypsan.listenup.web.features.hardcover.OpenHardcoverMatch
import com.calypsan.listenup.web.features.settings.OpenSettings
import com.calypsan.listenup.web.features.settings.watchSystemTheme
import com.calypsan.listenup.web.features.settings.systemPrefersDark
import com.calypsan.listenup.web.features.settings.shouldUseDarkTheme
import com.calypsan.listenup.web.features.settings.applyTheme
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.api.error.surfacedLogLine
import io.github.oshai.kotlinlogging.KotlinLogging
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.web.WebAppRoot
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.web.design.LocalToastQueue
import com.calypsan.listenup.web.design.ToastHost
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.design.ToastTone
import com.calypsan.listenup.web.design.WebAppSurface
import com.calypsan.listenup.web.design.toastText
import com.calypsan.listenup.web.features.bookdetail.OpenBookDetail
import com.calypsan.listenup.web.features.bookedit.OpenBookEdit
import com.calypsan.listenup.web.features.chaptereditor.OpenChapterEditor
import com.calypsan.listenup.web.features.books.OpenMultiSelect
import com.calypsan.listenup.web.features.bulkedit.OpenBulkEdit
import com.calypsan.listenup.web.features.browse.OpenBrowseFacet
import com.calypsan.listenup.web.features.browse.OpenGenreDestination
import com.calypsan.listenup.web.features.readers.OpenBookReaders
import com.calypsan.listenup.web.features.ratings.OpenBookRatings
import com.calypsan.listenup.web.features.sync.OpenDeadLetters
import com.calypsan.listenup.web.features.search.OpenSeeAll
import com.calypsan.listenup.web.features.match.MatchDetailsGraph
import com.calypsan.listenup.web.features.contributordetail.OpenContributorBooks
import com.calypsan.listenup.web.features.licences.OpenLicences
import com.calypsan.listenup.web.features.contributordetail.OpenContributorDetail
import com.calypsan.listenup.web.features.contributoredit.OpenContributorEdit
import com.calypsan.listenup.web.features.notifications.OpenNotificationBell
import com.calypsan.listenup.web.features.notifications.OpenNotificationPrefs
import com.calypsan.listenup.web.features.notifications.OpenNotifications
import com.calypsan.listenup.web.features.setup.LibrarySetupPage
import com.calypsan.listenup.web.features.setup.OpenLibraryReadiness
import com.calypsan.listenup.web.features.setup.OpenLibrarySetup
import com.calypsan.listenup.client.domain.model.ScanProgressState
import com.calypsan.listenup.client.presentation.setup.LibrarySetupUiState
import com.calypsan.listenup.client.presentation.startup.LibraryReadiness
import org.jetbrains.compose.web.dom.P
import com.calypsan.listenup.web.features.profile.OpenEditProfile
import com.calypsan.listenup.web.features.profile.OpenProfile
import com.calypsan.listenup.web.features.seriesdetail.OpenSeriesDetail
import com.calypsan.listenup.web.features.seriesedit.OpenSeriesEdit
import com.calypsan.listenup.web.features.library.OpenLibrary
import com.calypsan.listenup.web.features.discover.OpenDiscover
import com.calypsan.listenup.web.features.home.OpenHome
import com.calypsan.listenup.web.features.shelf.OpenShelfDetail
import com.calypsan.listenup.web.features.shelf.OpenShelfEdit
import com.calypsan.listenup.web.features.search.OpenSearch
import com.calypsan.listenup.web.nav.Router
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Text
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.features.admin.AdminSessions

private val logger = KotlinLogging.logger("com.calypsan.listenup.web.features.auth.AuthGate")

/**
 * The root of the ListenUp web body: `AuthState` decides whether the reader sees an auth screen or
 * the app.
 *
 * Auth screens have no URL. `AuthState` is already the sole navigation driver on Android and iOS,
 * and giving these screens routes would make the URL a second source of truth for the same
 * question. The concrete payoff is that [router] stays mounted underneath holding whatever the
 * reader asked for — so `/book/123` opened while signed out renders for real the moment login
 * succeeds, with no `?next=` plumbing and no dead `/login` entry in browser history.
 *
 * [WebAppSurface] lives here rather than in [WebAppRoot] because every branch needs it and only
 * one of them is the shell.
 *
 * [notice] is a banner about the whole app, whichever branch shows — the degraded-storage notice.
 * It renders inside the surface, above the branch, so beside the shell it takes a share of the one
 * viewport rather than being added on top of it and scrolling the document.
 */
@Composable
fun AuthGate(
    authGraph: AuthGraph,
    router: Router,
    graph: WebGraph,
    openLibrarySetup: OpenLibrarySetup,
    openLibraryReadiness: OpenLibraryReadiness,
    openConnectionHealth: OpenConnectionHealth,
    observeThemeMode: () -> Flow<ThemeMode>,
    initialInviteCode: String? = null,
    observeErrors: () -> Flow<AppError>,
    notice: @Composable () -> Unit = {},
) {
    val authState by authGraph.authState.collectAsState()
    var pendingInviteCode by remember { mutableStateOf(initialInviteCode) }

    // Above the auth branch, not inside the shell: someone who prefers dark should get it on the
    // sign-in screen too, and a theme that only arrives after login is a flash of the wrong one.
    ThemeEffect(observeThemeMode)

    // Same reasoning, and the same level: a failed sign-in, a rate limit, a server that cannot be
    // reached — those are all emitted by shared ViewModels the signed-out screens drive, so a
    // toast layer that only existed inside the shell would drop exactly the errors a reader who
    // cannot get in most needs to see.
    val toasts = remember { ToastQueue() }
    LaunchedEffect(Unit) {
        observeErrors().collect { error ->
            // The toast is for the reader; the line is for whoever has to find out why, and only
            // the per-instance debugInfo says that. WARN, so it reaches the recent log.
            logger.warn { error.surfacedLogLine() }
            // The delete dialog says this one itself, naming the book in the way.
            if (error !is BookError.FolderNotExclusive) toasts.show(error.toastText(), ToastTone.Failure)
        }
    }

    LaunchedEffect(Unit) {
        // A failed probe must not take the page down with it. Same reasoning as the server-URL
        // seed in Main.kt: rendering is downstream of this, so an escaping exception is a white
        // page with a console stacktrace — the worst possible way to report "we could not work
        // out whether you are signed in", a condition a reload or a manual sign-in can fix.
        //
        // Only while nothing has resolved it yet. A first visit seeds the server URL from the page
        // origin before this mounts, and seeding already probes the server; resolving again sends
        // the state back through CheckingServer, flashing the sign-in form to the boot screen.
        if (authGraph.authState.value != AuthState.Initializing) return@LaunchedEffect
        try {
            authGraph.initialize()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            console.warn("Failed to resolve auth state: ${e.message}")
        }
    }

    WebAppSurface {
        notice()
        // A modal dialog shows the toasts inside itself: outside it, they would be inert.
        CompositionLocalProvider(LocalToastQueue provides toasts) {
            when (val state = authState) {
                AuthState.Initializing,
                AuthState.CheckingServer,
                // Unreachable on web — main() seeds the server URL from the page origin before the
                // composition mounts. Rendered as the boot surface rather than thrown on: an
                // unreachable state should be inert, not fatal.
                AuthState.NeedsServerUrl,
                -> {
                    AuthBoot()
                }

                AuthState.NeedsSetup -> {
                    SetupBranch(authGraph)
                }

                is AuthState.NeedsLogin -> {
                    // One-shot, and held ABOVE the branch so it survives the branch but not its own
                    // use. Read straight from the parameter, a code redeemed minutes ago would
                    // re-open the claim pane every time the reader came back to sign-in — the branch
                    // remembers its pane, but it re-derives the opening one each time it remounts.
                    LoginBranch(
                        authGraph = authGraph,
                        openRegistration = state.openRegistration,
                        initialInviteCode = pendingInviteCode,
                        onInviteConsumed = { pendingInviteCode = null },
                    )
                }

                is AuthState.PendingApproval -> {
                    PendingApprovalBranch(authGraph, state.userId.value, state.email)
                }

                // ⛔ SessionLapsed rides with Authenticated because the shell still works — the library
                // is in OPFS and reads, and an already-loaded book keeps playing. What it does NOT get
                // to do is stay silent: this branch used to render the ordinary signed-in shell with no
                // banner and no way back, so a reader whose refresh token died just watched requests
                // fail. (The comment that stood here claimed the affordance was "deferred on every
                // platform". It was not: Android ships a non-dismissible ConnectionHealthBanner and iOS
                // a SessionLapsedBanner with a re-auth sheet. Web was alone in having nothing.)
                is AuthState.Authenticated,
                is AuthState.SessionLapsed,
                -> {
                    // ⛔ The projection decides, not `state`. `ConnectionHealthStore` derives its
                    // SessionExpired from this very flow, so reading both would show two banners for
                    // one expired session — and the projection additionally carries the version-
                    // mismatch hint, which nothing on web could surface before.
                    val health = rememberSession { openConnectionHealth() }
                    val signingOut = authGraph.signingOut
                    val signOutStep by signingOut.step.collectAsState()
                    ConnectionHealthBanner(
                        state = health.state.collectAsState().value,
                        authGraph = authGraph,
                        onDismissOutdated = health.onDismiss,
                    )
                    LibraryReadinessGate(openLibraryReadiness, openLibrarySetup) {
                        WebAppRoot(
                            router = router,
                            graph = graph,
                            // A confirmed bulk action is exactly the kind of thing a toast is for:
                            // the change is real, it happened off-screen, and the number is the
                            // part the reader cannot check for themselves.
                            onToast = { message -> toasts.show(message, ToastTone.Notice) },
                            onActionToast = toasts::showAction,
                            onSignOut = signingOut::start,
                        )
                    }
                    // Over the whole page until it is done: what changes meanwhile the server would never hear of.
                    ModalDialog(open = signOutStep.isBusy, title = "Signing out…", onDismiss = {}) {}
                    ConfirmDialog(
                        open = signOutStep == SignOutStep.Asking,
                        title = "Sign out anyway?",
                        body = "Some of your changes haven’t reached your server yet. Signing out now loses them.",
                        confirmLabel = "Sign out anyway",
                        onConfirm = signingOut::goAhead,
                        onDismiss = signingOut::cancel,
                    )
                }
            }
        }

        // Last inside the surface, so it paints over whichever branch is showing.
        ToastHost(toasts)
    }
}

@Composable
private fun SetupBranch(authGraph: AuthGraph) {
    val session = rememberSession { authGraph.openSetup() }

    AuthLayout(
        title = "Create admin account",
        subtitle = "Set up your ListenUp server by creating the first admin account.",
        badge = "Server administrator",
    ) {
        SetupForm(state = session.state.collectAsState().value, onSubmit = session.submit)
    }
}

/**
 * Holds back the app until the library is safe to show — the shared `LibraryReadiness`, the same
 * sealed answer Android's and iOS's startup gates switch on.
 *
 * It used to be derived here from the setup wizard's own state plus a local-library probe and the
 * session phase, a five-arm `when` over three flags. That copy went stale: a reader who reloaded into
 * a lapsed session, had the probe fail, and signed back in from the banner kept the stale failure
 * and met "Couldn't check library setup". `AppStartupViewModel` owns the whole rule — local-first
 * resolve, the bounded check, the offline and lapsed-session fallbacks, the re-check after re-auth —
 * and this gate only renders it.
 *
 * Opened by the signed-in branch, which stays mounted across `SessionLapsed` → `Authenticated`, so
 * the ViewModel lives through the sign-in that should re-run its check.
 */
@Composable
private fun LibraryReadinessGate(
    openLibraryReadiness: OpenLibraryReadiness,
    openLibrarySetup: OpenLibrarySetup,
    content: @Composable () -> Unit,
) {
    val session = rememberSession { openLibraryReadiness() }

    when (val readiness = session.readiness.collectAsState().value) {
        // Showing the app before the answer arrives would flash an empty library at precisely the
        // person who is about to be told why it is empty.
        LibraryReadiness.Checking -> AuthBoot()

        LibraryReadiness.CheckFailed -> SetupCheckFailed(onRetry = session.onRetry)

        LibraryReadiness.NeedsSetup -> LibrarySetupWizard(openLibrarySetup, onFinished = session.onSetupComplete)

        is LibraryReadiness.Populating -> LibraryPopulating(readiness, onContinue = session.onContinueToPartialLibrary)

        LibraryReadiness.Ready -> content()
    }
}

/**
 * The folder wizard, for a server with no audiobook folders.
 *
 * ⛔ **Done is the `Finished` event, not a state.** The wizard stays on its picker when
 * `completeSetup` succeeds — its last act is to start the scan and emit the one-shot — so [onFinished]
 * is what moves readiness on. A wizard whose own check finds nothing to set up is done too.
 */
@Composable
private fun LibrarySetupWizard(
    openLibrarySetup: OpenLibrarySetup,
    onFinished: () -> Unit,
) {
    val session = rememberSession { openLibrarySetup() }
    LaunchedEffect(session) {
        session.navActions.collect { onFinished() }
    }

    when (val state = session.state.collectAsState().value) {
        LibrarySetupUiState.Checking -> {
            AuthBoot()
        }

        is LibrarySetupUiState.CheckFailed -> {
            SetupCheckFailed(onRetry = session.onRetry)
        }

        LibrarySetupUiState.NotNeeded -> {
            LaunchedEffect(Unit) { onFinished() }
            AuthBoot()
        }

        is LibrarySetupUiState.Browsing -> {
            LibrarySetupPage(
                state = state,
                onOpenFolder = session.onOpenFolder,
                onNavigateUp = session.onNavigateUp,
                onToggleFolder = session.onToggleFolder,
                onComplete = session.onComplete,
                onDismissError = session.onDismissError,
                onSelectFolder = session.onSelectFolder,
                onClearSelection = session.onClearSelection,
            )
        }
    }
}

/**
 * The server could not say whether setup is needed, and nothing local can stand in for it.
 *
 * Android's `SetupCheckFailedScreen`, in the sign-in screens' layout: an honest failure with the
 * one move that can fix it, rather than an empty app that looks like a library with no books.
 */
@Composable
private fun SetupCheckFailed(onRetry: () -> Unit) {
    AuthLayout(
        title = "Couldn't check library setup",
        subtitle = "We couldn't reach your server to check your library setup. Check your connection and try again.",
    ) {
        Button(
            kind = ButtonKind.Primary,
            fill = true,
            onClick = onRetry,
            attrs = { classes("setup-check-retry") },
        ) { Text("Try again") }
    }
}

/**
 * The first scan is still building the library, so the shell — which would be empty — waits.
 *
 * Android's and iOS's "Building your library" screen. A scan that has gone quiet for long enough is
 * marked stalled, and then the reader may continue into the part of the library that has landed.
 */
@Composable
private fun LibraryPopulating(
    populating: LibraryReadiness.Populating,
    onContinue: () -> Unit,
) {
    AuthLayout(title = "Building your library", subtitle = populating.progress.describe()) {
        if (populating.stalled) {
            P(attrs = { classes("populating-stalled") }) {
                Text(
                    "This is taking longer than expected. You can continue to your library now — " +
                        "the rest will keep appearing as it syncs.",
                )
            }
            Button(
                kind = ButtonKind.Primary,
                fill = true,
                onClick = onContinue,
                attrs = { classes("populating-continue") },
            ) { Text("Continue") }
        }
    }
}

/** One line about where the scan is; null progress is the import that follows the scan. */
private fun ScanProgressState?.describe(): String =
    when {
        this == null -> "Finishing up — almost there."
        filesTotal > 0 -> "$phaseDisplayName · $current of $filesTotal files"
        else -> "Scanning your folders…"
    }

/** Which of `NeedsLogin`'s four screens is showing. See [LoginBranch]. */
private enum class LoginPane {
    SignIn,
    Register,
    Forgot,
    Invite,
}

/**
 * Sign-in, plus the three screens that hang off it: registration, password recovery, and
 * redeeming an invite.
 *
 * [LoginPane] is keyed on the branch, so leaving `NeedsLogin` for any reason discards it —
 * signing out later must land on sign-in, not on a form abandoned minutes ago.
 *
 * All four are sub-states of one `AuthState` rather than routes of their own, for the reason
 * [AuthGate] gives: `AuthState` is the sole navigation driver, and a URL for "I forgot my
 * password" would be a second source of truth for a question it cannot answer.
 *
 * [initialInviteCode] is the one thing here that genuinely arrives from the URL, and it is passed
 * as *data* rather than routed on. A code is a payload someone shows up holding, not a place — so
 * it chooses the opening pane and is handed straight to the ViewModel, and the gate goes on
 * deriving every screen from `AuthState` alone. `Main.kt` strips it from the address bar on the
 * way in; see [com.calypsan.listenup.web.takeInviteCode].
 */
@Composable
private fun LoginBranch(
    authGraph: AuthGraph,
    openRegistration: Boolean,
    initialInviteCode: String? = null,
    onInviteConsumed: () -> Unit,
) {
    var pane by remember { mutableStateOf(if (initialInviteCode != null) LoginPane.Invite else LoginPane.SignIn) }

    LaunchedEffect(Unit) {
        try {
            authGraph.refreshOpenRegistration()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            console.warn("Failed to refresh open registration: ${e.message}")
        }
    }

    when (pane) {
        LoginPane.Register -> {
            val session = rememberSession { authGraph.openRegister() }

            AuthLayout(title = "Create account", subtitle = "Ask this server's admin for access.") {
                RegisterForm(
                    state = session.state.collectAsState().value,
                    onSubmit = session.submit,
                    onBack = { pane = LoginPane.SignIn },
                )
            }
        }

        LoginPane.Forgot -> {
            val session = rememberSession { authGraph.openForgotPassword() }

            AuthLayout(
                title = "Reset your password",
                subtitle = "Your server's admin approves this — there is no email to go and check.",
            ) {
                ForgotPasswordPanel(
                    state = session.state.collectAsState().value,
                    onRequestReset = session.requestReset,
                    onCompleteReset = session.completeReset,
                    onCheckStatus = session.checkStatus,
                    onRetryRequest = session.retryRequest,
                    onBackToSignIn = { pane = LoginPane.SignIn },
                )
            }
        }

        LoginPane.Invite -> {
            val session = rememberSession { authGraph.openClaimInvite() }

            // A code that arrived with the link is looked up immediately, so someone who followed
            // an invite lands on "X invited you to Y" rather than on a field asking them to
            // retype what they just clicked. Keyed on the code: re-running this on every
            // recomposition would re-ask the server for the same answer.
            LaunchedEffect(initialInviteCode) {
                initialInviteCode?.let {
                    session.lookUp(it)
                    onInviteConsumed()
                }
            }

            AuthLayout(
                title = "Join a library",
                subtitle = "Redeem the invite you were sent.",
            ) {
                ClaimInvitePanel(
                    state = session.state.collectAsState().value,
                    onCodeEntered = session.lookUp,
                    onClaim = session.claim,
                    onBackToSignIn = { pane = LoginPane.SignIn },
                )
            }
        }

        LoginPane.SignIn -> {
            val session = rememberSession { authGraph.openLogin() }

            AuthLayout(title = "Sign in", subtitle = "Pick up right where you left off in your audiobook library.") {
                LoginForm(
                    state = session.state.collectAsState().value,
                    onSubmit = session.submit,
                    onForgotPassword = { pane = LoginPane.Forgot },
                    onRegister = { pane = LoginPane.Register }.takeIf { openRegistration },
                    onClaimInvite = { pane = LoginPane.Invite },
                )
            }
        }
    }
}

@Composable
private fun PendingApprovalBranch(
    authGraph: AuthGraph,
    userId: String,
    email: String,
) {
    val session = rememberSession(userId, email) { authGraph.openPendingApproval(userId, email) }

    AuthLayout(title = "Waiting for approval", subtitle = "Your account needs an admin to let it in.") {
        PendingApprovalPanel(
            state = session.state.collectAsState().value,
            email = email,
            onCheckStatus = session.checkStatus,
            onCancel = session.cancelRegistration,
            onAcknowledge = session.acknowledgeApproval,
        )
    }
}

/**
 * The moment before the app knows who you are.
 *
 * Deliberately not a login form: showing one to a reader who has a valid stored session, for the
 * fraction of a second it takes to read it, is the most visible way this gate can lie.
 */
@Composable
private fun AuthBoot() {
    Div(attrs = { classes("auth-boot") }) { Text("Checking your session…") }
}

/**
 * Keeps the document's theme in step with the reader's choice and their OS.
 *
 * Both inputs matter and either can change while the page is open: the reader can pick a mode here,
 * and the OS can flip under a reader who chose to follow it. `css/00-base.css` carries the dark
 * palette; this is the only thing that turns it on.
 */
@Composable
private fun ThemeEffect(observeThemeMode: () -> Flow<ThemeMode>) {
    // Null until the reader's stored mode arrives. `index.html` has already painted that mode
    // before the bundle loaded, so guessing SYSTEM here would overwrite the right theme with a
    // wrong one for a frame — the flash the pre-paint seed exists to prevent.
    var mode by remember { mutableStateOf<ThemeMode?>(null) }
    var systemDark by remember { mutableStateOf(systemPrefersDark()) }

    LaunchedEffect(Unit) { observeThemeMode().collect { mode = it } }
    DisposableEffect(Unit) {
        val stop = watchSystemTheme { systemDark = it }
        onDispose { stop() }
    }

    // A plain effect keyed on both, so the attribute is rewritten exactly when one of them moves.
    LaunchedEffect(mode, systemDark) { mode?.let { applyTheme(shouldUseDarkTheme(it, systemDark)) } }
}
