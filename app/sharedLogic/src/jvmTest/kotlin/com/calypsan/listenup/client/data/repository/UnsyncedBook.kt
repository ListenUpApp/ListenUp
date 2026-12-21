package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp

/** The least a book needs to be on this device, where the reader sees it, before anything has synced. */
internal fun unsyncedBook(id: String) =
    BookEntity(
        id = BookId(id),
        libraryId = LibraryId("test-library"),
        folderId = FolderId("test-folder"),
        title = id,
        sortTitle = id,
        subtitle = null,
        coverHash = null,
        totalDuration = 0,
        description = null,
        publishYear = null,
        publisher = null,
        language = null,
        isbn = null,
        asin = null,
        abridged = false,
        createdAt = Timestamp(1),
        updatedAt = Timestamp(1),
    )
