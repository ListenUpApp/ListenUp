package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * In-memory [AssistantAccessPreference]; [enabled] is the switch, which tests set and read directly. Null stands for
 * a switch not yet known (storage not read, or startup not settled), and emits nothing.
 */
class FakeAssistantAccessPreference(
    initial: Boolean? = false,
) : AssistantAccessPreference {
    val enabled = MutableStateFlow(initial)

    override val assistantAccessEnabled: Flow<Boolean> = enabled.filterNotNull()

    override suspend fun setAssistantAccessEnabled(enabled: Boolean) {
        this.enabled.value = enabled
    }
}
