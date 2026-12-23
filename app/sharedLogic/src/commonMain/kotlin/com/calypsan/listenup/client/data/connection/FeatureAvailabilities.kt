package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.UserRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * What a screen tells the listener about an option that needs something of the server: the one place that turns what
 * the server said it can do ([store]) and who is asking into a [FeatureAvailability].
 */
internal class FeatureAvailabilities(
    private val store: ServerAbilitiesStore,
    private val userRepository: UserRepository,
) {
    /** Whether [feature] can be used, and again each time that changes: after a server update, or a change of role. */
    fun observe(feature: ServerFeature): Flow<FeatureAvailability> =
        combine(store.serverAbilities, userRepository.observeIsAdmin()) { abilities, isAdmin ->
            when {
                abilities == null -> {
                    FeatureAvailability.ServerUnknown
                }

                feature in abilities -> {
                    FeatureAvailability.Available
                }

                else -> {
                    FeatureAvailability.NeedsNewerServer(
                        neededVersion = feature.since,
                        serverVersion = abilities.version,
                        isAdmin = isAdmin,
                    )
                }
            }
        }.distinctUntilChanged()
}
