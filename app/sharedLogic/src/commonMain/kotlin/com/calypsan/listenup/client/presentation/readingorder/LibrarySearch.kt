package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.domain.repository.AddableBookMatch
import com.calypsan.listenup.client.domain.repository.AddableBookSearch
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest

/** The most books to find by title, and by the name of a chapter. */
private const val MOST_BOOKS_FOUND = 30

/**
 * What the library outside the order's series offers for the list of books to add.
 *
 * @property support whether the connected server takes books from outside the series.
 * @property matches what the search found in the whole library, the series included, best first.
 * @property books what is known of the books found and the books chosen, by id. A held or deleted one is missing.
 */
internal data class LibraryBooks(
    val support: FeatureAvailability,
    val matches: LibraryMatches,
    val books: Map<BookId, BookListItem>,
)

/** The books that [words] found. */
internal data class LibraryMatches(
    val words: String,
    val books: List<AddableBookMatch>,
)

/**
 * The books of the library that [words] finds and those that are [chosen], live. Those found before stay until the next
 * are there, so the list doesn't empty at every letter.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeLibraryBooks(
    words: Flow<String>,
    chosen: Flow<Set<BookId>>,
    support: Flow<FeatureAvailability>,
    search: AddableBookSearch,
    books: BookRepository,
): Flow<LibraryBooks> {
    val matches =
        words.distinctUntilChanged().mapLatest { LibraryMatches(it, search.searchBooksToAdd(it, MOST_BOOKS_FOUND)) }
    return combine(matches, chosen.distinctUntilChanged(), support) { found, picked, takesGuests ->
        Triple(found, picked, takesGuests)
    }.flatMapLatest { [found, picked, takesGuests] ->
        // A server that takes no books from outside the series has no use for what was found there.
        val ids = if (takesGuests.isAvailable) found.books.map { it.bookId } + picked else picked
        books.observeBookListItems(ids.distinct().map { it.value }).map { items ->
            LibraryBooks(takesGuests, found, items.associateBy { it.id })
        }
    }
}
