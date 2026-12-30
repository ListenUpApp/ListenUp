package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig

/** Whose server answers at this device's address. */
internal sealed interface ServerHere {
    /** The one the open library came from, or nothing says which that is. */
    data object Own : ServerHere

    /**
     * Not that one, but the server called [instanceId]: somebody else's on their network, one that got the address
     * since, or the same one installed again.
     */
    data class Another(
        val instanceId: String,
    ) : ServerHere

    /** Nobody says, for now. It is no reason to end anything, nor to send anything that only its own should see. */
    data object Unknown : ServerHere
}

/** Tells whether the open library's own server answers at this device's address. */
internal class ServerAtAddress(
    private val config: ServerConfig,
    private val instances: InstanceRepository,
) {
    /**
     * Asks whoever is at the address in use.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when storage can't say where the library
     *   came from.
     */
    suspend fun ask(): ServerHere {
        val own = ownId() ?: return ServerHere.Own
        val address = config.getActiveUrl() ?: return ServerHere.Unknown
        return at(address.value, own)
    }

    /** Whether the server at [url] says it is another than the library's. False while it doesn't say. */
    suspend fun isAnotherAt(url: String): Boolean {
        val own = ownId() ?: return false
        return at(url, own) is ServerHere.Another
    }

    private suspend fun ownId(): String? = config.getLibraryServerId() ?: config.getConnectedServerId()

    private suspend fun at(
        url: String,
        own: String,
    ): ServerHere =
        when (val answer = instances.verifyServer(url)) {
            is AppResult.Success -> {
                val id = answer.data.serverInfo.instanceId
                if (id == own) ServerHere.Own else ServerHere.Another(id)
            }

            is AppResult.Failure -> {
                ServerHere.Unknown
            }
        }
}
