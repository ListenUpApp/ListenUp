package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory [AssistantAccessPreference]; [enabled] is the switch, which tests set and read directly. */
class FakeAssistantAccessPreference(
    initial: Boolean = false,
) : AssistantAccessPreference {
    val enabled = MutableStateFlow(initial)

    override val assistantAccessEnabled = enabled

    override suspend fun setAssistantAccessEnabled(enabled: Boolean) {
        this.enabled.value = enabled
    }
}
