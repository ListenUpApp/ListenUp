package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.RecordPositionResult
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload

/**
 * The log line for a position write the server kept its own row over, or null when the write landed.
 *
 * Positions are `lastPlayedAt`-wins on the server, and `lastPlayedAt` is this device's wall clock, so a
 * device whose clock runs behind loses writes it made later in real time — a finish among them. The
 * line carries the measured clock offset (server clock minus [deviceNowMs]) so the logs can show
 * whether skew explains a lost write before anyone builds causal ordering to fix it.
 */
internal fun describeSupersededPositionWrite(
    request: RecordPositionRequest,
    result: RecordPositionResult,
    deviceNowMs: Long,
): String? {
    if (result.accepted) return null
    if (request.lastPlayedAt == result.position.lastPlayedAt && holdsEveryTimeOf(request, result.position)) return null
    return "Position write superseded for book=${request.bookId}: " +
        "sent lastPlayedAt=${request.lastPlayedAt} pos=${request.positionMs} finished=${request.finished}; " +
        "server kept lastPlayedAt=${result.position.lastPlayedAt} pos=${result.position.positionMs}; " +
        "deviceClockOffsetMs=${result.serverNowMs - deviceNowMs}"
}

/**
 * Whether [request] sends one or more of the times that claim no newer listening, and [kept] holds them all. Such a
 * request always "loses" the lastPlayedAt guard, but it landed all the same.
 */
private fun holdsEveryTimeOf(
    request: RecordPositionRequest,
    kept: PlaybackPositionSyncPayload,
): Boolean {
    val sentAndHeld =
        [
            request.finishedCardDismissedAt to kept.finishedCardDismissedAt,
            request.listeningCountsFrom to kept.listeningCountsFrom,
            request.partsQuestionAt to kept.partsQuestionAt,
        ].mapNotNull { [sent, held] -> sent?.let { it to held } }
    return sentAndHeld.isNotEmpty() && sentAndHeld.all { [sent, held] -> held != null && held >= sent }
}
