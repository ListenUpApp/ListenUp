package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.client.assistant.AssistantRequests
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import kotlinx.coroutines.flow.first

/**
 * The listener's own shelves, for the assistant functions: listed, and added to. Never another listener's shelf, and
 * never a collection (collections are the admin's, and only admins write them); a book held for review is refused
 * by the shelf write itself. Whose shelves they are is [signIn]'s to answer, waiting in a process started for the
 * call until that is known.
 */
internal class AssistantShelves(
    private val shelves: ShelfRepository,
    private val books: BookRepository,
    private val signIn: AssistantSignIn,
) {
    /** The signed-in listener's own shelves, most recently changed first. */
    suspend fun myShelves(): List<UserShelf> =
        ownShelves(signIn.signedIn().valueForAssistant()).map { shelf ->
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
        val book = AssistantRequests.bookId(bookId).valueForAssistant()
        val shelfToAddTo = AssistantRequests.shelfId(shelfId).valueForAssistant()
        val shelf =
            ownShelves(signIn.signedIn().valueForAssistant()).firstOrNull { it.id == shelfToAddTo }
                ?: throw ShelfError.NotFound(debugInfo = "shelfId=$shelfId").toAppFunctionException()
        if (books.getBookListItem(book.value) == null) {
            throw BookError.NotFound(debugInfo = "bookId=$bookId").toAppFunctionException()
        }
        val added = shelves.addBooksToShelf(shelf.id, [book]).valueForAssistant()
        return ShelfAddition(
            shelfId = shelf.id.value,
            shelfName = shelf.name,
            bookId = book.value,
            wasAlreadyOnShelf = added == 0,
        )
    }

    /** [listener]'s shelves, and only theirs: the owner check holds even if the mirror ever carried another's. */
    private suspend fun ownShelves(listener: UserId): List<Shelf> =
        shelves.observeMyShelves(listener.value).first().filter { it.ownerId == listener.value }
}
