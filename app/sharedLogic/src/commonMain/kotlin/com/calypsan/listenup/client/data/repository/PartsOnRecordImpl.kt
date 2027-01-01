package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.ListeningEventDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkDao
import com.calypsan.listenup.client.domain.readingorder.BookListening
import com.calypsan.listenup.client.domain.readingorder.BookStretch
import com.calypsan.listenup.client.domain.readingorder.HeardWhen
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.SavedPlace
import com.calypsan.listenup.client.domain.readingorder.lastHeard
import com.calypsan.listenup.client.domain.readingorder.partProgressOf
import com.calypsan.listenup.client.domain.readingorder.placeToGoOnFrom
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.playback.toPlayingPart
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** [PartsOnRecord] from Room, so a part starts without the network. */
internal class PartsOnRecordImpl(
    private val partDao: ReadingOrderPartDao,
    private val markDao: ReadingOrderPartMarkDao,
    private val bookDao: BookDao,
    private val playbackPositionDao: PlaybackPositionDao,
    private val listeningEventDao: ListeningEventDao,
) : PartsOnRecord {
    override fun observeAll(): Flow<Map<ReadingOrderEntryId, PlayingPart>> =
        partDao.observeLive().map { stored -> stored.mapNotNull { playingPart(it) }.associateBy { it.entryId } }

    override suspend fun find(entryId: ReadingOrderEntryId): PlayingPart? {
        val stored = partDao.findById(entryId.value)?.takeIf { it.deletedAt == null } ?: return null
        return playingPart(stored)
    }

    private suspend fun playingPart(stored: ReadingOrderPartEntity): PlayingPart? {
        val bookDurationMs = bookDao.totalDurationOf(BookId(stored.bookId))
        return stored.toEntry(bookDurationMs).takeUnless { it.isOutOfReach }?.toPlayingPart(bookDurationMs ?: 0L)
    }

    override suspend fun lastPlaceIn(
        part: PlayingPart,
        saved: SavedPlace?,
    ): Long? =
        placeToGoOnFrom(
            part = BookStretch(part.startMs, part.endMs),
            book = listeningTo(part.bookId).copy(place = saved),
            mark = markDao.liveForEntry(part.entryId.value).toMark(),
            entryId = part.entryId,
        )

    override suspend fun isFinished(part: PlayingPart): Boolean =
        partProgressOf(
            part = BookStretch(part.startMs, part.endMs),
            book = listeningTo(part.bookId),
            mark = markDao.liveForEntry(part.entryId.value).toMark(),
        ) is PartProgress.Finished

    private suspend fun listeningTo(bookId: BookId): BookListening =
        listeningByBook(
            spans = listeningEventDao.heardSpans([bookId]),
            places = playbackPositionDao.readingProgress([bookId]),
        )[bookId] ?: BookListening()

    override fun observeLastHeard(part: PlayingPart): Flow<HeardWhen?> =
        combine(
            listeningEventDao.observeHeardSpans([part.bookId]),
            playbackPositionDao.observeReadingProgress([part.bookId]),
            markDao.observeLive(),
        ) { spans, places, marks ->
            lastHeard(
                part = BookStretch(part.startMs, part.endMs),
                book = listeningByBook(spans, places)[part.bookId] ?: BookListening(),
                mark = marks.firstOrNull { it.entryId == part.entryId.value }.toMark(),
            )
        }.distinctUntilChanged()
}
