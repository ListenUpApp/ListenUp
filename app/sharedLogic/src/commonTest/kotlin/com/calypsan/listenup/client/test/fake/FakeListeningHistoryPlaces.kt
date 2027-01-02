package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.ListeningHistory
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** A history nothing has been heard in, which still names places: books without chapters. */
internal object FakeListeningHistoryPlaces : ListeningHistoryRepository {
    override fun observe(bookId: String?): Flow<ListeningHistory> = emptyFlow()

    override fun observeTotals(bookId: String): Flow<ListeningTotals?> = emptyFlow()

    override suspend fun placeIn(
        bookId: String,
        bookMs: Long,
    ): HistoryPlace =
        HistoryPlace(bookId = bookId, chapterNumber = null, chapterTitle = null, inChapterMs = bookMs, bookMs = bookMs)
}
