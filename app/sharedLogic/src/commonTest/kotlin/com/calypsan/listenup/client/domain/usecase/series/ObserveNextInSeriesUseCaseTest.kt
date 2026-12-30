package com.calypsan.listenup.client.domain.usecase.series

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.NextInOrder
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.model.partEntry
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.STORMLIGHT
import com.calypsan.listenup.client.domain.readingorder.order
import com.calypsan.listenup.client.domain.readingorder.resolver
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.usecase.readingorder.FollowedReading
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

private val mine = ReadingOrderChoice.UserMade(ReadingOrderId("mine"))

class ObserveNextInSeriesUseCaseTest :
    FunSpec({
        val book1 =
            TestData.bookListItem(
                id = "b1",
                title = "The Way of Kings",
                seriesId = "s1",
                seriesName = "Stormlight",
                seriesSequence = 1.0,
            )
        val book2 =
            TestData.bookListItem(
                id = "b2",
                title = "Words of Radiance",
                seriesId = "s1",
                seriesName = "Stormlight",
                seriesSequence = 2.0,
                duration = 172_800_000,
            )
        val series =
            SeriesWithBooks(
                series = TestData.series(id = "s1", name = "Stormlight"),
                books = [book2, book1],
                bookSequences =
                    mapOf("b1" to 1.0, "b2" to 2.0),
            )

        fun rig(
            seriesFlow: MutableStateFlow<SeriesWithBooks?>,
            reading: Flow<FollowedReading> = flowOf(FollowedReading()),
        ): Triple<ObserveNextInSeriesUseCase, FakeBookRepository, FakeInboxRepository> {
            val books = FakeBookRepository()
            books.setBookDetail(TestData.bookDetail(id = "b1", seriesId = "s1", seriesName = "Stormlight", seriesSequence = 1.0))
            val inbox = FakeInboxRepository()
            val seriesRepository = mock<SeriesRepository> { every { observeSeriesWithBooks(any()) } returns seriesFlow }
            return Triple(ObserveNextInSeriesUseCase(books, seriesRepository, inbox) { reading }, books, inbox)
        }

        test("the next book by sequence, with what Home and Now Playing draw") {
            runTest {
                val [useCase, _, _] = rig(MutableStateFlow(series))
                useCase("b1").test {
                    val next = awaitItem()!!
                    next.bookId shouldBe "b2"
                    next.title shouldBe "Words of Radiance"
                    next.seriesName shouldBe "Stormlight"
                    next.sequenceLabel shouldBe "2"
                    next.durationMs shouldBe 172_800_000
                }
            }
        }

        test("the last book in a series has no next") {
            runTest {
                val [useCase, books, _] = rig(MutableStateFlow(series))
                books.setBookDetail(TestData.bookDetail(id = "b2", seriesId = "s1", seriesName = "Stormlight", seriesSequence = 2.0))
                useCase("b2").test { awaitItem().shouldBeNull() }
            }
        }

        test("a held next book counts as none (S11), and comes back when released") {
            runTest {
                val [useCase, _, inbox] = rig(MutableStateFlow(series))
                inbox.hold("b2")
                useCase("b1").test {
                    awaitItem().shouldBeNull()
                    inbox.held.value = emptySet()
                    awaitItem()!!.bookId shouldBe "b2"
                }
            }
        }

        test("an order you follow answers before the series, and says which order it is") {
            runTest {
                val followed = resolver([order("mine", STORMLIGHT, "way-of-kings", "words")], mapOf(STORMLIGHT to mine)).followed()
                val reading = MutableStateFlow(FollowedReading())
                val [useCase, books, _] = rig(MutableStateFlow(series), reading)
                books.setBookDetail(TestData.bookDetail(id = "way-of-kings", seriesId = "s1", seriesName = "Stormlight"))
                books
                    .setBooks(
                        [
                            TestData
                                .bookListItem(
                                    id = "words",
                                    title = "Words",
                                    seriesId = "s1",
                                    seriesName = "Stormlight",
                                    seriesSequence = 2.0,
                                ),
                        ],
                    )
                useCase("way-of-kings").test {
                    awaitItem().shouldBeNull()

                    reading.value = FollowedReading(followed)
                    val next = awaitItem()!!
                    next.bookId shouldBe "words"
                    next.order shouldBe NextInOrder("mine", number = 2)
                    next.seriesName shouldBe "Stormlight"
                    next.sequenceLabel shouldBe "2"
                }
            }
        }

        test("a finished order, or one without the book, leaves the series' answer standing") {
            runTest {
                val followed = resolver([order("mine", STORMLIGHT, "way-of-kings", "b1")], mapOf(STORMLIGHT to mine)).followed()
                val finished = mapOf(BookId("way-of-kings") to BookReadingState.Finished(1))
                val [useCase, _, _] = rig(MutableStateFlow(series), flowOf(FollowedReading(followed, finished)))
                useCase("b1").test {
                    val next = awaitItem()!!
                    next.bookId shouldBe "b2"
                    next.order.shouldBeNull()
                }
            }
        }

        test("a story that is next in the order comes with its own name, note and length") {
            runTest {
                val stories =
                    [
                        partEntry("glass", "tales", startMs = 60_000, endMs = 660_000, name = "The Glass Boat"),
                        partEntry("own", "tales", startMs = 660_000, endMs = 900_000, name = "Harbour Tales"),
                    ]
                val mixed = order("mine", STORMLIGHT, "way-of-kings").run { copy(entries = entries + stories) }
                val followed = resolver([mixed], mapOf(STORMLIGHT to mine), readable = setOf(BookId("tales"))).followed()
                val reading = MutableStateFlow(FollowedReading(followed))
                val [useCase, books, _] = rig(MutableStateFlow(series), reading)
                books.setBooks([TestData.bookListItem(id = "tales", title = "Harbour Tales", duration = 36_000_000)])
                useCase("way-of-kings").test {
                    val next = awaitItem()!!
                    next.bookId shouldBe "tales"
                    next.title shouldBe "Harbour Tales"
                    next.part shouldBe BookPart("glass", "The Glass Boat")
                    next.name shouldBe "The Glass Boat"
                    next.note shouldBe EntryNote.FromBook("Harbour Tales")
                    next.durationMs shouldBe 600_000
                    next.order shouldBe NextInOrder("mine", number = 2)

                    val heard = mapOf(ReadingOrderEntryId("glass") to BookReadingState.Finished(1))
                    reading.value = FollowedReading(followed, partStates = heard)
                    awaitItem()!!.note shouldBe EntryNote.PartOfTheBook
                }
            }
        }

        test("a whole book that is next has its title for a name, and no note") {
            runTest {
                val [useCase, _, _] = rig(MutableStateFlow(series))
                useCase("b1").test {
                    val next = awaitItem()!!
                    next.part.shouldBeNull()
                    next.name shouldBe "Words of Radiance"
                    next.note.shouldBeNull()
                }
            }
        }

        test("a book in no series has no next") {
            runTest {
                val [useCase, books, _] = rig(MutableStateFlow(null))
                books.setBookDetail(TestData.bookDetail(id = "solo"))
                useCase("solo").test { awaitItem().shouldBeNull() }
            }
        }
    })
