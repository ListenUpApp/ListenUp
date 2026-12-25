package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import kotlinx.coroutines.flow.Flow

/** Whether the options that need something of the server can be used. A ViewModel names the feature it asks about. */
fun interface FeatureAvailabilities {
    /** Whether [feature] can be used, and again each time that changes: after a server update, or a change of role. */
    fun observe(feature: ServerFeature): Flow<FeatureAvailability>
}
