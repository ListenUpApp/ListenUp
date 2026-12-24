package com.calypsan.listenup.client.presentation.discover

import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.api.dto.activity.ListenSpan
import com.calypsan.listenup.api.dto.activity.RealListen
import com.calypsan.listenup.api.dto.activity.Sitting
import com.calypsan.listenup.api.dto.activity.groupIntoSittings
import com.calypsan.listenup.client.domain.history.sessionSpan

/**
 * The feed's listening rows as sittings: one line per sitting with a book, and none for a sitting too
 * short to be news.
 *
 * The server records one activity per closed playback span, so a single evening with a book (paused for
 * the kettle, resumed, paused again) arrives as a wall of entries, several of them seconds long. The
 * interesting fact is "Simon listened to Dungeon Crawler Carl for an hour", not the shape of his
 * interruptions; and an eight-second tap on the wrong book is not something to announce at all.
 *
 * What a sitting is, and how long one must be, is [groupIntoSittings] and [RealListen]: the same rule
 * Discover's "what others are listening to" reads on the server, so the two surfaces never disagree about
 * who really listened. A sitting of several short fragments is judged by its total.
 *
 * Each sitting keeps its newest row, in that row's place, carrying the sitting's listened time (time two
 * devices played at once counted once, see [com.calypsan.listenup.api.dto.activity.Sitting.listenedMs]);
 * the rest of the sitting's rows go. A listening row with no book is judged alone. Rows that are not listening
 * pass through untouched.
 *
 * Merging happens at READ time, deliberately. The `activities` table is append-only by design
 * (`ActivitySyncRepository` advances only revision/updatedAt on re-upsert, never domain fields), and
 * every viewer's client runs this over whatever it displays, so the feed reads correctly for other
 * people's sessions too, without mutating a log or touching the sync contract. Merging is per page, so a
 * sitting split across a pagination boundary stays split: a cosmetic edge, and it beats mutating durable
 * rows to fix it.
 */
internal fun List<ActivityUiModel>.asSittings(): List<ActivityUiModel> {
    val sittings =
        mapNotNull { activity ->
            activity.listenSpan()?.let { activity to it }
        }.groupIntoSittings { it.second }
    val shownInPlaceOf: Map<String, ActivityUiModel?> =
        sittings
            .flatMap { sitting ->
                val newest = sitting.parts.maxBy { [activity, _] -> activity.occurredAt }.first
                val shown = newest.copy(durationMs = sitting.listenedMs).takeIf { sitting.isRealListen }
                sitting.parts.map { [activity, _] -> activity.id to shown?.takeIf { activity.id == newest.id } }
            }.toMap()
    val shown =
        mapNotNull { activity ->
            when {
                activity.id in shownInPlaceOf -> shownInPlaceOf[activity.id]
                activity.isBooklessFleetingListen() -> null
                else -> activity
            }
        }
    val finishedIn =
        sittings
            .filter { it.isRealListen }
            .associate { sitting ->
                sitting.parts
                    .maxBy { [activity, _] -> activity.occurredAt }
                    .first.id to sitting
            }
    return shown.withFinishesAboveTheirSittings(finishedIn)
}

/**
 * Moves each finish directly above the sitting it ended. The credits rule finishes a book as the credits begin,
 * but the sitting's row is stamped when its last span closes, after them, so by time alone "finished" reads
 * below the listening that got there. A finish belongs to the sitting it falls in, the same window the server's
 * `SittingReconciler` uses to mark a sitting as the one that finished the read. A finish already above its
 * sitting, or belonging to none, keeps its place.
 */
private fun List<ActivityUiModel>.withFinishesAboveTheirSittings(
    sittingsByShownRow: Map<String, Sitting<Pair<ActivityUiModel, ListenSpan>>>,
): List<ActivityUiModel> {
    val moved = mutableSetOf<String>()
    val finishAbove: Map<String, ActivityUiModel> =
        withIndex()
            .mapNotNull { [index, row] ->
                val sitting = sittingsByShownRow[row.id] ?: return@mapNotNull null
                val finish =
                    drop(index + 1).firstOrNull { later ->
                        later.type == ActivityType.FINISHED_BOOK &&
                            later.userId == row.userId &&
                            later.bookId == row.bookId &&
                            later.occurredAt in sitting.startedAtMs..(sitting.endedAtMs + RealListen.SITTING_GAP_MS)
                    } ?: return@mapNotNull null
                moved += finish.id
                row.id to finish
            }.toMap()
    if (finishAbove.isEmpty()) return this
    return flatMap { row -> if (row.id in moved) [] else listOfNotNull(finishAbove[row.id], row) }
}

/** A listening row with no book has nothing to join, so it is judged alone: under a real listen, it is not news. */
private fun ActivityUiModel.isBooklessFleetingListen(): Boolean =
    type == ActivityType.LISTENING_SESSION && bookId == null && durationMs < RealListen.THRESHOLD_MS

/**
 * This row as a span of listening, or null when it is not one. A listening row's `occurredAt` is when its
 * span finished, so the span began [ActivityUiModel.durationMs] earlier.
 */
private fun ActivityUiModel.listenSpan(): ListenSpan? {
    val book = bookId ?: return null
    if (type != ActivityType.LISTENING_SESSION) return null
    return sessionSpan(userId = userId, bookId = book, endedAtMs = occurredAt, durationMs = durationMs)
}
