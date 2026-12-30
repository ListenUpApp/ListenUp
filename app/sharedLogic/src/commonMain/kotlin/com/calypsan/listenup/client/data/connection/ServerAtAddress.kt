package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig

/**
 * Tells whether the open library's own server answers at this device's address, or another: somebody else's on their
 * network, one that got the address since, or the same one installed again.
 */
internal class ServerAtAddress(
    private val config: ServerConfig,
    private val instances: InstanceRepository,
) {
    /**
     * The id of the server that answers, when it isn't the one the library came from. Null for its own server, and
     * while that can't be told: nobody answers, or nothing says where the library came from.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when storage can't say where it came from.
     */
    suspend fun anotherId(): String? {
        val own = config.getLibraryServerId() ?: config.getConnectedServerId() ?: return null
        val address = config.getActiveUrl() ?: return null
        return when (val answer = instances.verifyServer(address.value)) {
            is AppResult.Success -> {
                answer.data.serverInfo.instanceId
                    .takeIf { it != own }
            }

            is AppResult.Failure -> {
                null
            }
        }
    }
}
