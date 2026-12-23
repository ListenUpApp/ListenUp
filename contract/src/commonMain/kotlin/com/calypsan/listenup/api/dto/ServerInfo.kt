package com.calypsan.listenup.api.dto

import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Identifies the server instance to clients on first connect.
 *
 * This is the canonical example of a wire DTO: defined once in commonMain,
 * serialized identically by client and server, never duplicated. Fetched before
 * authentication to verify a URL points at a ListenUp server and to route the
 * onboarding flow — [setupRequired] decides setup-vs-login, [registrationPolicy]
 * decides whether to offer self-registration (and on what terms).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ServerInfo(
    /** Human-readable server name, e.g. "ListenUp". */
    @SerialName("name")
    val name: String,
    /** Server build version, e.g. "0.0.1". */
    @SerialName("version")
    val version: String,
    /** API contract version this server speaks, e.g. "v1". */
    @SerialName("apiVersion")
    val apiVersion: String,
    /** True when no users exist yet — the client routes to first-run root setup. */
    @SerialName("setupRequired")
    val setupRequired: Boolean,
    /**
     * Live self-registration policy; gates the "Create Account" affordance (shown when not
     * [RegistrationPolicy.CLOSED]). An older app reads a policy it has never heard of as
     * [RegistrationPolicy.CLOSED]: it hides self-registration and the server still enforces the real policy.
     * Always encoded, so an app built before this default existed still finds the key.
     */
    @SerialName("registrationPolicy")
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val registrationPolicy: RegistrationPolicy = RegistrationPolicy.CLOSED,
    /** Operator-set remote (WAN) URL for off-LAN access; null when unset. Clients persist it as the reconnect fallback. */
    @SerialName("remoteUrl")
    val remoteUrl: String? = null,
    /** Whether this server can send push notifications (admin toggle AND relay configured). */
    @SerialName("pushEnabled")
    val pushEnabled: Boolean = false,
    /**
     * True while the operator's root-password escape hatch (`LISTENUP_ROOT_RESET`) is armed, its
     * 15-minute window still open and its one-time token unconsumed. Gates the sign-in screen's
     * "Reset root password" affordance so it only exists during the window the operator opened —
     * exposing armed-ness grants nothing (the log token is still required), it only reveals what
     * the operator just did on their own host.
     */
    @SerialName("rootResetArmed")
    val rootResetArmed: Boolean = false,
    /**
     * Stable server-instance id (the mDNS TXT `id`), persisted server-side so it survives restarts.
     * Clients compare it on reconnect to tell a restart of the *same* server (stay signed in) from a
     * *different* server (clean re-auth).
     */
    @SerialName("instanceId")
    val instanceId: String,
    /**
     * The [Permission.wireKey]s this server enforces. Clients render a permission toggle only for an
     * advertised key, because a patch naming a flag an older server does not know would be decoded there
     * as a whole `UserPermissions` with every other flag at its default. Absent from servers older than
     * the permission split, which therefore read as `{"canEdit"}`.
     */
    @SerialName("permissionFlags")
    val permissionFlags: Set<String> = ["canEdit"],
    /**
     * The [ServerFeature.wireKey]s this server supports. Empty from a server older than this field, whose [version]
     * then says what it can do. A key a client has never heard of names something that client can't offer either.
     */
    @SerialName("features")
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val features: Set<String> = [],
)

/** The known permissions this server advertises; keys this build has never heard of are dropped. */
fun ServerInfo.advertisedPermissions(): Set<Permission> =
    permissionFlags
        .map(Permission::fromWireKey)
        .filterNot { it == Permission.UNKNOWN }
        .toSet()
