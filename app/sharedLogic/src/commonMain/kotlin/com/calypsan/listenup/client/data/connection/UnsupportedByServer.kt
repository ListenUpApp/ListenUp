package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.ServerSupport

/** Whether the server is known, and known not to support [feature]. */
internal fun ServerAbilities?.lacks(feature: ServerFeature): Boolean = this != null && feature !in this

/** The refusal of what needs [feature], for a server that is known not to support it. Nothing has been sent. */
internal fun unsupportedByServer(feature: ServerFeature): AppResult.Failure =
    AppResult.Failure(TransportError.ServerTooOld(debugInfo = "the server doesn't support '${feature.wireKey}'"))

/**
 * The refusal of a write that needs [feature], once [ServerSupport.supports] has said no: the server is too old, or was
 * never reached, so that nobody knows. Nothing has been sent, written or queued.
 */
internal fun ServerSupport.refusalOf(feature: ServerFeature): AppResult.Failure =
    if (isKnown) {
        unsupportedByServer(feature)
    } else {
        AppResult.Failure(TransportError.ServerNeverReached(debugInfo = "needs '${feature.wireKey}'"))
    }
