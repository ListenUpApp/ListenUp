package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.ChapterInput
import com.calypsan.listenup.api.dto.ContributorUpdate
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.dto.profile.UpdateProfileRequest
import com.calypsan.listenup.client.data.connection.ServerAbilities
import com.calypsan.listenup.client.data.connection.lacks

/*
 * What is left of a request for a server that is known to lack some of its fields. Such a server ignores a field it
 * doesn't know and still answers "saved", so the field has to be left out here. The listener learns of it: an edit just
 * made is refused or says what wasn't kept, and one that was waiting goes back to showing what the server has.
 *
 * A server that was never asked (null) keeps every field: leaving one out on a guess would lose an edit that a newer
 * server takes.
 */

/** This patch without the settings [server] can't keep. */
internal fun UpdateUserPreferencesRequest.supportedBy(server: ServerAbilities?): UpdateUserPreferencesRequest =
    copy(
        clearDefaultSleepTimer =
            clearDefaultSleepTimer.takeUnless { server.lacks(ServerFeature.DEFAULT_SLEEP_TIMER_OFF) },
        bedtime = bedtime.takeUnless { server.lacks(ServerFeature.BEDTIME) },
        statsTimeZone = statsTimeZone.takeUnless { server.lacks(ServerFeature.STATS_TIME_ZONE) },
    )

/** These chapters without the part and book titles, or only without what was chosen for a part, if [server] can't keep them. */
internal fun List<ChapterInput>.supportedBy(server: ServerAbilities?): List<ChapterInput> =
    when {
        server.lacks(ServerFeature.CHAPTER_HEADINGS) -> {
            map { it.copy(partTitle = null, bookTitle = null, partOpening = null) }
        }

        server.lacks(ServerFeature.PART_OPENING) -> {
            map { it.copy(partOpening = null) }
        }

        else -> {
            this
        }
    }

/** This patch without "Narrated by AI", if [server] can't keep it. */
internal fun BookUpdate.supportedBy(server: ServerAbilities?): BookUpdate =
    copy(narratedByAi = narratedByAi.takeUnless { server.lacks(ServerFeature.NARRATED_BY_AI) })

/** This patch without the photo's frame, if [server] can't keep one. */
internal fun ContributorUpdate.supportedBy(server: ServerAbilities?): ContributorUpdate =
    copy(imageFrame = imageFrame.takeUnless { server.lacks(ServerFeature.IMAGE_FRAMING) })

/** This patch without the avatar's frame, if [server] can't keep one. */
internal fun UpdateProfileRequest.supportedBy(server: ServerAbilities?): UpdateProfileRequest =
    copy(avatarFrame = avatarFrame.takeUnless { server.lacks(ServerFeature.IMAGE_FRAMING) })

/**
 * This position without the start and finish days, and what it says about parts in reading orders, as far as [server]
 * can't keep them. The finish itself stays.
 */
internal fun RecordPositionRequest.supportedBy(server: ServerAbilities?): RecordPositionRequest {
    val withDays =
        copy(
            startedAt = startedAt.takeUnless { server.lacks(ServerFeature.START_DAY) },
            finishedAt = finishedAt.takeUnless { server.lacks(ServerFeature.FINISH_DAY) },
        )
    return if (server.lacks(ServerFeature.READING_ORDER_PARTS)) withDays.withoutParts() else withDays
}

/** This position with nothing in it that only a server that knows parts in reading orders can keep. */
internal fun RecordPositionRequest.withoutParts(): RecordPositionRequest =
    copy(readingOrderEntryId = null, listeningCountsFrom = null, partsQuestionAt = null, finishRecordedAt = null)
