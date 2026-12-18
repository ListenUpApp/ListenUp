package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantShelving
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository


/**
 * The listener's own shelves, for the assistant functions: listed and added to as [AssistantShelving] does for every
 * platform's assistant, told as an Android assistant is told them.
 */
internal class AssistantShelves(
    shelves: ShelfRepository,
    books: BookRepository,
    signIn: AssistantSignIn,
) {
    private val shelving = AssistantShelving(shelves, books, signIn)

    /** The signed-in listener's own shelves, most recently changed first. */
    suspend fun myShelves(): List<UserShelf> =
        shelving.myShelves().valueForAssistant().map { shelf ->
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
        val shelved = shelving.addToShelf(bookId, shelfId).valueForAssistant()
        return ShelfAddition(
            shelfId = shelved.shelf.id.value,
            shelfName = shelved.shelf.name,
            bookId = shelved.bookId.value,
            wasAlreadyOnShelf = shelved.wasAlreadyOnShelf,
        )
    }
}
