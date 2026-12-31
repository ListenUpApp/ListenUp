package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.client.data.connection.ConnectionCoordinator
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.core.ServerUrl
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds

/**
 * The app's own [ServerConfig], which knows how far the [ConnectionCoordinator] has followed the address.
 *
 * The coordinator closes every connection a moment after the address changes. A person takes longer than that to sign
 * in; a test doesn't, and lost its sign-in to it.
 */
internal class FollowedServerConfig(
    private val real: ServerConfig,
) : ServerConfig by real {
    private val followed = MutableStateFlow<ServerUrl?>(null)

    override val activeUrl: StateFlow<ServerUrl?> = Followed(real.activeUrl, followed)

    /** Waits until the coordinator is done with the address in use. */
    suspend fun awaitFollowed() {
        withTimeout(15.seconds) { followed.first { it == real.activeUrl.value } }
    }
}

/** [addresses], noting in [followed] each one the coordinator is done with. Others collect them too. */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class Followed(
    private val addresses: StateFlow<ServerUrl?>,
    private val followed: MutableStateFlow<ServerUrl?>,
) : StateFlow<ServerUrl?> by addresses {
    override suspend fun collect(collector: FlowCollector<ServerUrl?>): Nothing {
        val isCoordinator = collector.javaClass.name.startsWith(ConnectionCoordinator::class.java.name)
        addresses.collect { address ->
            collector.emit(address)
            if (isCoordinator) followed.value = address
        }
    }
}
