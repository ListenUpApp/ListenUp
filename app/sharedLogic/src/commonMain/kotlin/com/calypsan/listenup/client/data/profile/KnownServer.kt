package com.calypsan.listenup.client.data.profile

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The server the people on this device use, for a new profile to start on. */
@Serializable
internal data class KnownServer(
    @SerialName("url") val url: String,
    @SerialName("remoteUrl") val remoteUrl: String? = null,
    @SerialName("instanceId") val instanceId: String? = null,
    /** Whether anyone could ask for an account there, as last known. */
    @SerialName("takesNewAccounts") val takesNewAccounts: Boolean = false,
)
