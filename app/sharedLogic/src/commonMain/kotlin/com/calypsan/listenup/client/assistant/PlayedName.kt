package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.playback.WhatPlays
import com.calypsan.listenup.core.BookId

/**
 * What an assistant calls a book that it plays, resumes or changes something about: by the story of it that is what
 * plays, or that Play goes on with, else by its title.
 */
class PlayedName internal constructor(
    private val whatPlays: WhatPlays,
    private val books: BookRepository,
) {
    /** The name [bookId] goes by now, or null when this device doesn't have the book. */
    suspend fun of(bookId: BookId): String? {
        val title = books.getBookListItem(bookId.value)?.title ?: return null
        return whatPlays.of(bookId).part?.name ?: title
    }
}
