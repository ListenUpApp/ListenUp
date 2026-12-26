package com.calypsan.listenup.server.di

import com.calypsan.listenup.api.AdminSettingsService
import com.calypsan.listenup.api.InstanceService
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.server.api.AdminSettingsServiceImpl
import com.calypsan.listenup.server.api.AdminUserServiceImpl
import com.calypsan.listenup.server.api.DefaultAllBooksGrantIssuer
import com.calypsan.listenup.server.api.InviteServiceImpl
import com.calypsan.listenup.server.api.InstanceServiceImpl
import com.calypsan.listenup.server.sync.CollectionGrantRepository
import com.calypsan.listenup.server.sync.CollectionRepository
import com.calypsan.listenup.server.services.LibraryRegistry
import com.calypsan.listenup.server.hardcover.HardcoverConnectionStore
import com.calypsan.listenup.server.hardcover.HardcoverSourceSettings
import com.calypsan.listenup.server.auth.Argon2Limiter
import com.calypsan.listenup.server.auth.AuthServiceImpl
import com.calypsan.listenup.server.auth.DEFAULT_ARGON2_PARALLELISM
import com.calypsan.listenup.server.auth.DeviceSignInService
import com.calypsan.listenup.server.auth.InviteCodeGenerator
import com.calypsan.listenup.server.auth.InviteRateLimiter
import com.calypsan.listenup.server.auth.LoginRateLimiter
import com.calypsan.listenup.server.auth.JwtConfiguration
import com.calypsan.listenup.server.auth.PasswordHasher
import com.calypsan.listenup.server.auth.RefreshTokenGenerator
import com.calypsan.listenup.server.auth.RefreshTokenHasher
import com.calypsan.listenup.server.auth.RegistrationBroadcaster
import com.calypsan.listenup.server.auth.RegistrationPolicyBroadcaster
import com.calypsan.listenup.server.auth.SessionIssuer
import com.calypsan.listenup.server.auth.SessionService
import com.calypsan.listenup.server.auth.SocketTicketStore
import com.calypsan.listenup.server.auth.resolveServerSecrets
import com.calypsan.listenup.server.db.DatabaseConfig
import com.calypsan.listenup.server.db.DatabaseFactory
import com.calypsan.listenup.server.db.DatabaseHandle
import com.calypsan.listenup.server.db.resolveDatabaseUrl
import com.calypsan.listenup.server.db.resolveListenupHome
import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.io.readEnv
import com.calypsan.listenup.server.io.userHomeDir
import com.calypsan.listenup.server.metadata.spi.MetadataProviderRegistry
import com.calypsan.listenup.server.push.PushConfig
import com.calypsan.listenup.server.ratings.RatingSourceSettings
import com.calypsan.listenup.server.scheduler.ExpiredSessionCleanupTask
import com.calypsan.listenup.server.settings.ServerSettingsRepository
import com.calypsan.listenup.server.sync.BookExternalRatingRepository
import com.calypsan.listenup.server.sync.ShelfRepository
import io.ktor.server.config.ApplicationConfig
import kotlinx.coroutines.CoroutineScope
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.module
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * The [AdminUserServiceImpl] singleton, extracted from [authModule] purely to keep that
 * function under the LongMethod threshold. `getOrNull()` collaborators are modules that may
 * not be loaded in minimal test containers (roster, profiles, push). [applicationScope] is
 * captured directly (not resolved via Koin) rather than re-declared as a `single<CoroutineScope>`
 * here — `scannerModule` already binds one, and a second `single { }` for the same type would
 * collide with it.
 */
private fun org.koin.core.module.Module.adminUserServiceSingle(applicationScope: CoroutineScope) {
    single {
        AdminUserServiceImpl(
            sql = get<ListenUpDatabase>(),
            sessions = get(),
            settings = get(),
            registrationBroadcaster = get(),
            registrationPolicyBroadcaster = get(),
            bus = get(),
            clock = get(),
            publicProfileMaintainer = getOrNull(),
            bookRatingRepository = getOrNull(),
            forgetHardcoverConnection =
                getOrNull<HardcoverConnectionStore>()?.let { store ->
                    { userId -> store.delete(userId) }
                },
            activityRecorder = getOrNull(),
            defaultGrantIssuer = getOrNull(),
            pushNotifier = getOrNull(),
            pushWatchTokens = getOrNull(),
            // The server's real long-lived application scope — the decision push (#1068) is
            // fired fire-and-forget here, never awaited on the RPC path.
            appScope = applicationScope,
            adminUserRosterMaintainer = getOrNull(),
            notifications = getOrNull(),
            passwordResetService = get(),
        )
    }
}

/**
 * Koin server module wiring the auth slice end-to-end. [config] is the Ktor
 * application config — read once at startup, never re-read.
 *
 * Construction order is dependency order: `Database` first (everything needs
 * it); primitives (`Clock`, generators, hashers); then services that compose
 * primitives; then the top-level `AuthServiceImpl`. [pushRelayUrl] is resolved
 * once at startup (`Application.resolvePushRelayUrl`) and threaded through here
 * the same way `homeDir` reaches domain modules — see `installDependencies`.
 * [applicationScope] is the server's real long-lived coroutine scope (see
 * `scannerModule`'s KDoc) — [AdminUserServiceImpl] fires the registration-decision push on it,
 * fire-and-forget, rather than awaiting it inline on the RPC path.
 */
fun authModule(
    config: ApplicationConfig,
    pushRelayUrl: String,
    applicationScope: CoroutineScope,
    pushSenderToken: String? = null,
): Module {
    val secrets = resolveServerSecrets(config)
    return module {
        // AuthServiceImpl/AdminUserServiceImpl require a PasswordResetService — includes() makes
        // it structurally impossible to load authModule without the reset bindings, rather than
        // relying on ApplicationPlugins to remember a second `modules +=` line.
        includes(passwordResetModule(config))

        single<Clock> { Clock.System }

        single<DatabaseHandle> {
            DatabaseFactory.init(
                DatabaseConfig(jdbcUrl = config.resolveJdbcUrl()),
            )
        }

        // The repos' SQLDelight driver IS the restore-swappable one held by DatabaseHandle, so a
        // restore swap reaches every repository. Resolving DatabaseHandle first forces
        // MigrationRunner.migrate() before the driver opens the file (the driver never calls
        // Schema.create). Bound as its own single so the access-filtered raw reads ([BookAccessPolicy],
        // the access-scoped repos, [SearchServiceImpl]) execute engine-neutral SQL through the SAME
        // driver instance that backs [ListenUpDatabase] — sharing the connection so a raw query inside
        // a `suspendTransaction(db)` participates in the open transaction.
        single<SqlDriver> { get<DatabaseHandle>().sqlDriver }

        // The SQLDelight database every repository runs on, built over the shared [SqlDriver] single.
        single<ListenUpDatabase> { ListenUpDatabase(get<SqlDriver>()) }

        single { PasswordHasher() }
        // C3: bounded-parallelism gate for ALL auth-path Argon2 (login/dummy/register/setup/invite).
        single { Argon2Limiter(hasher = get<PasswordHasher>(), permits = config.argon2Parallelism()) }
        // C3: per-IP RPC-path auth throttle — the counterpart to the REST `RateLimit` plugin.
        single { LoginRateLimiter(clock = get()) }
        single { RefreshTokenGenerator() }
        single {
            RefreshTokenHasher(pepper = secrets.refreshPepper.encodeToByteArray())
        }

        single {
            SessionService(
                db = get<ListenUpDatabase>(),
                tokenHasher = get(),
                tokenGenerator = get(),
                refreshTtl = REFRESH_TOKEN_TTL_DAYS.days,
                reuseGracePeriod = config.refreshReuseGracePeriod(),
                clock = get(),
            )
        }

        single {
            JwtConfiguration(
                secret = secrets.jwtSecret,
                issuer = config.property("jwt.issuer").getString(),
                audience = config.property("jwt.audience").getString(),
                clock = get(),
            )
        }

        single { ServerSettingsRepository(sql = get(), default = config.registrationPolicy()) }

        single { PushConfig(relayUrl = pushRelayUrl, senderToken = pushSenderToken) }

        single { SessionIssuer(sessions = get(), jwt = get(), clock = get()) }

        // One store per process, shared by the minting service and the bearer provider that
        // redeems — two halves of the same handshake, so they must be the same instance.
        single { SocketTicketStore(clock = get()) }

        single { DeviceSignInService(db = get<ListenUpDatabase>(), sessionIssuer = get(), clock = get()) }

        single { buildDefaultAllBooksGrantIssuer() }

        single { buildAuthService() }

        adminUserServiceSingle(applicationScope)

        single {
            AdminSettingsServiceImpl(
                settings = get(),
                changeBus = get(),
                libraryRegistry = get(),
                libraryRepository = get(),
                sourceSettings = get<RatingSourceSettings>(),
                externalRatings = get<BookExternalRatingRepository>(),
                providerRegistry = get<MetadataProviderRegistry>(),
                hardcoverSource = get<HardcoverSourceSettings>(),
            )
        }
        single<AdminSettingsService> { get<AdminSettingsServiceImpl>() }

        single { InviteCodeGenerator() }

        // SEC-02: per-IP RPC-path throttle for claimInvite/lookupInvite — the counterpart to the
        // REST `RateLimit` plugin's InviteClaim/InviteLookup buckets.
        single { InviteRateLimiter(clock = get()) }

        single {
            InviteServiceImpl(
                db = get<ListenUpDatabase>(),
                codeGenerator = get(),
                hasher = get(),
                sessionIssuer = get(),
                serverName = config.serverName(),
                clock = get(),
                defaultGrantIssuer = getOrNull(),
                adminUserRosterMaintainer = getOrNull(),
                // Per-IP RPC throttle (SEC-02). The per-call remote host is bound at the mount via
                // withRemoteHost; the singleton carries the limiter but no host (throttle inert).
                inviteRateLimiter = get(),
                // New-user side-effects — mirror AuthServiceImpl.register so a claimed invite also
                // publishes the leaderboard projection and a USER_JOINED activity. getOrNull for phased
                // startup / test graphs where these modules may be absent.
                activityRecorder = getOrNull(),
                publicProfileMaintainer = getOrNull(),
            )
        }

        single<InstanceService> {
            InstanceServiceImpl(
                sql = get<ListenUpDatabase>(),
                settings = get(),
                instanceIdentity = get(),
                pushConfig = get(),
                rootResetToken = get(),
                clock = get(),
            )
        }

        single {
            ExpiredSessionCleanupTask(
                sessionService = get(),
                clock = get(),
                pushWatchTokens = getOrNull(),
                settings = get(),
            )
        }

        single { RegistrationBroadcaster() }

        single { RegistrationPolicyBroadcaster() }
    }
}

private const val REFRESH_TOKEN_TTL_DAYS = 30L

/**
 * The lost-response reuse-grace window (C4): `auth.refreshReuseGraceSeconds` when the operator sets
 * one, else [SessionService.DEFAULT_REUSE_GRACE]. Configurable so an operator can tune it and so
 * integration fixtures can pin the family-revoke path against a real `Clock.System` by setting 0.
 *
 * The default deliberately lives on the service and is only *read* here: this file used to carry a
 * second constant of its own, which always won at runtime and so let the service's copy drift into
 * a lie.
 */
internal fun ApplicationConfig.refreshReuseGracePeriod(): Duration =
    propertyOrNull("auth.refreshReuseGraceSeconds")?.run { getString().toLong().seconds }
        ?: SessionService.DEFAULT_REUSE_GRACE

/** Concurrent-Argon2 ceiling (C3): `auth.argon2Parallelism` if set, else [DEFAULT_ARGON2_PARALLELISM]. */
private fun ApplicationConfig.argon2Parallelism(): Int =
    propertyOrNull("auth.argon2Parallelism")?.run { getString().toIntOrNull() } ?: DEFAULT_ARGON2_PARALLELISM

/**
 * The top-level auth service, composed from the primitives bound above. Extracted from [authModule]
 * for the same reason as [buildDefaultAllBooksGrantIssuer] — to keep the module factory under the
 * length budget — not because the wiring is reusable.
 */
private fun Scope.buildAuthService(): AuthServiceImpl =
    AuthServiceImpl(
        db = get<ListenUpDatabase>(),
        sessions = get(),
        hasher = get(),
        jwt = get(),
        sessionIssuer = get(),
        clock = get(),
        settings = get(),
        // Per-IP RPC throttle (C3). The per-call remote host is bound at the mount via
        // withRemoteHost; the singleton carries the limiter but no host (throttle inert).
        loginRateLimiter = get(),
        // Mints the browser's WebSocket tickets; the same singleton installJwtAuth redeems from.
        socketTicketStore = get(),
        // Nullable — shelf module may not be loaded (e.g. during authModule-only verify tests).
        // When shelfModule is assembled, ShelfRepository is resolved and starter shelves are created.
        shelfRepository = getOrNull<ShelfRepository>(),
        // Nullable — publicProfileModule may not be loaded in minimal test containers.
        publicProfileMaintainer = getOrNull(),
        // Nullable — playbackModule (which binds ActivityRecorder) may not be loaded.
        activityRecorder = getOrNull(),
        defaultGrantIssuer = getOrNull(),
        // Nullable — the admin-roster module may not be loaded in minimal test containers.
        adminUserRosterMaintainer = getOrNull(),
        // Nullable — the push module may not be loaded in minimal test containers.
        pushWatchTokens = getOrNull(),
        // Nullable — the notification module may not be loaded in minimal test containers.
        notifications = getOrNull(),
        // The same singleton AdminUserServiceImpl notifies on a decision — must be shared,
        // not the constructor's default fresh instance, or observeRegistrationStatus would
        // never see a live approve/deny push.
        registrationBroadcaster = get(),
        // Same sharing requirement for the policy fan-out: AdminUserServiceImpl notifies
        // this singleton on a policy write; observeRegistrationPolicy watches it.
        registrationPolicyBroadcaster = get(),
        passwordResetService = get(),
        rootPasswordResetService = get(),
        deviceSignInService = get(),
    )

/**
 * The default ALL_BOOKS grant issuer, or null when its deps are absent. Nullable because booksModule
 * (LibraryRegistry) and syncModule (Collection[Grant]Repository) may not be loaded in minimal test
 * containers. Extracted from [authModule] so the module factory stays under the length budget.
 */
private fun Scope.buildDefaultAllBooksGrantIssuer(): DefaultAllBooksGrantIssuer? {
    val collectionRepository = getOrNull<CollectionRepository>() ?: return null
    val grantRepository = getOrNull<CollectionGrantRepository>() ?: return null
    val libraryRegistry = getOrNull<LibraryRegistry>() ?: return null
    return DefaultAllBooksGrantIssuer(
        collectionGrantRepository = grantRepository,
        collectionRepository = collectionRepository,
        libraryRegistry = libraryRegistry,
        clock = get(),
    )
}

private const val DEFAULT_SERVER_NAME = "ListenUp"

private fun ApplicationConfig.registrationPolicy(): RegistrationPolicy {
    val raw = propertyOrNull("registration.policy")?.getString() ?: return RegistrationPolicy.APPROVAL_QUEUE
    return runCatching { RegistrationPolicy.valueOf(raw) }.getOrDefault(RegistrationPolicy.APPROVAL_QUEUE)
}

/** The instance's display name, shown on the invite landing page. Defaults to [DEFAULT_SERVER_NAME]. */
private fun ApplicationConfig.serverName(): String =
    propertyOrNull("app.serverName")?.run { getString().takeIf { it.isNotBlank() } } ?: DEFAULT_SERVER_NAME

/**
 * The effective JDBC URL: an explicit `database.jdbcUrl` (tests inject this) wins;
 * otherwise the SQLite DB defaults into `$LISTENUP_HOME/listenup.db`, with
 * `LISTENUP_HOME` defaulting to `~/ListenUp`. Reads env / system properties here
 * at the config edge so [resolveDatabaseUrl] stays pure.
 */
private fun ApplicationConfig.resolveJdbcUrl(): String {
    val configured = propertyOrNull("database.jdbcUrl")?.getString().orEmpty()
    // Honour `listenup.home` (config) so the DB lands under the SAME home as covers/spool — not just
    // $LISTENUP_HOME. Keeps all server data under one directory.
    val home =
        resolveListenupHome(
            configuredHome = propertyOrNull("listenup.home")?.getString(),
            envHome = readEnv("LISTENUP_HOME"),
            userHome = userHomeDir(),
        )
    return resolveDatabaseUrl(configuredUrl = configured, listenupHome = home)
}
