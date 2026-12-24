package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.ListeningHistory
import com.calypsan.listenup.client.domain.history.ListeningTotals
import kotlinx.coroutines.flow.Flow

/**
 * The signed-in listener's own history, read from the listens this device already holds, so it works offline. The
 * span playing now joins it when it closes, at the next pause or seek.
 */
internal interface ListeningHistoryRepository {
    /** Every sitting, or only those with [bookId] when it is set. Re-emits as listening lands and at midnight. */
    fun observe(bookId: String?): Flow<ListeningHistory>

    /** What the listener's time with [bookId] adds up to, or null before their first real listen of it. */
    fun observeTotals(bookId: String): Flow<ListeningTotals?>

    /** [bookMs] in [bookId], with the chapter it falls in. */
    suspend fun placeIn(
        bookId: String,
        bookMs: Long,
    ): HistoryPlace
}
