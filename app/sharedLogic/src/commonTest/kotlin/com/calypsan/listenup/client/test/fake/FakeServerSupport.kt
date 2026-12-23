package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.repository.ServerSupport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** In-memory [ServerSupport]: what the server can do is [supported], every feature unless a test says otherwise. */
internal class FakeServerSupport(
    initial: Set<ServerFeature> = ServerFeature.entries.toSet(),
) : ServerSupport {
    val supported = MutableStateFlow(initial)

    override fun supports(feature: ServerFeature): Boolean = feature in supported.value

    override fun observe(feature: ServerFeature): Flow<Boolean> =
        supported.map { feature in it }.distinctUntilChanged()
}
