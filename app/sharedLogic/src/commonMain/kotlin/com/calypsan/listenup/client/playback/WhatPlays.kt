package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.valueOrNull
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** What Play of a book plays, for everything that names it or picks it: a name must be that of what then plays. */
internal class WhatPlays(
    private val session: PlayerSession,
    private val positions: PlaybackPositionRepository,
    private val partsOnRecord: PartsOnRecord,
) {
    /** What Play of [bookId] plays now. */
    suspend fun of(bookId: BookId): PlayedNext =
        session.playChoice.of(bookId, positions.get(bookId).valueOrNull(), partsOnRecord::find)

    /** What Play of [bookId] plays, live. The parts are read when one is edited, not at every place that is saved. */
    fun observe(bookId: BookId): Flow<PlayedNext> =
        combine(
            flow = positions.observe(bookId),
            flow2 = partsOnRecord.observeAll(),
            flow3 = session.state,
            flow4 = session.playingPart,
            flow5 = session.pendingStartMs,
        ) { place, known, _, _, _ -> session.playChoice.of(bookId, place, known::get) }.distinctUntilChanged()
}
