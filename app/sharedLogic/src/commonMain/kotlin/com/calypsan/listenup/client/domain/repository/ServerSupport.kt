package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.dto.ServerFeature
import kotlinx.coroutines.flow.Flow

/**
 * Whether the connected server can do a thing: the one place to ask before offering it.
 *
 * A server that was never reached supports nothing, so its options stay hidden until it answers. The last answer
 * stands while the server is out of reach and across restarts.
 */
internal interface ServerSupport {
    /** Whether the connected server has ever said what it supports. Until it has, a "no" from [supports] is a guess. */
    val isKnown: Boolean

    /** Whether the connected server supports [feature], as last known. */
    fun supports(feature: ServerFeature): Boolean

    /** [supports], and again each time the answer changes. */
    fun observe(feature: ServerFeature): Flow<Boolean>
}
