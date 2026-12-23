package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult

/**
 * The refusal of a write that needs [feature], for a server that doesn't support it or was never asked. Nothing has
 * been written or queued. The screens don't offer such a write; this is what stops one they missed.
 */
internal fun unsupportedByServer(feature: ServerFeature): AppResult.Failure =
    AppResult.Failure(TransportError.ContractMismatch(detail = "the server doesn't support '${feature.wireKey}'"))
