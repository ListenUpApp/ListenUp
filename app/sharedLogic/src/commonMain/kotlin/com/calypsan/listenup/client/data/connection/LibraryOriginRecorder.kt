package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

private val logger = KotlinLogging.logger {}

/**
 * Notes which server a library came from, where an older version didn't.
 *
 * At the start it is the one the device is connected to: nobody else can have taken the device to another yet. If that
 * wasn't noted either, it is the one that next accepts this session.
 */
internal class LibraryOriginRecorder(
    private val engineState: SyncEngineState,
    private val serverConfig: ServerConfig,
    private val instanceRepository: InstanceRepository,
    private val scope: CoroutineScope,
) {
    /** Call once at app start. */
    fun start() {
        scope.launch {
            attempt { serverConfig.getConnectedServerId() }
            engineState
                .observe()
                .filter { it.connection is ConnectionState.Connected }
                .map { it.connectionCount }
                .distinctUntilChanged()
                .collect { connection -> attempt { idOn(connection) } }
        }
    }

    /** Notes what [idOfServer] says. Whatever goes wrong, the next connection tries again. */
    private suspend fun attempt(idOfServer: suspend () -> String?) {
        try {
            if (serverConfig.getLibraryServerId() == null) idOfServer()?.let { serverConfig.setLibraryServerId(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Couldn't note which server the library came from" }
        }
    }

    /** The id of the server that accepted the session on [connection], unless that has ended by the time it answers. */
    private suspend fun idOn(connection: Int): String? {
        val address = serverConfig.getActiveUrl() ?: return null
        val answer = instanceRepository.verifyServer(address.value) as? AppResult.Success ?: return null
        val now = engineState.value
        val isStillOpen = now.connection is ConnectionState.Connected && now.connectionCount == connection
        return answer.data.serverInfo.instanceId
            .takeIf { isStillOpen && serverConfig.getActiveUrl() == address }
    }
}
