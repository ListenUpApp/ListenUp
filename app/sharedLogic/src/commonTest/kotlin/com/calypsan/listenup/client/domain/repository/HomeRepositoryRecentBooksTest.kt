package com.calypsan.listenup.client.domain.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.LibraryShowcase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

/**
 * [HomeRepository.getRecentBooksOrEmpty] is the iOS-safe list accessor: it folds the
 * `AppResult` in Kotlin so Swift never awaits one across the Swift Export bridge.
 */
class HomeRepositoryRecentBooksTest :
    FunSpec({

        fun book(id: String) =
            ContinueListeningBook(
                bookId = id,
                title = "Title $id",
                authorNames = "Author",
                coverPath = null,
                currentPositionMs = 5_000L,
                totalDurationMs = 10_000L,
                narratorNames = null,
                lastPlayedAtMs = 1_704_067_200_000L,
                isDownloaded = false,
            )

        /** Records the limit it was asked for and answers with [result]. */
        class FakeHomeRepository(
            private val result: AppResult<List<ContinueListeningBook>>,
        ) : HomeRepository {
            var requestedLimit: Int? = null
            val shelf = MutableStateFlow<List<ContinueListeningBook>>([])

            override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> {
                requestedLimit = limit
                return result
            }

            override fun observeLibraryShowcase(coverLimit: Int): Flow<LibraryShowcase> = emptyFlow()

            override fun observeContinueListening(limit: Int): Flow<List<ContinueListeningItem>> =
                shelf.map { books -> books.map { ContinueListeningItem.Ready(it.bookId, it) } }
        }

        test("getRecentBooksOrEmpty returns the books getContinueListening finds, most recent first") {
            val repository = FakeHomeRepository(AppResult.Success([book("a"), book("b")]))

            repository.getRecentBooksOrEmpty(limit = 4).map { it.bookId } shouldBe ["a", "b"]
        }

        test("getRecentBooksOrEmpty asks for exactly the limit it was given") {
            val repository = FakeHomeRepository(AppResult.Success([]))

            repository.getRecentBooksOrEmpty(limit = 4)

            repository.requestedLimit shouldBe 4
        }

        test("getRecentBooksOrEmpty is empty, not an error, when the read fails") {
            val repository = FakeHomeRepository(AppResult.Failure(AuthError.PermissionDenied()))

            repository.getRecentBooksOrEmpty(limit = 4).shouldBeEmpty()
        }

        test("observeRecentBooks says when another story of a book is the one to go on with, not that time passed") {
            fun inStory(
                name: String,
                percent: Int,
            ) = book("a").copy(part = BookPartInProgress(BookPart(name, name), percent, remainingMs = 1_000L))
            val repository = FakeHomeRepository(AppResult.Success([]))
            repository.shelf.value = [inStory("The Snow Queen", percent = 40)]

            repository.observeRecentBooks(limit = 4).test {
                awaitItem().map { it.shownTitle } shouldBe ["The Snow Queen"]
                repository.shelf.value = [inStory("The Snow Queen", percent = 41)]
                expectNoEvents()
                repository.shelf.value = [inStory("The Tin Soldier", percent = 1)]
                awaitItem().map { it.shownTitle } shouldBe ["The Tin Soldier"]
                repository.shelf.value = [book("a")]
                awaitItem().map { it.shownTitle } shouldBe ["Title a"]
            }
        }
    })
