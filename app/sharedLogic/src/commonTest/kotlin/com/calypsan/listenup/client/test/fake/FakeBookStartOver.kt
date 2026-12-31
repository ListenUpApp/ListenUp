package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.playback.BookStartOver
import com.calypsan.listenup.core.BookId

/** [BookStartOver] with nothing in the player: only the saved place in [positions] goes back. */
internal class FakeBookStartOver(
    private val positions: PlaybackPositionRepository,
) : BookStartOver {
    override suspend fun restart(bookId: BookId): AppResult<Unit> = positions.restartBook(bookId)

    override suspend fun markNotStarted(bookId: BookId): AppResult<Unit> = positions.discardProgress(bookId)
}
