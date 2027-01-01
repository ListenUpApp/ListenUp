package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.BookSeriesCrossRef
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.local.db.withHeldBookDb
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.WallBook
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.answering.calls
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

private const val PLACES = 24
private const val PLAYING = "playing"

/** Which books the wall behind the playing one is made of, and where they stand on it. */
class LibraryWallRepositoryImplTest :
    FunSpec({
        suspend fun ListenUpDatabase.addBooks(count: Int) =
            repeat(count) { number ->
                HeldBookFixture.seedBook(this, "b$number")
                HeldBookFixture.publish(this, "b$number")
            }

        suspend fun ListenUpDatabase.draw(): List<WallBook> {
            val images = mock<ImageStorage> { every { getCoverPath(any()) } calls { [id: BookId] -> "/covers/${id.value}" } }
            return LibraryWallRepositoryImpl(bookDao(), images).draw(BookId(PLAYING)).let { drawn ->
                (drawn as AppResult.Success).data
            }
        }

        test("with fewer than twelve other books there is no wall") {
            withHeldBookDb { db ->
                db.draw().shouldBeEmpty()
                HeldBookFixture.seedBook(db, PLAYING)
                db.addBooks(11)
                db.draw().shouldBeEmpty()
            }
        }

        test("twelve others stand on it twice each, and the playing book doesn't") {
            withHeldBookDb { db ->
                HeldBookFixture.seedBook(db, PLAYING)
                db.addBooks(12)
                val wall = db.draw().map { it.id }
                wall shouldHaveSize PLACES
                wall
                    .groupingBy { it }
                    .eachCount()
                    .values
                    .toSet() shouldBe setOf(2)
                wall shouldNotContain PLAYING
            }
        }

        test("a book held for review and a deleted one never stand on it") {
            withHeldBookDb { db ->
                db.addBooks(30)
                HeldBookFixture.hold(db, "b3")
                db.bookDao().softDelete(BookId("b4"), deletedAt = 5L, revision = 2L)
                repeat(20) { _ ->
                    val wall = db.draw().map { it.id }
                    wall.toSet() shouldHaveSize PLACES
                    wall shouldNotContain "b3"
                    wall shouldNotContain "b4"
                }
            }
        }

        test("covers on the device come before those the server would have to send") {
            withHeldBookDb { db ->
                db.addBooks(60)
                repeat(PLACES) { number ->
                    val book = db.bookDao().getById(BookId("b$number")).shouldNotBeNull()
                    db.bookDao().upsert(book.copy(coverDownloadedAt = Timestamp(1L)))
                }
                db.draw().map { it.coverPath }.toSet() shouldBe (0 until PLACES).map { "/covers/b$it" }.toSet()
            }
        }

        test("a series is spread over it") {
            withHeldBookDb { db ->
                db.addBooks(48)
                db.seriesDao().upsert(
                    SeriesEntity(
                        id = SeriesId("saga"),
                        name = "Saltmarsh",
                        description = null,
                        createdAt = Timestamp(1L),
                        updatedAt = Timestamp(1L),
                    ),
                )
                db.bookSeriesDao().insertAll(
                    (0 until 6).map {
                        BookSeriesCrossRef(BookId("b$it"), SeriesId("saga"), sequence = it.toDouble())
                    },
                )
                val saga = (0 until 6).map { "b$it" }
                repeat(20) { _ ->
                    val wall = db.draw().map { it.id }
                    wall.indices.filter { wall[it] in saga }.forEach { place ->
                        neighbours(place).none { wall[it] in saga } shouldBe true
                    }
                }
            }
        }
    })

/** Where they stand, whichever they are. */
class WallOrderTest :
    FunSpec({
        test("every place has six neighbours, and is one of theirs") {
            repeat(PLACES) { place ->
                neighbours(place) shouldHaveSize 6
                neighbours(place).forEach { (place in neighbours(it)) shouldBe true }
            }
        }

        test("however many books there are, none is next to itself and none stands there twice more than another") {
            for (books in 12..40) {
                val wall = wallOrder(List(books) { null })
                wall shouldHaveSize PLACES
                wall.indices.forEach { place -> neighbours(place).map { wall[it] } shouldNotContain wall[place] }
                val uses = List(minOf(books, PLACES)) { book -> wall.count { it == book } }
                (uses.max() - uses.min() <= 1) shouldBe true
            }
        }

        test("a library of a single series still fills it") {
            wallOrder(List(12) { "saga" }) shouldHaveSize PLACES
        }
    })
