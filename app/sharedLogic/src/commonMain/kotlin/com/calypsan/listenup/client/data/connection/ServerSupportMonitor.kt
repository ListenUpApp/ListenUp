package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ServerSupport
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * The [ServerSupport] answer, from what the server said last ([store]), and what keeps that current: it asks the
 * server again whenever the app connects to it, and when a response carries another version than the one it knows
 * ([peerVersion]). So an upgraded server is noticed without restarting the app.
 *
 * It asks at the active address, which away from home is the remote one.
 */
internal class ServerSupportMonitor(
    private val store: ServerAbilitiesStore,
    private val peerVersion: Flow<String?>,
    private val engineState: SyncEngineState,
    private val instanceRepository: InstanceRepository,
    private val serverConfig: ServerConfig,
    private val scope: CoroutineScope,
) : ServerSupport {
    override fun supports(feature: ServerFeature): Boolean = store.serverAbilities.value?.contains(feature) == true

    override fun observe(feature: ServerFeature): Flow<Boolean> =
        store.serverAbilities.map { it?.contains(feature) == true }.distinctUntilChanged()

    /** Starts keeping the answer current. Call once at app start. */
    fun start() {
        val connected =
            engineState
                .observe()
                .map { it.connection is ConnectionState.Connected }
                .distinctUntilChanged()
                .filter { it }
        val otherVersion = peerVersion.filterNotNull().filter { it != store.serverAbilities.value?.version }
        scope.launch { merge(connected, otherVersion).collect { askServer() } }
    }

    /** A server that doesn't answer leaves the last answer standing; the next connect asks again. */
    private suspend fun askServer() {
        try {
            val url = serverConfig.getActiveUrl() ?: return
            val answer = instanceRepository.verifyServer(url.value)
            // The app may have moved to another address, or another server, while this one was slow to answer.
            if (serverConfig.getActiveUrl() != url) return askServer()
            when (answer) {
                is AppResult.Success -> store.setServerAbilities(ServerAbilities(answer.data.serverInfo))
                is AppResult.Failure -> logger.debug { "Server didn't say what it supports: ${answer.error.code}" }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Couldn't find out what the server supports" }
        }
    }
}
