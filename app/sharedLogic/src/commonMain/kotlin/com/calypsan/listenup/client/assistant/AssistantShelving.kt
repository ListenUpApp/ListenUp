package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrElse
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.first

/**
 * The listener's own shelves, for every platform's assistant: listed, and added to. Never another listener's shelf,
 * and never a collection (collections are the admin's, and only admins write them); a book held for review is refused
 * by the shelf write itself. Whose shelves they are is [signIn]'s to answer.
 */
class AssistantShelving(
    private val shelves: ShelfRepository,
    private val books: BookRepository,
    private val signIn: AssistantSignIn,
) {
    /** The signed-in listener's own shelves, most recently changed first. */
    suspend fun myShelves(): AppResult<List<Shelf>> {
        val listener = signIn.signedIn().getOrElse { return AppResult.Failure(it) }
        return AppResult.Success(ownShelves(listener))
    }

    /**
     * Put [bookId] on [shelfId], one of the listener's own shelves. A book already there is left where it is and is
     * still an answer, not an error.
     */
    suspend fun addToShelf(
        bookId: String,
        shelfId: String,
    ): AppResult<BookShelved> {
        val book = AssistantRequests.bookId(bookId).getOrElse { return AppResult.Failure(it) }
        val shelfToAddTo = AssistantRequests.shelfId(shelfId).getOrElse { return AppResult.Failure(it) }
        val listener = signIn.signedIn().getOrElse { return AppResult.Failure(it) }
        val shelf =
            ownShelves(listener).firstOrNull { it.id == shelfToAddTo }
                ?: return AppResult.Failure(ShelfError.NotFound(debugInfo = "shelfId=$shelfId"))
        if (!books.observeIsBookLive(book.value).first()) {
            return AppResult.Failure(BookError.NotFound(debugInfo = "bookId=$bookId"))
        }
        val added = shelves.addBooksToShelf(shelf.id, [book]).getOrElse { return AppResult.Failure(it) }
        return AppResult.Success(BookShelved(shelf = shelf, bookId = book, wasAlreadyOnShelf = added == 0))
    }

    /** [listener]'s shelves, and only theirs: the owner check holds even if the mirror ever carried another's. */
    private suspend fun ownShelves(listener: UserId): List<Shelf> =
        shelves.observeMyShelves(listener.value).first().filter { it.ownerId == listener.value }
}

/** A book [AssistantShelving.addToShelf] put on one of the listener's shelves. */
data class BookShelved(
    /** The shelf the book is on. */
    val shelf: Shelf,
    /** The book. */
    val bookId: BookId,
    /** Whether the book was already on the shelf, so nothing changed. */
    val wasAlreadyOnShelf: Boolean,
)
