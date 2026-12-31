package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.connection.hostKey
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.core.ServerUrl
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Makes a verified server the app's server — and, when it is a DIFFERENT server from the one the
 * local library mirrors, signs out locally first.
 *
 * Every connect path routes through here (discovered server, manually entered address, invite
 * link), so there is one place that answers "is this the same server?". Identity is the server's
 * stable instance id, not its address: the same server at a new IP keeps everything, a different
 * server at a new address does not.
 *
 * The local sign-out is [LogoutUseCase.logoutLocally] — the same clean slate the Sign Out button
 * gives, which keeps downloads and preferences. Without it the old server's books, genres and sync
 * cursors survived the switch, the new server's events failed against them, and the library
 * showed empty.
 *
 * The comparison is against the server the local LIBRARY came from ([ServerConfig.getLibraryServerId]),
 * not only the current connection, which an adoption that was cut short may have forgotten.
 *
 * A different server at the address in use isn't somebody's choice, though: it may be a stranger's on another network,
 * or the same one installed again. Nothing is cleared for it until they sign in there, which [LibraryOwnerGuard] sees.
 *
 * An unidentified server ([instanceId] null — an invite whose server could not be verified) is
 * adopted without a wipe: guessing "different" would erase what may well be the same library.
 *
 * A server that somebody picks goes through [choose], which first asks [moveEveryone]: a device has one server for all
 * the people on it, so one of them can't take the others' away.
 */
class AdoptServerUseCase(
    private val serverConfig: ServerConfig,
    private val moveEveryone: suspend (url: String, instanceId: String?) -> ServerConnectError? = { _, _ -> null },
    private val localSignOut: suspend () -> Unit,
) {
    /**
     * Adopts the server that somebody picked: found on the network, typed in, or named by an invite. On a failure the
     * device is still on its old server and nothing has been forgotten.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException as [invoke] does.
     */
    suspend fun choose(
        url: String,
        instanceId: String?,
    ): AppResult<Unit> {
        moveEveryone(url, instanceId)?.let { return AppResult.Failure(it) }
        // Forgetting the old sign-in already takes the screen that asked for this away, and its coroutine with it.
        withContext(NonCancellable) { invoke(url, instanceId) }
        return AppResult.Success(Unit)
    }

    /**
     * Adopts the server reachable at [url], whose stable identity is [instanceId] when known.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when secure storage is out. Adopting
     *   again, this server or another, then starts from a clean library wherever the first try stopped.
     */
    suspend operator fun invoke(
        url: String,
        instanceId: String?,
    ) {
        if (instanceId != null) {
            // The library's origin decides, whatever became of the connection. The connection counts too:
            // an install from before the origin was recorded has nothing else, and the two differ only when an
            // earlier adoption was cut short.
            val knownServers = listOfNotNull(serverConfig.getLibraryServerId(), serverConfig.getConnectedServerId())
            if (knownServers.any { it != instanceId }) {
                if (isInUse(url)) {
                    labelLibrary()
                    follow(ServerUrl(url))
                    serverConfig.setServerUrl(ServerUrl(url))
                    return
                }
                localSignOut()
                // Before the label: if the rest is cut short, nobody can sign in to the old server and fill a
                // library labelled as the new one's.
                serverConfig.forgetServerAddress()
                // The old id beside the new address would pass for a replaced server, which signs the listener out.
                // After the address: an older install has only this id to say where its library came from.
                serverConfig.setConnectedServerId(null)
            } else if (knownServers.isNotEmpty()) {
                follow(ServerUrl(url))
            }
            // Before the address: once the app can reach this server, what it syncs must already be labelled as its.
            serverConfig.setLibraryServerId(instanceId)
        }
        serverConfig.setServerUrl(ServerUrl(url))
        if (instanceId != null) serverConfig.setConnectedServerId(instanceId)
    }

    /** Takes the library along to [url], where [ServerConfig.setServerUrl] alone would end the session. */
    private suspend fun follow(url: ServerUrl) {
        if (serverConfig.getServerUrl()?.let(::hostKey) == hostKey(url)) return
        serverConfig.updateLocalUrl(url)
        serverConfig.setActiveUrl(url)
    }

    /** Whether this device already reaches its server at [url], from home or from outside. */
    private suspend fun isInUse(url: String): Boolean =
        listOfNotNull(serverConfig.getServerUrl(), serverConfig.getRemoteUrl())
            .any { hostKey(it) == hostKey(ServerUrl(url)) }

    /**
     * Notes where a library from before that was recorded came from, while the connection still says so.
     *
     * @throws com.calypsan.listenup.core.SecureStorageUnavailableException when secure storage is out.
     */
    suspend fun labelLibrary() {
        if (serverConfig.getLibraryServerId() != null) return
        serverConfig.getConnectedServerId()?.let { serverConfig.setLibraryServerId(it) }
    }
}
