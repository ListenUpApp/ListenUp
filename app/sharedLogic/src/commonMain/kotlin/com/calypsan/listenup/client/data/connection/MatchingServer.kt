package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.domain.repository.ServerSupportRefresh
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/**
 * The server of a client that it serves itself, as it does the web client: always as new as the app, so it supports
 * everything the app knows of and there is nothing to ask.
 */
internal object MatchingServer :
    ServerSupport,
    ServerAbilitiesStore,
    ConnectedServerAnswer,
    ServerSupportRefresh {
    private val everything =
        ServerAbilities(
            instanceId = "",
            version = "",
            features = ServerFeature.entries.mapTo(mutableSetOf()) { it.wireKey },
        )

    override val serverAbilities: StateFlow<ServerAbilities?> = MutableStateFlow(everything)

    override val answers: Flow<Unit> = emptyFlow()

    override fun abilities(): ServerAbilities = everything

    override val isKnown: Boolean = true

    override fun supports(feature: ServerFeature): Boolean = true

    override fun observe(feature: ServerFeature): Flow<Boolean> = flowOf(true)

    override suspend fun setServerAbilities(abilities: ServerAbilities) = Unit

    override fun askAgain() = Unit
}
