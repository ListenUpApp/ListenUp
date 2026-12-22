package com.calypsan.listenup.client.features.settings.search

import com.calypsan.listenup.client.design.components.Landing
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/**
 * A setting to open a page at, chosen in Search in Settings. Part of the page's route, so the page still knows where
 * to land when Android rebuilds it before it got there.
 */
@Serializable
data class SettingLanding(
    @SerialName("setting") val setting: SettingId,
    @SerialName("visit") override val visit: String,
) : Landing {
    override val anchor: Any get() = setting

    /** Makes landings. */
    companion object {
        /** One new visit to [setting]. */
        fun on(setting: SettingId): SettingLanding = SettingLanding(setting, visit = Uuid.random().toString())
    }
}
