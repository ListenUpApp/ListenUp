package com.calypsan.listenup.client.diagnostics

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.settings.seedServerUrlFromOrigin
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AdminRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsEvent
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsUiState
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsViewModel
import com.calypsan.listenup.client.presentation.setup.LibrarySetupUiState
import com.calypsan.listenup.client.presentation.setup.LibrarySetupViewModel
import com.calypsan.listenup.client.presentation.auth.SetupUiState
import com.calypsan.listenup.client.presentation.auth.SetupViewModel
import com.calypsan.listenup.core.ServerUrl
import kotlinx.browser.window
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.Worker
import kotlin.time.Duration.Companion.seconds

/**
 * What an end-to-end auth self-check observed. Plain values, same reasoning as [ClientGraphProbe]:
 * the Koin graph, the Room layer and the RPC proxies all stay `internal` to this module.
 */
data class AuthArcProbe(
    /** True once the real [SetupViewModel] reported success creating the first admin. */
    val setupSucceeded: Boolean,
    /** True once `AuthSession.authState` reached [AuthState.Authenticated]. */
    val reachedAuthenticated: Boolean,
    /** True once an authenticated RPC call returned [AppResult.Success] over the wire. */
    val authedCallSucceeded: Boolean,
    /** `AppError.code` from a failed authed call, or null when the call succeeded. */
    val authedCallErrorCode: String?,
    /**
     * Users the authed call returned, or -1 if it failed.
     *
     * Counted rather than merely succeeded-on: after setup the probe's own admin is the only
     * account, so exactly one user is proof the call reached the server. An empty list would be
     * indistinguishable from a local read that never left the browser.
     */
    val userCount: Int,
    /**
     * True once the real [LibrarySetupViewModel] answered [LibrarySetupUiState.NotNeeded]. The
     * harness seeds a library folder at boot, so a wizard that offered to browse here would be
     * reading the server wrong.
     */
    val wizardSaidNotNeeded: Boolean,
    /**
     * Sub-directories the real `browseFilesystem` RPC returned for `/`, or -1 if the call failed.
     *
     * Counted, not merely succeeded-on: the folder picker's whole job is to show what is actually
     * on the server's disk, and an empty list from a root that certainly has directories would mean
     * the picker renders a dead end while every call reports success.
     */
    val rootDirectoryCount: Int,
    /** `AppError.code` from a failed browse, or null when it succeeded. */
    val browseErrorCode: String?,
    /** True once a real directory was added as a library folder through the real ViewModel. */
    val folderRegistered: Boolean,
    /** The error the page would have shown had registration failed, or null. */
    val folderError: String?,
)

/**
 * Drives the **whole** auth arc in a browser against a real server: boots the shared graph, creates
 * the first admin through the real [SetupViewModel], waits for `authState` to reach
 * [AuthState.Authenticated], then makes an authenticated RPC call and reports whether it succeeded.
 *
 * The authed call is the point. Reaching [AuthState.Authenticated] proves only that a state machine
 * ran; it says nothing about whether the access token reached the RPC channel's bearer provider. A
 * check that stops at the state machine is structurally blind to a broken token handoff — the
 * single most likely thing to be wrong the first time a browser holds a session.
 *
 * **Runs against a server with no users.** The harness (`with-server.mjs`) hands each run a fresh
 * `mkdtemp` home, so the server boots empty and [AuthState.NeedsSetup] is genuinely reachable — no
 * fixture user needed. That in turn makes this a **once-per-server-boot** operation: a second
 * caller would find the server already configured and fail for reasons that have nothing to do
 * with what this probe tests.
 *
 * Waits rather than hangs: a state that never arrives reports `false`, so a failure reads as a
 * failed assertion instead of a truncated suite.
 *
 * [dbName] overrides the production database name so OPFS state from other runs cannot leak in;
 * OPFS outlives the page and the harness reuses the browser profile.
 */
suspend fun probeAuthArc(
    worker: Worker,
    dbName: String,
    email: String,
    password: String,
): AuthArcProbe {
    val app = browserGraph(worker, dbName)

    return try {
        // Seed the server URL from the page origin before anything touches the network — the same
        // thing `Main.kt` does before it mounts the composition, and for the same reason.
        //
        // This probe boots an ISOLATED Koin graph, so it inherits nothing from the running app. An
        // unseeded `ServerConfig` makes every call raise `ServerUrlNotConfiguredException`, which
        // `ErrorMapper` folds into `TransportError.NetworkUnavailable` — so the arc fails reporting
        // "no network" on a machine whose network is fine. The three sibling probes never needed
        // this because none of them leave the browser; this is the first that does.
        val serverConfig = app.koin.get<ServerConfig>()
        if (!serverConfig.hasServerConfigured()) {
            serverConfig.setServerUrl(
                ServerUrl(seedServerUrlFromOrigin(stored = null, origin = window.location.origin)),
            )
        }

        val authSession = app.koin.get<AuthSession>()
        authSession.initializeAuthState()

        val setup = app.koin.get<SetupViewModel>()
        setup.onSetupSubmit(
            firstName = PROBE_FIRST_NAME,
            lastName = PROBE_LAST_NAME,
            email = email,
            password = password,
            passwordConfirm = password,
        )
        val setupSucceeded =
            withTimeoutOrNull(ARC_TIMEOUT) {
                setup.state.filterIsInstance<SetupUiState.Success>().first()
            } != null

        val reachedAuthenticated =
            withTimeoutOrNull(ARC_TIMEOUT) {
                authSession.authState.filterIsInstance<AuthState.Authenticated>().first()
            } != null

        // The call that actually matters. Admin-only, so it cannot succeed without a bearer token
        // having reached the RPC channel — precisely the handoff the state machine above cannot see.
        val authed = app.koin.get<AdminRepository>().getUsers()

        // ── The library half ─────────────────────────────────────────────────────────────────
        // Driven through the real ViewModels rather than the RPC proxies, because the proxies are
        // not what the pages use: a browse that works but never reaches `state` would pass an
        // RPC-level check and still render an empty picker.
        //
        // After the admin above, deliberately: browsing and adding folders are admin-only. The
        // harness seeds a library folder at boot, so the first-run wizard has nothing to do here
        // and says so; the folder picker a listener reaches on this server is Library Settings'
        // Add folder, which is the path driven below.
        val wizard = app.koin.get<LibrarySetupViewModel>()
        val wizardAnswer =
            withTimeoutOrNull(ARC_TIMEOUT) { wizard.state.first { it !is LibrarySetupUiState.Checking } }

        val librarySettings = app.koin.get<LibrarySettingsViewModel>()
        withTimeoutOrNull(ARC_TIMEOUT) { librarySettings.state.first { it !is LibrarySettingsUiState.Loading } }
        librarySettings.setShowFolderBrowser(true)
        val browsed =
            withTimeoutOrNull(ARC_TIMEOUT) {
                librarySettings.state.first {
                    it is LibrarySettingsUiState.Ready &&
                        it.showFolderBrowser &&
                        !it.isBrowserLoading &&
                        (it.browserEntries.isNotEmpty() || it.error != null)
                }
            } as? LibrarySettingsUiState.Ready

        // ⛔ `as? String` first, and that is what makes the `?.let` below safe. Kotlin/JS dispatches
        // scope functions on a raw `dynamic` as JS PROPERTY LOOKUPS, so `someDynamic?.let { }`
        // silently evaluates to undefined rather than running the block — a trap detekt's UseLet
        // rule leads straight into. Narrowed to a real `String?` first, this is ordinary Kotlin.
        val spare = window.asDynamic().__LU_SPARE_FOLDER as? String
        val registered =
            spare?.let { path ->
                librarySettings.addScanPath(path)
                withTimeoutOrNull(ARC_TIMEOUT) { librarySettings.events.first() }
            }

        AuthArcProbe(
            setupSucceeded = setupSucceeded,
            reachedAuthenticated = reachedAuthenticated,
            authedCallSucceeded = authed is AppResult.Success,
            authedCallErrorCode = (authed as? AppResult.Failure)?.error?.code,
            userCount = (authed as? AppResult.Success)?.data?.size ?: NO_USER_COUNT,
            wizardSaidNotNeeded = wizardAnswer is LibrarySetupUiState.NotNeeded,
            rootDirectoryCount = browsed?.browserEntries?.size ?: NO_USER_COUNT,
            browseErrorCode = browsed?.error?.code,
            folderRegistered = registered is LibrarySettingsEvent.FolderSavedScanStarted,
            folderError = (librarySettings.state.value as? LibrarySettingsUiState.Ready)?.error?.message,
        )
    } finally {
        app.endAndClose()
    }
}

private val ARC_TIMEOUT = 20.seconds

private const val NO_USER_COUNT = -1

private const val PROBE_FIRST_NAME = "Probe"
private const val PROBE_LAST_NAME = "Admin"
