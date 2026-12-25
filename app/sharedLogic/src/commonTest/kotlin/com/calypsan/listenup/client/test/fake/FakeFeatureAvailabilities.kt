package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Every option available until a test says otherwise, feature by feature: `availabilities[BEDTIME] = …`. */
internal class FakeFeatureAvailabilities : FeatureAvailabilities {
    private val byFeature =
        ServerFeature.entries.associateWith { MutableStateFlow<FeatureAvailability>(FeatureAvailability.Available) }

    operator fun set(
        feature: ServerFeature,
        availability: FeatureAvailability,
    ) {
        byFeature.getValue(feature).value = availability
    }

    override fun observe(feature: ServerFeature): Flow<FeatureAvailability> = byFeature.getValue(feature)
}
