package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.client.domain.version.Semver
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the server [instanceId] last said it can do.
 *
 * [features] is kept as it was sent, keys this build doesn't know included: after an app update they may be known.
 */
@Serializable
internal data class ServerAbilities(
    @SerialName("instanceId") val instanceId: String,
    @SerialName("version") val version: String,
    @SerialName("features") val features: Set<String>,
    /** Whether anyone may ask for an account there. */
    @SerialName("takesNewAccounts") val takesNewAccounts: Boolean = false,
) {
    constructor(info: ServerInfo) :
        this(info.instanceId, info.version, info.features, info.registrationPolicy != RegistrationPolicy.CLOSED)

    /**
     * Whether [feature] is among them. What a server says it can do is all it can do; only for one too old to say
     * does its version tell.
     */
    operator fun contains(feature: ServerFeature): Boolean {
        if (features.isNotEmpty()) return feature.wireKey in features
        val since = feature.since?.let(Semver::parseOrNull) ?: return false
        val current = Semver.parseOrNull(version) ?: return false
        return current >= since
    }
}

/** Keeps the connected server's [ServerAbilities] across restarts, and drops them when the server changes. */
internal interface ServerAbilitiesStore {
    /** The connected server's, or null when it was never asked. */
    val serverAbilities: StateFlow<ServerAbilities?>

    /** Keeps [abilities], unless this device is connected to another server than theirs by now. */
    suspend fun setServerAbilities(abilities: ServerAbilities)
}
