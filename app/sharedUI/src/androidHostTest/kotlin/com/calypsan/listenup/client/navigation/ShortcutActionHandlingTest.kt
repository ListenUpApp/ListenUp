package com.calypsan.listenup.client.navigation

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.repository.ShortcutAction
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.LibraryShowcase
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.features.shell.ShellDestination
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * What the launcher's Search and Sleep-timer shortcuts do once they reach the navigation layer.
 *
 * The labels promise an open search field and a running timer; the handler used to deliver a bare
 * Library tab and a book that never stops.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShortcutActionHandlingTest :
    FunSpec({

        test("Search selects the Library and asks the shell to open search once") {
            runTest {
                val harness = Harness(recentBooks = [])

                harness.handle(ShortcutAction.Search())

                harness.searchRequests shouldBe 1
                harness.selectedDestinations shouldBe [ShellDestination.Library]
            }
        }

        test("Search opens with the words it was given") {
            runTest {
                val harness = Harness(recentBooks = [])

                harness.handle(ShortcutAction.Search(words = "holmes"))

                harness.searches shouldBe ["holmes"]
            }
        }

        test("SleepTimer with a book already active sets the default timer without restarting playback") {
            runTest {
                val harness = Harness(recentBooks = [book("b1")], activeBookId = "b0")

                harness.handle(ShortcutAction.SleepTimer(timerMinutes = null))

                harness.playback.events shouldBe ["timer:Duration(minutes=30)", "expand"]
            }
        }

        test("SleepTimer with nothing loaded plays the latest book and sets the timer only once it is current") {
            runTest {
                val harness = Harness(recentBooks = [book("b1")])

                val handling = launch { harness.handle(ShortcutAction.SleepTimer(timerMinutes = 45)) }
                runCurrent()

                // playBook has been asked for, but the book is not current yet: a timer set now
                // would be cancelled by the book change.
                harness.playback.events shouldBe ["play:b1", "expand"]

                harness.playback.activeBookIdFlow.value = "b1"
                runCurrent()
                handling.join()

                harness.playback.events shouldBe ["play:b1", "expand", "timer:Duration(minutes=45)"]
            }
        }

        test("SleepTimer whose book never becomes current sets no timer") {
            runTest {
                val harness = Harness(recentBooks = [book("b1")])

                val handling = launch { harness.handle(ShortcutAction.SleepTimer(timerMinutes = null)) }
                runCurrent()
                advanceTimeBy(10_001)
                runCurrent()
                handling.join()

                harness.playback.events shouldBe ["play:b1", "expand"]
            }
        }

        test("a navigating shortcut keeps an editor open and lands on top of it while work is held") {
            runTest {
                val harness = Harness(recentBooks = [], stack = [Shell, BookEdit("a")], holdsUnsavedWork = true)

                harness.handle(ShortcutAction.NavigateToBook(bookId = "b"))

                harness.stack shouldBe [Shell, BookEdit("a"), BookDetail("b")]
            }
        }

        test("a navigating shortcut with nothing held starts from the shell") {
            runTest {
                val harness = Harness(recentBooks = [], stack = [Shell, BookEdit("a")])

                harness.handle(ShortcutAction.NavigateToBook(bookId = "b"))

                harness.stack shouldBe [Shell, BookDetail("b")]
            }
        }

        test("Search while work is held does not reset the stack, switch tabs or open search") {
            runTest {
                val harness = Harness(recentBooks = [], stack = [Shell, BookEdit("a")], holdsUnsavedWork = true)

                harness.handle(ShortcutAction.Search())

                harness.stack shouldBe [Shell, BookEdit("a")]
                harness.selectedDestinations shouldBe []
                harness.searchRequests shouldBe 0
            }
        }

        test("a navigating shortcut closes Now Playing before landing") {
            [
                ShortcutAction.NavigateToBook(bookId = "b1") to listOf<NavKey>(Shell, BookDetail("b1")),
                ShortcutAction.NavigateToPendingApprovals(userId = "u1") to null,
                ShortcutAction.NavigateToUserProfile(userId = "u1") to null,
                ShortcutAction.NavigateToHardcoverSettings to null,
                ShortcutAction.NavigateToAdminHardcoverToken to null,
            ].forEach { [action, expectedStack] ->
                runTest {
                    val harness = Harness(recentBooks = [])

                    harness.handle(action)

                    harness.playback.events shouldBe ["collapse"]
                    if (expectedStack != null) harness.stack shouldBe expectedStack
                }
            }
        }

        test("Search closes Now Playing") {
            runTest {
                val harness = Harness(recentBooks = [])

                harness.handle(ShortcutAction.Search())

                harness.playback.events shouldBe ["collapse"]
                harness.searchRequests shouldBe 1
            }
        }

        test("Resume and PlayBook still open Now Playing without closing it") {
            runTest {
                val harness = Harness(recentBooks = [book("b1")])

                harness.handle(ShortcutAction.Resume)
                harness.handle(ShortcutAction.PlayBook(bookId = "b2"))

                harness.playback.events shouldBe ["play:b1", "expand", "play:b2", "expand"]
            }
        }

        test("OpenPlayer opens the player on the book it holds, and never starts it") {
            runTest {
                val harness = Harness(recentBooks = [], activeBookId = "b1")

                harness.handle(ShortcutAction.OpenPlayer(bookId = "b1"))

                harness.playback.events shouldBe ["expand"]
                harness.stack shouldBe [Shell]
            }
        }

        test("OpenPlayer waits for a cold start to restore the book") {
            runTest {
                val harness = Harness(recentBooks = [])

                val handling = launch { harness.handle(ShortcutAction.OpenPlayer(bookId = "b1")) }
                runCurrent()
                harness.playback.activeBookIdFlow.value = "b1"
                handling.join()

                harness.playback.events shouldBe ["expand"]
            }
        }

        test("OpenPlayer shows the book's page when the player holds another book, or none") {
            [null, "b0"].forEach { loaded ->
                runTest {
                    val harness = Harness(recentBooks = [], activeBookId = loaded)

                    harness.handle(ShortcutAction.OpenPlayer(bookId = "b1"))

                    harness.playback.events shouldBe ["collapse"]
                    harness.stack shouldBe [Shell, BookDetail("b1")]
                }
            }
        }

        test("OpenLibrary lands on the Library tab with the player closed") {
            runTest {
                val harness = Harness(recentBooks = [])

                harness.handle(ShortcutAction.OpenLibrary)

                harness.playback.events shouldBe ["collapse"]
                harness.selectedDestinations shouldBe [ShellDestination.Library]
            }
        }

        test("SleepTimer with no recent book sets no timer and lands on the Library") {
            runTest {
                val harness = Harness(recentBooks = [])

                harness.handle(ShortcutAction.SleepTimer(timerMinutes = null))

                harness.playback.events shouldBe []
                harness.selectedDestinations shouldBe [ShellDestination.Library]
            }
        }
    })

private class Harness(
    recentBooks: List<ContinueListeningBook>,
    activeBookId: String? = null,
    stack: List<NavKey> = [Shell],
    private val holdsUnsavedWork: Boolean = false,
) {
    val playback = RecordingPlayback(activeBookId)
    val selectedDestinations = mutableListOf<ShellDestination>()
    val searches = mutableListOf<String>()
    val searchRequests: Int get() = searches.size
    private val backStack = NavBackStack<NavKey>(*stack.toTypedArray())
    val stack: List<NavKey> get() = backStack.toList()
    private val home = FakeHome(recentBooks)

    suspend fun handle(action: ShortcutAction) {
        handleShortcutAction(
            action = action,
            homeRepository = home,
            playback = playback,
            backStack = backStack,
            onSelectShellDestination = { selectedDestinations += it },
            onOpenSearch = { searches += it },
            holdsUnsavedWork = { holdsUnsavedWork },
        )
    }
}

private class RecordingPlayback(
    activeBookId: String?,
) : ShortcutPlayback {
    val activeBookIdFlow = MutableStateFlow(activeBookId)
    val events = mutableListOf<String>()

    override val activeBookId: String? get() = activeBookIdFlow.value
    override val activeBookIds: Flow<String?> = activeBookIdFlow

    override fun playBook(bookId: BookId) {
        events += "play:${bookId.value}"
    }

    override fun expand() {
        events += "expand"
    }

    override fun collapse() {
        events += "collapse"
    }

    override fun setSleepTimer(mode: SleepTimerMode) {
        events += "timer:$mode"
    }
}

private class FakeHome(
    private val books: List<ContinueListeningBook>,
) : HomeRepository {
    override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> =
        if (books.isEmpty()) AppResult.Failure(InternalError()) else AppResult.Success(books.take(limit))

    override fun observeLibraryShowcase(coverLimit: Int): Flow<LibraryShowcase> = emptyFlow()

    override fun observeContinueListening(limit: Int): Flow<List<ContinueListeningItem>> = flowOf([])
}

private fun book(id: String) =
    ContinueListeningBook(
        bookId = id,
        title = "Book $id",
        authorNames = "An Author",
        coverPath = null,
        currentPositionMs = 3_600_000L,
        totalDurationMs = 7_200_000L,
        narratorNames = null,
        lastPlayedAtMs = 1_704_067_200_000L,
        isDownloaded = false,
    )
