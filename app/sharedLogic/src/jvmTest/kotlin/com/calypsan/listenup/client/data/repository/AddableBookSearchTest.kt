package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.ChapterEntity
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.withHeldBookDb
import com.calypsan.listenup.client.domain.repository.AddableBookMatch
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ChapterId
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly

/** Finding books to put in a reading order, by the book index and by the names of their chapters, over real Room. */
class AddableBookSearchTest :
    FunSpec({
        test("a book is found by a chapter's name, and says which chapter it was") {
            withHeldBookDb { db ->
                db.book("grimm", "Household Tales", "The Frog King", "Rapunzel", "Little Red Cap", "The Golden Goose")
                db.book("poe", "Tales of Mystery", "The Gold-Bug", "The Black Cat")

                db.search("red cap") shouldContainExactly [AddableBookMatch(BookId("grimm"), "Little Red Cap")]
                // The first one that matches, whatever order they were stored in.
                db.search("the go") shouldContainExactly
                    [
                        AddableBookMatch(BookId("grimm"), "The Golden Goose"),
                        AddableBookMatch(BookId("poe"), "The Gold-Bug"),
                    ]
            }
        }

        test("books found by their own title come first, and one found both ways is there once") {
            withHeldBookDb { db ->
                db.book("a", "An Anthology", "Rapunzel")
                db.book("r", "Rapunzel", "Rapunzel and the Tower")

                db.search("rapunzel") shouldContainExactly
                    [
                        AddableBookMatch(BookId("r"), "Rapunzel and the Tower"),
                        AddableBookMatch(BookId("a"), "Rapunzel"),
                    ]
            }
        }

        test("chapter names count from three letters on") {
            withHeldBookDb { db ->
                db.book("grimm", "Household Tales", "Rapunzel")

                db.search(" ra ").shouldBeEmpty()
                db.search(" rap ") shouldContainExactly [AddableBookMatch(BookId("grimm"), "Rapunzel")]
                db.search("  ").shouldBeEmpty()
            }
        }

        test("what SQL takes for a wildcard is an ordinary character") {
            withHeldBookDb { db ->
                db.book("a", "First", "100% Wolf")
                db.book("b", "Second", "1000 Wolves", "snake_case", "back\\slash")

                db.search("100%") shouldContainExactly [AddableBookMatch(BookId("a"), "100% Wolf")]
                db.search("e_c") shouldContainExactly [AddableBookMatch(BookId("b"), "snake_case")]
                db.search("k\\s") shouldContainExactly [AddableBookMatch(BookId("b"), "back\\slash")]
            }
        }

        test("a book held for review is not found, neither by title nor by chapter") {
            withHeldBookDb { db ->
                db.book("held", "Rapunzel", "Rapunzel")
                HeldBookFixture.hold(db, "held")

                db.search("rapunzel").shouldBeEmpty()
            }
        }
    })

private suspend fun ListenUpDatabase.search(query: String) =
    SearchRepositoryImpl(searchDao(), seriesDao(), chapterDao(), imageStorage = mock()).searchBooksToAdd(query, limit = 20)

/** Stores its last chapter first. */
private suspend fun ListenUpDatabase.book(
    id: String,
    title: String,
    vararg chapters: String,
) {
    HeldBookFixture.seedBook(this, id, title = title)
    searchDao().insertBookFts(id, title, null, null, null, null, null, null)
    chapterDao().upsertAll(
        chapters
            .mapIndexed { index, chapter ->
                ChapterEntity(
                    id = ChapterId("$id-$index"),
                    bookId = BookId(id),
                    title = chapter,
                    duration = 1_000,
                    startTime = index * 1_000L,
                )
            }.reversed(),
    )
}
