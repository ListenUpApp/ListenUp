package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.dto.PreparePurpose
import com.calypsan.listenup.api.dto.PreparedPlayback
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.core.BookId

/** A server that knows [places], for tests that never play from it. */
class FakeServerPlaces : PlaybackPrepareRepository {
    val places = mutableMapOf<BookId, PlaybackPositionSyncPayload>()

    override suspend fun prepare(
        bookId: BookId,
        forceTranscode: Boolean,
        purpose: PreparePurpose,
    ): AppResult<PreparedPlayback> = error("Nothing plays from this server")

    override suspend fun getPosition(bookId: BookId): AppResult<PlaybackPositionSyncPayload?> =
        AppResult.Success(places[bookId])
}
