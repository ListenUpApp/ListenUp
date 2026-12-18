package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantShelving
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ShelfId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The listener's own shelves, listed and added to by an assistant. Robolectric, because an assistant exception
 * carries an Android `Bundle`.
 */
@RunWith(RobolectricTestRunner::class)
class AssistantShelvesTest {
    private val shelves =
        FakeShelves(
            shelf("s1", name = "Want to Read", bookCount = 3, isPrivate = true),
            shelf("s2", name = "Comfort Listens", bookCount = 1),
        )
    private val books = FakeBooks(book("b1"))
    private val signIn = FakeSignIn()
    private val assistantShelves = AssistantShelves(AssistantShelving(shelves, books, signIn))

    @Test
    fun `the listener's shelves are listed with their names, sizes and privacy`() =
        runTest {
            assistantShelves.myShelves() shouldBe
                [
                    UserShelf(shelfId = "s1", name = "Want to Read", bookCount = 3, isPrivate = true),
                    UserShelf(shelfId = "s2", name = "Comfort Listens", bookCount = 1, isPrivate = false),
                ]
        }

    @Test
    fun `another listener's shelf is never listed, even if the mirror carried one`() =
        runTest {
            shelves.mine.value += shelf("theirs", ownerId = "someone-else")

            assistantShelves.myShelves().map { it.shelfId } shouldBe ["s1", "s2"]
        }

    @Test
    fun `with no one signed in, the listener is told to sign in`() =
        runTest {
            signIn.answer = AppResult.Failure(AuthError.SessionNotFound())

            shouldThrow<AppFunctionPermissionRequiredException> { assistantShelves.myShelves() }
            shouldThrow<AppFunctionPermissionRequiredException> { assistantShelves.addToShelf("b1", "s1") }
            shelves.writes.shouldBeEmpty()
        }

    @Test
    fun `a book is added to the listener's shelf, and the answer names the shelf`() =
        runTest {
            assistantShelves.addToShelf(bookId = "b1", shelfId = "s1") shouldBe
                ShelfAddition(shelfId = "s1", shelfName = "Want to Read", bookId = "b1", wasAlreadyOnShelf = false)
            shelves.booksOn[ShelfId("s1")] shouldBe mutableSetOf(BookId("b1"))
        }

    @Test
    fun `a book already on the shelf is an answer that says so, not an error`() =
        runTest {
            shelves.booksOn[ShelfId("s1")] = mutableSetOf(BookId("b1"))

            assistantShelves.addToShelf(bookId = "b1", shelfId = "s1").wasAlreadyOnShelf shouldBe true
        }

    @Test
    fun `a shelf that isn't the listener's own, a collection included, is not found and nothing is written`() =
        runTest {
            shelves.mine.value += shelf("theirs", ownerId = "someone-else")

            shouldThrow<AppFunctionElementNotFoundException> { assistantShelves.addToShelf("b1", "theirs") }
            shouldThrow<AppFunctionElementNotFoundException> { assistantShelves.addToShelf("b1", "a-collection-id") }
            shelves.writes.shouldBeEmpty()
        }

    @Test
    fun `a book the library doesn't have is not found and nothing is written`() =
        runTest {
            shouldThrow<AppFunctionElementNotFoundException> { assistantShelves.addToShelf("missing", "s1") }
            shelves.writes.shouldBeEmpty()
        }

    @Test
    fun `a book held for review is refused as an argument the shelf can't take`() =
        runTest {
            shelves.refusal = BookError.HeldForReview()

            shouldThrow<AppFunctionInvalidArgumentException> { assistantShelves.addToShelf("b1", "s1") }
        }

    @Test
    fun `a blank book or shelf ID is an invalid argument and nothing is read or written`() =
        runTest {
            shouldThrow<AppFunctionInvalidArgumentException> { assistantShelves.addToShelf(" ", "s1") }
            shouldThrow<AppFunctionInvalidArgumentException> { assistantShelves.addToShelf("b1", "") }
            shelves.writes.shouldBeEmpty()
            signIn.asks shouldBe 0
        }
}
