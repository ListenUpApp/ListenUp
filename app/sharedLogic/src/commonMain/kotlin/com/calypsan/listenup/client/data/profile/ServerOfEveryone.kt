package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.client.data.connection.hostKey
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.core.ServerUrl

/**
 * The one server that everybody on this device uses, for the profile in [home] to move.
 *
 * Its address may change, which helps them all. Another server in its place would take theirs away, so only somebody
 * alone on the device may choose one.
 *
 * A server with a new id at the address they already use was installed again. The one their libraries came from is gone
 * for all of them, so it is taken; refusing it would leave nobody a way in. Each library catches up when it next opens.
 */
internal class ServerOfEveryone(
    private val registry: ProfileRegistry,
    private val home: ProfileHome,
    private val config: ServerConfig,
) {
    /**
     * Notes that everybody's server is now at [url], or says why this device can't use the one there, whose id is
     * [instanceId]. An id that isn't known is neither the same nor another one, so nothing moves for it.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when storage can't say which server is theirs.
     */
    suspend fun moveTo(
        url: String,
        instanceId: String?,
    ): ServerConnectError? {
        if (registry.profiles().all { it.home == home }) return null
        val known = registry.server()
        val theirUrl = config.getServerUrl()?.value ?: known?.url ?: return null
        val theirId = config.getConnectedServerId() ?: known?.instanceId
        val isTheirAddress =
            listOfNotNull(theirUrl, config.getRemoteUrl()?.value ?: known?.remoteUrl)
                .any { hostKey(ServerUrl(it)) == hostKey(ServerUrl(url)) }
        val isAnother = instanceId != null && theirId != null && instanceId != theirId
        return when {
            isAnother && !isTheirAddress -> {
                ServerConnectError
                    .OthersUseAnotherServer(debugInfo = "This device's server is $theirId, not $instanceId")
            }

            !isTheirAddress && (instanceId == null || theirId == null) -> {
                ServerConnectError.VerificationFailed(debugInfo = "Can't tell whether $url is this device's server")
            }

            else -> {
                val before = known.takeUnless { isAnother } ?: KnownServer(url)
                val moved = before.copy(url = url, instanceId = instanceId ?: theirId)
                // Whoever is added next starts on this one, so it must not wait until somebody's library closes.
                registry.rememberServer(moved)
                null
            }
        }
    }
}
