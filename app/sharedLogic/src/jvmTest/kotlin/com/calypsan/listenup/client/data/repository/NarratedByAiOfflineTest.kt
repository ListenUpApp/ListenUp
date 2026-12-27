package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookMutation
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.BookContributorCrossRef
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.PendingOperationSender
import com.calypsan.listenup.client.domain.repository.BookEditRepository
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.fake.serverRunning
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

private val BOOK = BookId("b1")
private val STOKER = BookContributorInput(ContributorId("stoker"), "Bram Stoker", role = "author", position = 0)
private val HARKER = BookContributorInput(ContributorId("harker"), "Mina Harker", role = "narrator", position = 1)

/** What an edit of who narrates a book shows on this device before the server has answered, and what waits for it. */
class NarratedByAiOfflineTest :
    FunSpec({
        test("marking a book takes its narrators off, keeps the author, and counts as an edit of the narrators") {
            withBook { edits ->
                edits.updateBook(BOOK, BookUpdate(narratedByAi = true)) shouldBe AppResult.Success(Unit)

                book().narratedByAi shouldBe true
                credits() shouldContainExactly ["stoker" to "author"]
                editedByHand() shouldBe setOf(BookField.NARRATORS)
            }
        }

        test("someone who also wrote the book stays on it as its author") {
            withBook { edits ->
                bookContributorDao().insert(
                    BookContributorCrossRef(BOOK, ContributorId("harker"), role = "author", ordinal = 2),
                )

                val _ = edits.updateBook(BOOK, BookUpdate(narratedByAi = true))

                credits() shouldContainExactly ["stoker" to "author", "harker" to "author"]
            }
        }

        test("naming a narrator ends it") {
            withBook { edits ->
                val _ = edits.updateBook(BOOK, BookUpdate(narratedByAi = true))

                val _ = edits.setBookContributors(BOOK, [STOKER, HARKER])

                book().narratedByAi shouldBe false
                credits() shouldContainExactly ["stoker" to "author", "harker" to "narrator"]
            }
        }

        test("changing only the author leaves the mark, and the narrators as the scan left them") {
            withBook { edits ->
                bookDao().upsert(book().copy(narratedByAi = true))
                bookContributorDao().deleteRole(BOOK, "narrator")

                val _ = edits.setBookContributors(BOOK, [STOKER.copy(creditedAs = "B. Stoker")])

                book().narratedByAi shouldBe true
                editedByHand() shouldBe setOf(BookField.AUTHORS)
            }
        }

        test("an editor left open while the book was marked doesn't undo that") {
            withBook { edits ->
                bookDao().upsert(book().copy(narratedByAi = true))
                bookContributorDao().deleteRole(BOOK, "narrator")
                val voice = BookContributorInput(ContributorId("voice"), "Virtual Voice", role = "narrator", position = 1)

                val _ = edits.setBookContributors(BOOK, [STOKER.copy(creditedAs = "B. Stoker"), voice])

                book().narratedByAi shouldBe true
                credits() shouldContainExactly ["stoker" to "author"]
                editedByHand() shouldBe setOf(BookField.AUTHORS)
            }
        }

        test("listing each person once doesn't count as an edit of the narrators") {
            withBook { edits ->
                bookContributorDao().insert(
                    BookContributorCrossRef(BOOK, ContributorId("stoker"), role = "narrator", ordinal = 2),
                )

                val _ =
                    edits.setBookContributors(
                        BOOK,
                        [STOKER.copy(creditedAs = "B. Stoker"), STOKER.copy(role = "narrator"), HARKER],
                    )

                editedByHand() shouldBe setOf(BookField.AUTHORS)
            }
        }

        test("an older server gets the rest of the edit, and the book isn't shown as marked") {
            withBook(FakeServerSupport(serverRunning("0.9.21"))) { edits ->
                val _ = edits.updateBook(BOOK, BookUpdate(title = "Dracula, unabridged", narratedByAi = true))

                book().title shouldBe "Dracula, unabridged"
                book().narratedByAi shouldBe false
                credits() shouldContainExactly ["stoker" to "author", "harker" to "narrator"]
                queued() shouldContainExactly [BookMutation.Update(BookUpdate(title = "Dracula, unabridged"))]
            }
        }
    })

private suspend fun ListenUpDatabase.book(): BookEntity = bookDao().getById(BOOK).shouldNotBeNull()

private suspend fun ListenUpDatabase.editedByHand(): Set<BookField> = book().fieldProvenance.keys

private suspend fun ListenUpDatabase.credits(): List<Pair<String, String>> =
    bookContributorDao().getForBook(BOOK).sortedBy { it.ordinal }.map { it.contributorId.value to it.role }

private suspend fun ListenUpDatabase.queued(): List<BookMutation> =
    pendingOperationV2Dao().nextDispatchable(maxAttempts = 5).map { contractJson.decodeFromString<BookMutation>(it.payload) }

/** A book by [STOKER] that [HARKER] reads, and the repository that edits it on [server]. */
private fun withBook(
    server: FakeServerSupport = FakeServerSupport(),
    block: suspend ListenUpDatabase.(BookEditRepository) -> Unit,
) = runTest {
    val db = createInMemoryTestDatabase()
    try {
        val now = Timestamp(0L)
        db.bookDao().upsert(
            BookEntity(
                id = BOOK,
                libraryId = LibraryId("lib"),
                folderId = FolderId("folder"),
                title = "Dracula",
                totalDuration = 1L,
                createdAt = now,
                updatedAt = now,
            ),
        )
        [STOKER, HARKER].forEach { person ->
            val id = checkNotNull(person.id)
            db.contributorDao().upsert(
                ContributorEntity(id, person.name, description = null, imagePath = null, createdAt = now, updatedAt = now),
            )
            db.bookContributorDao().insert(
                BookContributorCrossRef(BOOK, id, role = person.role, ordinal = person.position),
            )
        }
        db.block(db.bookEdits(server))
    } finally {
        db.close()
    }
}

private fun ListenUpDatabase.bookEdits(server: FakeServerSupport): BookEditRepository =
    BookEditRepositoryImpl(
        offlineEditor =
            OfflineEditor(
                pendingQueue =
                    PendingOperationQueue(
                        dao = pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                    ),
                transactionRunner = RoomTransactionRunner(this),
                authSession = FakeAuthSession(userId = "u1"),
            ),
        localApply =
            BookMutationLocalApply(
                bookDao = bookDao(),
                bookContributorDao = bookContributorDao(),
                contributorDao = contributorDao(),
                bookSeriesDao = bookSeriesDao(),
                seriesDao = seriesDao(),
                genreDao = genreDao(),
                chapterDao = chapterDao(),
                collectionBookDao = collectionBookDao(),
            ),
        bookDao = bookDao(),
        server = server,
    )
