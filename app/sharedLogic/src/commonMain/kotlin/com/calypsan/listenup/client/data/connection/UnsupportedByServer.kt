package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult

/** Whether the server is known, and known not to support [feature]. */
internal fun ServerAbilities?.lacks(feature: ServerFeature): Boolean = this != null && feature !in this

/**
 * The refusal of what needs [feature], for a server that doesn't support it or, for a write, was never asked. Nothing
 * has been sent, written or queued.
 */
internal fun unsupportedByServer(feature: ServerFeature): AppResult.Failure =
    AppResult.Failure(TransportError.ServerTooOld(debugInfo = "the server doesn't support '${feature.wireKey}'"))
