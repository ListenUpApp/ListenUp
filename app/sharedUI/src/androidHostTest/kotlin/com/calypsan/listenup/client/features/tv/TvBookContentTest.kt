package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.features.seriesdetail.Cosmere
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.bookdetail.BookSeriesPath
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

private const val SERIES = "era1"

/** What a book's page on a television says about the series the book belongs to. */
class TvBookContentTest :
    FunSpec({
        fun numbered(vararg numbers: String?): List<BookListItem> =
            numbers.mapIndexed { index, number ->
                Cosmere.book("b$index", "Book $index", SERIES, sequence = null).copy(
                    series =
                        [
                            BookSeries(
                                seriesId = SERIES,
                                seriesName = "Era One",
                                sequence = number?.toDouble(),
                            ),
                        ],
                )
            }

        fun page(books: List<BookListItem>): SeriesDetailUiState.Ready =
            Cosmere.parentPage().copy(seriesId = SERIES, books = books, finishedBookIds = emptySet())

        fun seriesOf(
            series: SeriesDetailUiState,
            isComplete: Boolean = false,
        ) = book("b1", isComplete).onTelevision(series).series.shouldNotBeNull()

        fun TvBookSeries.ids() = others.map { it.book.id }

        test("the other books keep their order, without the one the page is about") {
            seriesOf(page(numbered("1", "2", "3"))).ids() shouldContainExactly ["b0", "b2"]
        }

        test("after a finished book the next one comes first") {
            seriesOf(page(numbered("1", "2", "3")), isComplete = true).ids() shouldContainExactly ["b2", "b0"]
        }

        test("a complete series says how many there are") {
            seriesOf(page(numbered("1", "2", "3"))).total shouldBe 3
        }

        test("a library with gaps doesn't: Book 7 of 2 helps nobody") {
            seriesOf(page(numbered("1", "7"))).total.shouldBeNull()
        }

        test("nor does one with an unnumbered book or a half") {
            seriesOf(page(numbered("1", "2", null))).total.shouldBeNull()
            seriesOf(page(numbered("0.5", "1", "2"))).total.shouldBeNull()
        }

        test("until the series is there, its name and the book's number are") {
            val series = seriesOf(SeriesDetailUiState.Loading)
            series.name shouldBe "Era One"
            series.number shouldBe "2"
            series.total.shouldBeNull()
            series.others.shouldBeEmpty()
        }

        test("a finished sub-series keeps its books: a television has nothing to unfold") {
            Cosmere.parentPage().cells().map { it.book.id to it.under } shouldContainExactly
                [
                    "fe" to TvUnder.Place("1", "era1"),
                    "hoa" to TvUnder.Place("3", "era1"),
                    "el" to TvUnder.Place("1", "elantris"),
                    "wb" to null,
                ]
        }

        test("a book without parts is numbered from one") {
            televisionChapters(List(3) { track("t$it", "Chapter $it.") }, currentIndex = null)
                .map { it.number to it.headings } shouldContainExactly [1 to [], 2 to [], 3 to []]
        }

        test("a part's own track is its heading, and the numbers go on without it") {
            val stops = foldedChapters(currentIndex = null)
            stops.map { it.chapter.id to it.number } shouldContainExactly
                ["credits" to 1, "one" to null, "boat" to 2, "lamp" to 3, "salt" to 4]
            stops.map { it.part?.title } shouldContainExactly [null, "Part One: The Harbour", null, null, null]
        }

        test("a part without a track of its own stands over its first chapter") {
            foldedChapters(currentIndex = null).associate { it.chapter.id to it.headings.size }.filterValues { it > 0 } shouldBe
                mapOf("lamp" to 1)
        }

        test("a book's name stands over the part's own track that opens it") {
            val omnibus = foldedTracks.map { each -> if (each.id == "one") each.copy(bookTitle = "The Harbour Year") else each }
            val opener = televisionChapters(omnibus, currentIndex = null).first { it.chapter.id == "one" }
            opener.part?.title shouldBe "Part One: The Harbour"
            opener.headings.map { (it as? ChapterOutlineRow.BookHeader)?.title } shouldContainExactly ["The Harbour Year"]
        }

        test("a choice made by hand decides whether a part's track is its heading") {
            val byHand =
                foldedTracks.map { each ->
                    when (each.id) {
                        "one" -> each.copy(partOpening = PartOpening.SEPARATE)
                        "lamp" -> each.copy(partOpening = PartOpening.MERGED)
                        else -> each
                    }
                }
            val stops = televisionChapters(byHand, currentIndex = null)
            stops.map { it.chapter.id to it.number } shouldContainExactly
                ["credits" to 1, "one" to 2, "boat" to 3, "lamp" to null, "salt" to 4]
            stops.map { it.part?.title } shouldContainExactly [null, null, null, "Part Two: The Crossing", null]
        }

        test("an AI voice is on the page, and nobody is credited for it") {
            val ready = book("b1", isComplete = false)
            val content =
                ready.copy(book = ready.book.copy(narratedByAi = true)).onTelevision(page(numbered("1", "2")))
            content.narratedByAi shouldBe true
            content.people.none { it.isNarrator } shouldBe true
        }

        test("the page of another series is not mistaken for this one's") {
            seriesOf(page(numbered("1", "2")).copy(seriesId = "elsewhere")).others.shouldBeEmpty()
        }
    })

private fun book(
    id: String,
    isComplete: Boolean,
) = BookDetailUiState.Ready(
    book =
        BookDetail(
            id = BookId(id),
            libraryId = LibraryId("lib"),
            folderId = FolderId("folder"),
            title = "The Well of Ascension",
            authors = [],
            narrators = [],
            duration = 1_000L,
            coverPath = null,
            addedAt = Timestamp(0L),
            updatedAt = Timestamp(0L),
        ),
    isComplete = isComplete,
    seriesPaths = [BookSeriesPath(seriesId = SERIES, seriesName = "Era One", sequence = "2", ancestors = [])],
)
