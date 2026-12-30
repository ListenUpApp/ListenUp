package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.result.valueOrNull
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.partPlayedBy
import com.calypsan.listenup.core.BookId

/**
 * What an assistant calls a book that it plays, resumes or changes something about: by the story of it that is what
 * plays, or that Play goes on with, else by its title.
 */
class PlayedName internal constructor(
    private val session: PlayerSession,
    private val positions: PlaybackPositionRepository,
    private val partsOnRecord: PartsOnRecord,
    private val books: BookRepository,
) {
    /** The name [bookId] goes by now, or null when this device doesn't have the book. */
    suspend fun of(bookId: BookId): String? {
        val title = books.getBookListItem(bookId.value)?.title ?: return null
        val part =
            partsOnRecord.partPlayedBy(
                place = positions.get(bookId).valueOrNull(),
                loadedPart = session.playingPart.value?.takeIf { it.bookId == bookId },
                // A book on its way to the player is not in it yet, so its saved place still says what will play.
                isHeld = (session.state.value as? PlayerSessionState.Loaded)?.isHeldAs(bookId) == true,
            )
        return part?.name ?: title
    }

    private fun PlayerSessionState.Loaded.isHeldAs(id: BookId): Boolean = bookId == id && isEngineBound
}
