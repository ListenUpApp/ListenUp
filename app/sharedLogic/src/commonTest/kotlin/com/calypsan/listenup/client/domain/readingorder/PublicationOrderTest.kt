package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** Publication order: by release date, as precisely as each date is known. */
class PublicationOrderTest :
    FunSpec({
        test("books go by full date, then year") {
            published(
                book("hero", 2008, "2008-10-14"),
                book("elantris", 2005, "2005-04-21"),
                book("final-empire", 2006, "2006-07-17"),
                book("warbreaker", 2009),
            ) shouldContainExactly ["elantris", "final-empire", "hero", "warbreaker"]
        }

        test("undated books come last, in Series order") {
            published(book("z"), book("dated", 2010), book("a")) shouldContainExactly ["dated", "z", "a"]
        }

        test("books with the same date keep their Series order") {
            published(
                book("z", 2010, "2010-08-31"),
                book("m", 2010),
                book("a", 2010, "2010-08-31"),
                book("b", 2010),
            ) shouldContainExactly ["m", "b", "z", "a"]
        }

        test("a book known only by its year comes before that year's dated books, and after the year before") {
            published(
                book("january", 2010, "2010-01-01"),
                book("year-only", 2010),
                book("month-only", releaseDate = "2010-01"),
                book("year-before", 2009, "2009-12-31"),
            ) shouldContainExactly ["year-before", "year-only", "month-only", "january"]
        }

        test("every mix of dates has one order, whatever order the books start in") {
            val books =
                [
                    book("a", 2010),
                    book("b", 2010, "2010-08-31"),
                    book("c", 2010, "2010-02-01"),
                    book("d", releaseDate = "2010-08"),
                    book("e", 2009),
                    book("f", 2011, "2011-01-01"),
                    book("g"),
                ]

            for (start in books.indices) {
                val rotated = books.drop(start) + books.take(start)
                publicationOrder(rotated).map { it.id.value } shouldContainExactly ["e", "a", "c", "d", "b", "f", "g"]
            }
        }

        test("a year the reader has just changed wins over the old full date") {
            published(book("edited", 2012, "2006-07-17"), book("other", 2010)) shouldContainExactly ["other", "edited"]
            book("edited", 2012, "2006-07-17").publicationYear shouldBe 2012
        }

        test("a date that isn't one is ignored") {
            published(book("junk", releaseDate = "soon"), book("dated", 2010)) shouldContainExactly ["dated", "junk"]
            book("junk", releaseDate = "soon").publicationYear.shouldBeNull()
        }

        test("a book's year comes from its date when that is all there is") {
            book("dated", releaseDate = "2006-07-17").publicationYear shouldBe 2006
            book("undated").publicationYear.shouldBeNull()
        }
    })

private fun published(vararg books: BookListItem): List<String> = publicationOrder(books.toList()).map { it.id.value }

private fun book(
    id: String,
    publishYear: Int? = null,
    releaseDate: String? = null,
) = BookListItem(
    id = BookId(id),
    libraryId = LibraryId("library"),
    folderId = FolderId("folder"),
    title = id,
    authors = [],
    narrators = [],
    duration = 1,
    coverPath = null,
    addedAt = Timestamp(0),
    updatedAt = Timestamp(0),
    publishYear = publishYear,
    releaseDate = releaseDate,
)
