package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderParts
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakeReadingOrderRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** A [HomeRepositoryImpl] with nothing downloaded, in its first catch-up, unless a test says otherwise. */
internal fun homeRepositoryOf(
    bookRepository: BookRepository,
    playbackPositionDao: PlaybackPositionDao,
    downloadRepository: DownloadRepository = FakeDownloadRepository(),
    readingOrderParts: ReadingOrderParts = FakeReadingOrderRepository(),
    firstCatchUpRunning: Flow<Boolean> = flowOf(true),
): HomeRepositoryImpl =
    HomeRepositoryImpl(
        bookRepository = bookRepository,
        playbackPositionDao = playbackPositionDao,
        downloadRepository = downloadRepository,
        firstCatchUpRunning = firstCatchUpRunning,
        readingOrderParts = readingOrderParts,
    )
