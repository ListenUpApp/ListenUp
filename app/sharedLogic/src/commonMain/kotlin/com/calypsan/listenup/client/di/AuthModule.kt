package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.playback.NativePlayerEngine
import com.calypsan.listenup.api.AuthServiceAuthed
import com.calypsan.listenup.api.AuthServicePublic
import com.calypsan.listenup.api.InviteService
import com.calypsan.listenup.api.InviteServicePublic
import com.calypsan.listenup.client.domain.repository.UnsentEdits
import com.calypsan.listenup.client.presentation.auth.signOutOfLibrary
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.data.auth.SessionParking
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.data.connection.ServerAtAddress
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.data.remote.RotatedTokenPresenter
import com.calypsan.listenup.client.data.remote.RpcPolicy
import com.calypsan.listenup.client.data.remote.rpcChannel
import com.calypsan.listenup.client.data.profile.ProfileRegistry
import com.calypsan.listenup.client.data.profile.ServerOfEveryone
import com.calypsan.listenup.client.data.profile.TypedPassword
import com.calypsan.listenup.client.data.repository.AuthRepositoryImpl
import com.calypsan.listenup.client.data.repository.AuthSessionStore
import com.calypsan.listenup.client.data.repository.DeviceSignInRepositoryImpl
import com.calypsan.listenup.client.data.repository.InviteRepositoryImpl
import com.calypsan.listenup.client.data.repository.PasswordResetRepositoryImpl
import com.calypsan.listenup.client.data.repository.RegistrationPolicyStreamImpl
import com.calypsan.listenup.client.data.repository.RegistrationStatusStreamImpl
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.InviteRepository
import com.calypsan.listenup.client.domain.repository.PasswordResetRepository
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.repository.RegistrationStatusStream
import com.calypsan.listenup.client.domain.repository.ServerChoice
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.auth.CollectDeviceSignInUseCase
import com.calypsan.listenup.client.domain.usecase.auth.LibraryOwnerGuard
import com.calypsan.listenup.client.domain.usecase.auth.LoginUseCase
import com.calypsan.listenup.client.domain.usecase.auth.AdoptServerUseCase
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.domain.usecase.auth.RegisterUseCase
import com.calypsan.listenup.client.domain.usecase.auth.SetupUseCase
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.playback.PlayerSession
import io.github.oshai.kotlinlogging.KotlinLogging
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.binds
import org.koin.dsl.module

private const val APP_SCOPE = "appScope"

private val authModuleLogger = KotlinLogging.logger {}

/**
 * Auth domain wiring — every binding the auth flow owns. Pulled out of
 * the monolithic `Koin.kt` so the auth surface is auditable in one
 * place and so `module.verify()` can run a leaf check against it.
 *
 * What lives here:
 *  - [AuthSession] / [AuthSessionStore] — token storage + auth-state flow.
 *  - [SignInDecision] — the process's one, single-flight decision of who is signed in.
 *  - The four auth/invite `rpcChannel` singles — the split AuthService + InviteService contracts.
 *  - [AuthRepository] / [AuthRepositoryImpl] — the typed `AppResult` surface.
 *  - [RegistrationStatusStream] / [RegistrationPolicyStream] — the pre-auth RPC watches
 *    ("is my registration approved yet?" / the live Sign Up toggle).
 *  - The four auth use cases.
 *
 * What deliberately stays in `Koin.kt`:
 *  - `ApiClientFactory` — bearer-equipped HttpClient consumed by every API,
 *    not just auth. Its refresh-callback `{ get<AuthRepository>() … }` resolves
 *    across module boundaries at runtime, which is standard Koin.
 *  - The public invite-claim vertical (the InviteServicePublic channel / [InviteRepository])
 *    lives here because a successful claim calls `AuthSession.saveAuthTokens`,
 *    landing the user logged-in exactly like login does.
 */
internal val clientAuthModule: Module
    // Defined as a getter (not a backing field) so each access produces a fresh
    // [Module] with its own instance cache. Koin 4 caches singletons on the
    // `InstanceFactory` instances inside the [Module], not on the [Koin]
    // container — so reusing a single [Module] value across multiple
    // `koinApplication { }` scopes (as F12's per-test fixtures need to) would
    // share singletons across scopes. Production wires Koin once at startup,
    // so the getter cost is paid once there too.
    get() =
        module {
            // Token storage + AuthState derivation. AuthSessionStore depends on
            // ServerConfig (to read the URL during state derivation); the settings
            // impl in `dataModule` depends back on AuthSession (set-URL/disconnect
            // updates auth state). The cycle is broken by injecting AuthSession as
            // Lazy<AuthSession> in the SettingsRepositoryImpl constructor, so the
            // AuthSession reference is deferred until first suspend-method use.
            // See the SettingsRepositoryImpl binding comment in Koin.kt.
            //
            // The appScope drives the login-screen registration-policy observation (live Sign Up
            // toggle); explicit single because that scope is a named dependency.
            single {
                val scope = this
                val serverAtAddress: ServerAtAddress = get()
                AuthSessionStore(
                    secureStorage = get(),
                    serverConfig = get(),
                    instanceRepository = get(),
                    // Lazy — breaks the cycle: RegistrationPolicyStream → ApiClientFactory → AuthSession.
                    policyStream = lazy { scope.get<RegistrationPolicyStream>() },
                    scope = scope.get(qualifier = named(APP_SCOPE)),
                    serverHere = { serverAtAddress.ask() },
                    dropConnections = { scope.get<RpcCacheInvalidator>().invalidateAll() },
                )
            } binds [AuthSession::class, ServerChoice::class, SessionParking::class]

            factory { ServerAtAddress(config = get(), instances = get()) }

            // The process's one sign-in decision: started at launch on each platform, joined by a car's browse and an
            // assistant's call in a process no screen has run in. Its scope outlives any caller, so a caller's wait
            // running out never cancels the decision.
            single { SignInDecision(auth = get(), scope = get(qualifier = named(APP_SCOPE))) }

            // The four auth/invite RPC channels — one line per service, no factory, no
            // repository-side result fold. Each `rpcChannel` single joins the RpcCacheInvalidator
            // sweep automatically (via its `binds RemoteCache`), so all four drop on logout / URL
            // change with no call site remembering to list them.
            //
            // The Public/Authed split is the recursion firewall: the refresh primitive
            // (AuthServicePublic.refreshSession) rides the Public channel, whose recovery is None —
            // so a 401 during refresh can never trigger another refresh.
            rpcChannel<AuthServicePublic>(RpcPolicy.Public)
            rpcChannel<AuthServiceAuthed>()
            rpcChannel<InviteServicePublic>(RpcPolicy.Public)
            rpcChannel<InviteService>()

            // Thin RPC adapter — translates contract calls into typed AppResult over the two auth
            // channels (public handshake vs bearer-gated session).
            single<AuthRepository> {
                val serverAtAddress: ServerAtAddress = get()
                AuthRepositoryImpl(
                    authPublicChannel = rpcChannel(),
                    authedChannel = rpcChannel(),
                    authSession = get(),
                    // The refresh must outlive any individual caller's own timeout-bounded wait — a
                    // caller giving up on its own budget must never abort a rotation another caller
                    // (or the next call) is counting on. See AuthRepositoryImpl's KDoc.
                    scope = get(qualifier = named(APP_SCOPE)),
                    clientVersion = get(qualifier = named("clientVersion")),
                    onPasswordAccepted = get<TypedPassword>()::accepted,
                    serverHere = { serverAtAddress.ask(mayBeRemembered = true) },
                )
            }
            single { TypedPassword() }

            // Presents each playback-driven rotation to the server at once (its lost-reply rule needs
            // the new access token to arrive). Bound here, beside the authed channel it reconnects.
            single {
                RotatedTokenPresenter(
                    authedChannel = rpcChannel<AuthServiceAuthed>(),
                    scope = get(qualifier = named(APP_SCOPE)),
                )
            }

            // Contract-typed invite claim vertical over the anonymous InviteServicePublic channel;
            // the repository lands the user logged-in on a successful claim via AuthSession.saveAuthTokens.
            single<InviteRepository> {
                InviteRepositoryImpl(
                    channel = rpcChannel(),
                    authSession = get(),
                    userRepository = get(),
                    deviceInfoProvider = get(),
                    beforeSignIn = get<LibraryOwnerGuard>()::beforeSignIn,
                    onPasswordAccepted = get<TypedPassword>()::accepted,
                )
            }

            // RPC watch for the pending-approval flow — rides the same AuthServicePublic channel
            // bound above, no separate transport.
            single<RegistrationStatusStream> {
                RegistrationStatusStreamImpl(channel = rpcChannel())
            }

            // RPC watch for the live registration-policy (Sign Up toggle on the login screen) —
            // rides the same AuthServicePublic channel as the status stream above.
            single<RegistrationPolicyStream> {
                RegistrationPolicyStreamImpl(channel = rpcChannel())
            }

            // Admin-approval password-reset flow — rides the same AuthServicePublic channel bound
            // above (open/observe/complete are all pre-auth, since the person resetting is by
            // definition not signed in).
            single<PasswordResetRepository> {
                PasswordResetRepositoryImpl(channel = rpcChannel(), secureStorage = get())
            }

            single<DeviceSignInRepository> {
                DeviceSignInRepositoryImpl(asking = rpcChannel(), answering = rpcChannel(), deviceInfoProvider = get())
            }

            factory {
                CollectDeviceSignInUseCase(
                    deviceSignIn = get(),
                    authSession = get(),
                    userRepository = get(),
                    beforeSignIn = get<LibraryOwnerGuard>()::beforeSignIn,
                )
            }

            factory {
                LoginUseCase(
                    authRepository = get(),
                    authSession = get(),
                    userRepository = get(),
                    deviceInfoProvider = get(),
                    beforeSignIn = get<LibraryOwnerGuard>()::beforeSignIn,
                )
            }
            factory {
                RegisterUseCase(
                    authRepository = get(),
                    authSession = get(),
                    userRepository = get(),
                    deviceInfoProvider = get(),
                    beforeSignIn = get<LibraryOwnerGuard>()::beforeSignIn,
                )
            }
            factory {
                SetupUseCase(
                    authRepository = get(),
                    authSession = get(),
                    userRepository = get(),
                    deviceInfoProvider = get(),
                    beforeSignIn = get<LibraryOwnerGuard>()::beforeSignIn,
                )
            }
            // The local library copy belongs to one person; a different person signing in wipes it
            // first (Room, outbox, downloads, cached covers). The same person after a lapse keeps all.
            single {
                val scope = this
                val serverAtAddress: ServerAtAddress = get()
                LibraryOwnerGuard(
                    secureStorage = get(),
                    persistedUserId = { scope.get<AuthSession>().getUserId() },
                    storedUserId = { scope.get<UserRepository>().getCurrentUser()?.idString },
                    localSignOut = { scope.get<LogoutUseCase>().logoutLocally() },
                    deleteDeviceFiles = {
                        scope.get<DownloadService>().deleteAllDownloads()
                        scope.get<ImageStorage>().clearAll().onFailure { error ->
                            authModuleLogger.warn { "Clearing cached covers after a user change failed: $error" }
                        }
                    },
                    hasPin = { scope.get<ProfilePinLock>().isSet() },
                    dropConnections = get<RpcCacheInvalidator>()::invalidateAll,
                    isOpen = {
                        // Null in the browser, which has no PIN either.
                        scope.getOrNull<ProfileRegistry>()?.isOpen(scope.get()) ?: true
                    },
                    serverHere = { serverAtAddress.ask() },
                    serverReplaced = { instanceId ->
                        val config = scope.get<ServerConfig>()
                        config.setLibraryServerId(instanceId)
                        config.setConnectedServerId(instanceId)
                    },
                )
            }
            // Every connect path adopts its server here; a different server signs out locally first
            // (the same clean slate as Sign Out, downloads kept). A lambda so the use case never
            // needs the whole logout chain to be tested.
            factory {
                val scope = this
                // Null where a device can't be shared: the browser.
                val everyone =
                    getOrNull<ProfileRegistry>()?.let { registry ->
                        ServerOfEveryone(registry, home = get(), config = get())
                    }
                AdoptServerUseCase(
                    serverConfig = get(),
                    moveEveryone = { url, instanceId -> everyone?.moveTo(url, instanceId) },
                    localSignOut = { scope.get<LogoutUseCase>().logoutLocally() },
                )
            }
            factory {
                val koin = getKoin()
                LogoutUseCase(
                    authRepository = get(),
                    authSession = get(),
                    userRepository = get(),
                    syncRepository = get(),
                    rpcCacheInvalidator = get(),
                    libraryResetHelper = get(),
                    // Bound by every platform's playback module; iOS reads it off its engine.
                    playbackStateProvider = get(),
                    assistantAccess = get(),
                    profilePin = get(),
                    playerSession = getOrNull<PlayerSession>(),
                    sendHeldFinish = { sendHeldFinish(koin) },
                    stopPlayback = { koin.getOrNull<NativePlayerEngine>()?.stopAndWait() },
                    settleSaves = { settleSaves(koin) },
                )
            }
            // Every sign-out of a library that isn't on a shared device. Outlives the screen that asked, and runs on the
            // player's thread: it stops what plays.
            single {
                val scope = this
                signOutOfLibrary(
                    scope = get(qualifier = named(PLAYER_SCOPE)),
                    errorBus = get(),
                    sendUnsent = { scope.get<UnsentEdits>().send() },
                    logout = { scope.get<LogoutUseCase>()() },
                )
            }
        }
