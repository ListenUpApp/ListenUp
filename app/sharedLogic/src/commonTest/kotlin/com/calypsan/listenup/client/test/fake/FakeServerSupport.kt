package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.data.connection.ServerAbilities
import com.calypsan.listenup.client.data.connection.ServerAbilitiesStore
import com.calypsan.listenup.client.domain.repository.ServerSupport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** A server that supports everything this app knows of. */
internal val UP_TO_DATE_SERVER =
    ServerAbilities(
        instanceId = "server-1",
        version = "99.0.0",
        features = ServerFeature.entries.mapTo(mutableSetOf()) { it.wireKey },
    )

/** A server that says nothing about features, so only its [version] tells what it supports. */
internal fun serverRunning(version: String): ServerAbilities =
    ServerAbilities(instanceId = "server-1", version = version, features = emptySet())

/**
 * What the connected server can do, in memory: everything until a test sets [serverAbilities] to an older server
 * ([serverRunning]), or to null for one that was never reached.
 */
internal class FakeServerSupport(
    abilities: ServerAbilities? = UP_TO_DATE_SERVER,
) : ServerSupport,
    ServerAbilitiesStore {
    override val serverAbilities = MutableStateFlow(abilities)

    override fun supports(feature: ServerFeature): Boolean = serverAbilities.value?.contains(feature) == true

    override fun observe(feature: ServerFeature): Flow<Boolean> =
        serverAbilities.map { it?.contains(feature) == true }.distinctUntilChanged()

    override suspend fun setServerAbilities(abilities: ServerAbilities) {
        serverAbilities.value = abilities
    }

    override suspend fun forgetServerAbilities() {
        serverAbilities.value = null
    }
}
