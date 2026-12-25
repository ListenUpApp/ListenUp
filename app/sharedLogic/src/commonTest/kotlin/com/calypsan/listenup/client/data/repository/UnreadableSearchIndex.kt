package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.SearchDao
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock

/** A search index whose every read fails, as a damaged one's does. */
internal fun unreadableIndex(): SearchDao =
    mock {
        everySuspend { searchBooks(any(), any()) } throws IllegalStateException("index unreadable")
        everySuspend { searchContributors(any(), any()) } throws IllegalStateException("index unreadable")
        everySuspend { searchSeries(any(), any()) } throws IllegalStateException("index unreadable")
        everySuspend { searchTags(any(), any()) } throws IllegalStateException("index unreadable")
    }

/** The app's own search, reading [index]. */
internal fun searchRepositoryOver(index: SearchDao) =
    SearchRepositoryImpl(index, seriesDao = mock(), chapterDao = mock(), imageStorage = mock())
