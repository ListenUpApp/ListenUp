package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * How much later than its own time the server may store a mark it dated itself: it reads its clock once for the time and
 * once for the row.
 */
private const val STORED_WITHIN_MS = 5_000L

/**
 * The last mark this device sent for each part since the app started, and what the server made of it. The server gives a
 * mark from a device whose clock is ahead a time of its own, so the times alone don't tell whose a mark is.
 */
internal class SentPartMarks {
    private val byId = MutableStateFlow<Map<String, SentPartMark>>(emptyMap())

    /** The last mark sent under [id], or null. */
    fun last(id: String): SentPartMark? = byId.value[id]

    /** Notes that [sent] is on its way, or has been stored, under [id]. */
    fun note(
        id: String,
        sent: SentPartMark,
    ) = byId.update { it + (id to sent) }

    /** Whether [row] is the server's copy of [finish], which this device made. */
    fun isServersCopy(
        row: ReadingOrderPartMarkEntity,
        finish: ReadingOrderPartMarkEntity,
    ): Boolean {
        val sent = last(row.id) ?: return false
        val stored = sent.stored ?: return false
        return sent.mutation.finishedAt == finish.finishedAt &&
            row.finishedAt == stored.finishedAt &&
            row.revision == stored.revision
    }
}

/**
 * A mark sent to the server.
 *
 * @property saidAt when the reader said it, by this device's clock. A row older than this is what was there before it,
 *   put back by an undo.
 * @property replaced another device's mark that it took the place of.
 * @property stored the server's copy of it, once that is known.
 */
internal data class SentPartMark(
    val mutation: ReadingOrderPartMarkMutation,
    val saidAt: Long,
    val replaced: ReadingOrderPartMarkSyncPayload? = null,
    val stored: ReadingOrderPartMarkSyncPayload? = null,
) {
    /** Whether [mark], which the server holds, is this one. */
    fun isStoredAs(mark: ReadingOrderPartMarkSyncPayload): Boolean =
        if (stored != null) mark.revision == stored.revision else mark.isCopyOf(mutation)
}

/** Whether the server holds this because it was sent [mutation]: the same times, or its own where those lay ahead. */
internal fun ReadingOrderPartMarkSyncPayload.isCopyOf(mutation: ReadingOrderPartMarkMutation): Boolean =
    isCopy(finishedAt, of = mutation.finishedAt) && isCopy(countsFrom, of = mutation.countsFrom)

private fun ReadingOrderPartMarkSyncPayload.isCopy(
    time: Long?,
    of: Long?,
): Boolean = time == of || (time != null && of != null && time < of && updatedAt - time in 0..STORED_WITHIN_MS)
