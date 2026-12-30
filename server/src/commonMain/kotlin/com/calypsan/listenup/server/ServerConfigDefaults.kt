package com.calypsan.listenup.server

import com.calypsan.listenup.server.auth.INSECURE_DEFAULT_HARDCOVER_TOKEN_KEY
import com.calypsan.listenup.server.hardcover.HARDCOVER_API_BASE_URL
import com.calypsan.listenup.server.hardcover.HARDCOVER_LISTENUP_CLIENT_ID

/**
 * One server configuration knob: its [key], its [default] value, and the optional [envVar] that
 * overrides it. The single source of truth for the server's configuration defaults — shared by the
 * Kotlin/Native [defaultServerConfig] (which builds the config in code, HOCON being JVM-only) and the
 * JVM runtime's `jvmMain/resources/application.conf`. `ServerConfigDefaultsContractTest` (jvmTest)
 * fails the build if `application.conf` ever drifts from this list.
 */
internal data class ServerConfigDefault(
    val key: String,
    val default: String,
    val envVar: String?,
)

/**
 * The canonical server configuration defaults. Adding or changing a knob here is the *only* place a
 * default lives; `application.conf` must mirror it and the native config is built straight from it.
 *
 * The contract test pins both directions: every default here must match `application.conf`, and every
 * `${?LISTENUP_*}` override `application.conf` documents must be declared here (or carry a reasoned
 * exemption in the test) — otherwise the knob is silently dead on the native binary, which never
 * reads the HOCON file.
 */
internal val SERVER_CONFIG_DEFAULTS: List<ServerConfigDefault> =
    [
        ServerConfigDefault("ktor.deployment.port", "8080", "PORT"),
        ServerConfigDefault("app.serverName", "ListenUp", "LISTENUP_SERVER_NAME"),
        ServerConfigDefault("database.jdbcUrl", "", "LISTENUP_DB_URL"),
        // Placeholder secrets: the resolver treats these exact defaults as "unset" and generates real
        // secrets under $LISTENUP_HOME/secrets.properties on first boot.
        ServerConfigDefault(
            "auth.refreshPepper",
            "test-pepper-change-in-production-this-must-be-32-bytes-or-more",
            "LISTENUP_REFRESH_PEPPER",
        ),
        ServerConfigDefault(
            "jwt.secret",
            "test-jwt-secret-change-in-production-at-least-32-bytes-please",
            "LISTENUP_JWT_SECRET",
        ),
        ServerConfigDefault(
            "hardcover.tokenKey",
            INSECURE_DEFAULT_HARDCOVER_TOKEN_KEY,
            "LISTENUP_HARDCOVER_TOKEN_KEY",
        ),
        ServerConfigDefault("jwt.issuer", "listenup", null),
        ServerConfigDefault("jwt.audience", "listenup-client", null),
        ServerConfigDefault("registration.policy", "APPROVAL_QUEUE", "LISTENUP_REGISTRATION_POLICY"),
        ServerConfigDefault("scanner.libraryPath", "", "LISTENUP_LIBRARY_PATH"),
        ServerConfigDefault("scanner.metadataPrecedence", "", "LISTENUP_METADATA_PRECEDENCE"),
        ServerConfigDefault("scanner.embeddedCoverCacheSize", "1000", "LISTENUP_EMBEDDED_COVER_CACHE_SIZE"),
        ServerConfigDefault("seed.profile", "", "LISTENUP_SEED_PROFILE"),
        ServerConfigDefault("server.dataDirLock", "true", "LISTENUP_DATA_DIR_LOCK"),
        ServerConfigDefault("server.trustedProxies", "127.0.0.1/32,::1/128", "LISTENUP_TRUSTED_PROXIES"),
        // Retired: still read only so a server that sets it can warn that it is ignored.
        ServerConfigDefault("server.trustProxy", "false", "LISTENUP_TRUST_PROXY"),
        ServerConfigDefault("mdns.enabled", "true", "LISTENUP_MDNS_ENABLED"),
        ServerConfigDefault("scan.rescanOnStartup", "true", "LISTENUP_SCAN_RESCAN_ON_STARTUP"),
        ServerConfigDefault("transcode.probeOnStartup", "true", "LISTENUP_TRANSCODE_PROBE_ON_STARTUP"),
        ServerConfigDefault("transcode.cacheCapBytes", "10737418240", "LISTENUP_TRANSCODE_CACHE_BYTES"),
        ServerConfigDefault("transcode.maxConcurrentSessions", "2", "LISTENUP_TRANSCODE_MAX_SESSIONS"),
        ServerConfigDefault("transcode.bitrateKbps", "64", "LISTENUP_TRANSCODE_BITRATE_KBPS"),
        ServerConfigDefault("scan.periodicRescanInterval", "6h", "LISTENUP_SCAN_PERIODIC_RESCAN_INTERVAL"),
        // ⛔ Declared so the native binary honours it. It was exempted as "JVM-only" while the image
        // shipped no web bundle, which made the knob silently dead on the only build that ships —
        // setting LISTENUP_WEB_ROOT on the release image did nothing at all. The image now bakes the
        // bundle in and sets this itself; the default stays empty so a JVM dev run is unchanged and
        // an operator can turn the client off with an empty value.
        ServerConfigDefault("web.root", "", "LISTENUP_WEB_ROOT"),
        // ListenUp's registered app, so every install can connect Hardcover with no setup. An operator
        // who sets it empty turns the integration off: connecting answers "not set up".
        ServerConfigDefault("hardcover.clientId", HARDCOVER_LISTENUP_CLIENT_ID, "LISTENUP_HARDCOVER_CLIENT_ID"),
        // Where the Hardcover clients send requests. Only a test (pointing a real server at a fake
        // Hardcover) or an operator trying a Hardcover staging instance changes it; no env var.
        ServerConfigDefault("hardcover.apiBaseUrl", HARDCOVER_API_BASE_URL, null),
    ]
