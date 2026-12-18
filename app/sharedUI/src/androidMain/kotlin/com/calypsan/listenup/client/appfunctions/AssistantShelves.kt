package com.calypsan.listenup.client.appfunctions

import androidx.appfunctions.AppFunctionInvalidArgumentException
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.first

/**
 * The listener's own shelves, for the assistant functions: listed, and added to. Never another listener's shelf, and
 * never a collection (collections are the admin's, and only admins write them); a book held for review is refused
 * by the shelf write itself.
 */
internal class AssistantShelves(
    private val shelves: ShelfRepository,
    private val books: BookRepository,
    private val users: UserRepository,
) {
    /** The signed-in listener's own shelves, most recently changed first. */
    suspend fun myShelves(): List<UserShelf> =
        ownShelves(signedIn()).map { shelf ->
            UserShelf(
                shelfId = shelf.id.value,
                name = shelf.name,
                bookCount = shelf.bookCount,
                isPrivate = shelf.isPrivate,
            )
        }

    /**
     * Put [bookId] on [shelfId], one of the listener's own shelves. A book already there is left where it is and is
     * still an answer, not an error.
     */
    suspend fun addToShelf(
        bookId: String,
        shelfId: String,
    ): ShelfAddition {
        if (bookId.isBlank() || shelfId.isBlank()) {
            throw AppFunctionInvalidArgumentException("Both an audiobook ID and a shelf ID are needed.")
        }
        val shelf =
            ownShelves(signedIn()).firstOrNull { it.id.value == shelfId }
                ?: throw ShelfError.NotFound(debugInfo = "shelfId=$shelfId").toAppFunctionException()
        if (books.getBookListItem(bookId) == null) {
            throw BookError.NotFound(debugInfo = "bookId=$bookId").toAppFunctionException()
        }
        val added = shelves.addBooksToShelf(shelf.id, [BookId(bookId)]).valueForAssistant()
        return ShelfAddition(
            shelfId = shelf.id.value,
            shelfName = shelf.name,
            bookId = bookId,
            wasAlreadyOnShelf = added == 0,
        )
    }

    private suspend fun signedIn(): User =
        users.getCurrentUser()
            ?: throw AuthError.SessionNotFound(debugInfo = "no current user").toAppFunctionException()

    /** [user]'s shelves, and only theirs: the owner check holds even if the mirror ever carried another's. */
    private suspend fun ownShelves(user: User): List<Shelf> =
        shelves.observeMyShelves(user.id.value).first().filter { it.ownerId == user.id.value }
}
