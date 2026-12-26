package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.domain.version.Semver
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import com.calypsan.listenup.client.domain.repository.ServerSupportRefresh
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/** The wait before the second question; each one after waits twice as long, up to [LONGEST_RETRY_WAIT]. */
private val FIRST_RETRY_WAIT = 2.seconds
private val LONGEST_RETRY_WAIT = 5.minutes

/** How many questions in a row a connected server may leave open before its version answers for it. */
private const val QUESTIONS_BEFORE_VERSION_COUNTS = 3

/** The last server that doesn't list what it supports. The version of a later one doesn't tell, only its answer does. */
private val LAST_JUDGED_BY_VERSION = Semver(major = 0, minor = 9, patch = 21)

/**
 * The [ServerSupport] answer, from what the server said last ([store]), and what keeps that current: it asks the
 * server again whenever the app connects to it, when a response carries another version than the one it knows
 * ([peerVersion]), and when the listener taps an option that is grayed out ([askAgain]). So an upgraded server is
 * noticed without restarting the app.
 *
 * While the app is connected and the server hasn't answered, it keeps asking, with a growing wait in between. A server
 * too old to list what it supports ([LAST_JUDGED_BY_VERSION]) is judged by the version its responses on this connection
 * carry ([sawVersion]) once it has left [QUESTIONS_BEFORE_VERSION_COUNTS] questions open, so that nothing waits for it forever; the questions go on, and
 * a real answer replaces that judgment. A newer one is never judged: it may well support what it was taken not to, and
 * an edit refused on such a guess is lost.
 *
 * It asks at the active address, which away from home is the remote one.
 */
internal class ServerSupportMonitor(
    private val store: ServerAbilitiesStore,
    private val peerVersion: StateFlow<String?>,
    private val engineState: SyncEngineState,
    private val instanceRepository: InstanceRepository,
    private val serverConfig: ServerConfig,
    private val scope: CoroutineScope,
) : ServerSupport,
    ConnectedServerAnswer,
    ServerSupportRefresh {
    private val answer = MutableStateFlow<Answer?>(null)
    private val seen = MutableStateFlow<SeenVersion?>(null)
    private val questions = Channel<Unit>(Channel.CONFLATED)

    override val isKnown: Boolean get() = store.serverAbilities.value != null

    override fun supports(feature: ServerFeature): Boolean = store.serverAbilities.value?.contains(feature) == true

    override fun observe(feature: ServerFeature): Flow<Boolean> =
        store.serverAbilities.map { it?.contains(feature) == true }.distinctUntilChanged()

    override val answers: Flow<Unit> = answer.filterNotNull().map { }

    override fun abilities(): ServerAbilities? {
        val engine = engineState.value
        return answer.value
            ?.takeIf { engine.connection is ConnectionState.Connected && it.connection == engine.connectionCount }
            ?.takeUnless { it.isFromBeforeAnUpdate(peerVersion.value) }
            ?.abilities
    }

    override fun askAgain() {
        val _ = questions.trySend(Unit)
    }

    /**
     * A response carried [version]. It counts for the connection that is open now and no other: before the next one opens
     * the server may have been updated, and on an iPhone opening it tells no version.
     */
    fun sawVersion(version: String) {
        val engine = engineState.value
        if (engine.connection is ConnectionState.Connected) seen.value = SeenVersion(version, engine.connectionCount)
    }

    /** The version the server's responses have carried since this connection opened, or null when none has yet. */
    fun versionOnThisConnection(): String? {
        val engine = engineState.value
        return seen.value
            ?.takeIf { engine.connection is ConnectionState.Connected && it.connection == engine.connectionCount }
            ?.version
    }

    /** Starts keeping the answer current. Call once at app start. */
    fun start() {
        val connections =
            engineState
                .observe()
                .filter { it.connection is ConnectionState.Connected }
                .map { it.connectionCount }
                .distinctUntilChanged()
        val otherVersions = peerVersion.filterNotNull().filter { it != store.serverAbilities.value?.version }
        scope.launch { merge(connections, otherVersions).collect { askAgain() } }
        scope.launch {
            questions.consumeEach { askUntilAnswered() }
        }
    }

    private suspend fun askUntilAnswered() {
        var wait = FIRST_RETRY_WAIT
        var leftOpen = 0
        while (!askServer()) {
            if (engineState.value.connection !is ConnectionState.Connected) return
            leftOpen++
            if (leftOpen >= QUESTIONS_BEFORE_VERSION_COUNTS) tryCountingByVersion()
            val isAskedAgain = withTimeoutOrNull(wait) { questions.receive() } != null
            wait = if (isAskedAgain) FIRST_RETRY_WAIT else (wait * 2).coerceAtMost(LONGEST_RETRY_WAIT)
        }
    }

    /** Asks once; whether the connected server answered. One that doesn't leaves the last answer standing. */
    private suspend fun askServer(): Boolean {
        val connection = engineState.value.connectionCount
        return try {
            val url = serverConfig.getActiveUrl() ?: return false
            val reply = instanceRepository.verifyServer(url.value)
            // The app may have moved to another address, or another server, while this one was slow to answer.
            if (serverConfig.getActiveUrl() != url) return askServer()
            when (reply) {
                is AppResult.Success -> {
                    keep(ServerAbilities(reply.data.serverInfo), connection)
                }

                is AppResult.Failure -> {
                    logger.debug { "Server didn't say what it supports: ${reply.error.code}" }
                    false
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Couldn't find out what the server supports" }
            false
        }
    }

    /** [countByVersion], unless what it needs can't be read or kept now: then the next open question tries again. */
    private suspend fun tryCountingByVersion() {
        try {
            countByVersion()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Couldn't go by the server's version" }
        }
    }

    /**
     * Counts the connected server's version as its answer. The last answer it gave at that same version still holds, and
     * says more.
     */
    private suspend fun countByVersion() {
        val engine = engineState.value
        val version = versionOnThisConnection() ?: return
        if (!listsNothing(version) || abilities() != null) return
        val known = store.serverAbilities.value
        val judged =
            known?.takeIf { it.version == version }
                ?: ServerAbilities(
                    instanceId = serverConfig.getConnectedServerId() ?: known?.instanceId.orEmpty(),
                    version = version,
                    features = emptySet(),
                )
        logger.info { "Server doesn't say what it supports; going by its version $version" }
        val _ = keep(judged, engine.connectionCount)
    }

    /** Whether a server of [version] is too old to list what it supports. One that can't be read may be newer. */
    private fun listsNothing(version: String): Boolean =
        Semver.parseOrNull(version)?.let { it <= LAST_JUDGED_BY_VERSION } == true

    /** Keeps [abilities] as what the server said on [connection]; false when they are another server's. */
    private suspend fun keep(
        abilities: ServerAbilities,
        connection: Int,
    ): Boolean {
        val connectedId = serverConfig.getConnectedServerId()
        if (connectedId != null && connectedId != abilities.instanceId) return false
        store.setServerAbilities(abilities)
        answer.value = Answer(abilities, connection, peerVersion = peerVersion.value)
        return true
    }

    private data class SeenVersion(
        val version: String,
        val connection: Int,
    )

    /** What the server said on [connection], while its responses carried [peerVersion]. */
    private data class Answer(
        val abilities: ServerAbilities,
        val connection: Int,
        val peerVersion: String?,
    ) {
        /** Whether responses carry another version by [now], which this answer doesn't know about. */
        fun isFromBeforeAnUpdate(now: String?): Boolean = now != null && now != peerVersion && now != abilities.version
    }
}
