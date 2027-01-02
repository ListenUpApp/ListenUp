package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.partEntry
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/** Orders on the Cosmere that hold parts of books, and books from outside it, called guests. */
class PartsAndGuestsTest :
    FunSpec({
        // ── Places ──────────────────────────────────────────────────────────────

        test("a guest has its place on the page of the order's own series, and nowhere else") {
            val order = mixed(whole("elantris"), whole("guest"), whole("alloy"))
            val resolver = following(order, readable = ["guest"])

            resolver.shownOn(COSMERE).shouldBeInstanceOf<ShownOrder.UserMade>().run {
                numbered() shouldContainExactly [1 to "elantris", 2 to "guest", 3 to "alloy"]
                total shouldBe 3
            }
            resolver.shownOn(ERA2).shouldBeInstanceOf<ShownOrder.UserMade>().run {
                numbered() shouldContainExactly [3 to "alloy"]
                total shouldBe 3
            }
        }

        test("a guest the reader can't open leaves no gap and no hint") {
            val order = mixed(whole("elantris"), whole("guest"), part("story", "guest"), whole("alloy"))

            following(order).shownOn(COSMERE).shouldBeInstanceOf<ShownOrder.UserMade>().run {
                numbered() shouldContainExactly [1 to "elantris", 2 to "alloy"]
                total shouldBe 2
            }
        }

        test("each part counts, also of one book, and a whole book placed twice counts once") {
            val order = mixed(whole("elantris"), part("a", "warbreaker"), part("b", "warbreaker"), whole("elantris"))

            following(order).shownOn(COSMERE).shouldBeInstanceOf<ShownOrder.UserMade>().run {
                places.map { it.part?.name } shouldContainExactly [null, "a", "b", null]
                total shouldBe 3
            }
        }

        test("a part its book became too short for has no place, but one with lost chapters has") {
            val order =
                mixed(
                    part("gone", "warbreaker").copy(hasLostChapters = true, isOutOfReach = true),
                    part("lost", "warbreaker").copy(hasLostChapters = true),
                )

            val [followed] = following(order).followed()
            followed.places.single().run {
                number shouldBe 1
                part?.name shouldBe "lost"
            }
        }

        test("an order is offered with the books its entries are of, and says how many are on the page") {
            val order = mixed(whole("alloy"), part("one", "guest"), part("two", "guest"))
            val resolver = ReadingOrderResolver(cosmereHierarchy(), ReadingOrders([order], readableBooks = setOf(BookId("guest"))))

            resolver
                .offeredOn(COSMERE)
                .flatMap { it.orders }
                .single()
                .run { booksHere to total } shouldBe (2 to 2)
            resolver
                .offeredOn(ERA2)
                .flatMap { it.orders }
                .single()
                .run { booksHere to total } shouldBe (1 to 2)
        }

        // ── Up next ─────────────────────────────────────────────────────────────

        test("finishing one part of a book leads to the next part, and marking that one leads on") {
            val order = mixed(part("a", "warbreaker"), part("b", "warbreaker"), whole("elantris"))
            val followed = following(order).followed()

            val afterA = upNextCards(followed, emptyMap(), parts("a" to done(1))).single()
            afterA.part?.name shouldBe "b"
            afterA.number shouldBe 2
            afterA.total shouldBe 3

            val afterB = upNextCards(followed, emptyMap(), parts("a" to done(1), "b" to done(2))).single()
            afterB.bookId shouldBe BookId("elantris")
            afterB.part.shouldBeNull()
        }

        test("a part in progress is the card, unless the shelf shows it: itself, as another entry, or as its book") {
            val order =
                mixed(
                    part("a", "warbreaker"),
                    part("b", "warbreaker", startMs = HOUR, endMs = 2 * HOUR),
                    whole("elantris"),
                )

            fun cardsBeside(vararg shelf: OnTheShelf) =
                upNextCards(
                    following(order).followed(),
                    emptyMap(),
                    parts("a" to done(1), "b" to BookReadingState.InProgress),
                    shelf = shelf.toList(),
                ).map { it.part?.name }

            val book = BookId("warbreaker")
            cardsBeside() shouldContainExactly ["b"]
            cardsBeside(OnTheShelf(book, stretch = BookStretch(0, HOUR))) shouldContainExactly ["b"]
            cardsBeside(OnTheShelf(book, positionMs = HOUR / 2)) shouldContainExactly ["b"]
            cardsBeside(OnTheShelf(BookId("elantris"))) shouldContainExactly ["b"]

            cardsBeside(OnTheShelf(book, stretch = BookStretch(HOUR, 2 * HOUR))).shouldBeEmpty()
            cardsBeside(OnTheShelf(book, positionMs = HOUR)).shouldBeEmpty()
            cardsBeside(OnTheShelf(book)).shouldBeEmpty()
        }

        test("a collection that is there whole and in parts: each has its own state") {
            val order = mixed(part("a", "warbreaker"), whole("warbreaker"), whole("elantris"))

            val card = upNextCards(following(order).followed(), emptyMap(), parts("a" to done(1))).single()

            card.bookId shouldBe BookId("warbreaker")
            card.part.shouldBeNull()
        }

        test("a guest can be next, and its card opens the order's own series") {
            val order = mixed(whole("elantris"), whole("guest"))

            val card = upNextCards(following(order, readable = ["guest"]).followed(), mapOf(BookId("elantris") to done(1))).single()

            card.bookId shouldBe BookId("guest")
            card.seriesId shouldBe COSMERE
        }

        test("two orders pointing to parts of one book give two cards, unless it is the same part") {
            val first = mixed(whole("elantris"), part("a", "warbreaker"), id = "first")
            val other = mixed(whole("alloy"), part("b", "warbreaker", startMs = HOUR, endMs = 2 * HOUR), id = "other", series = MISTBORN)
            val same = mixed(whole("alloy"), part("a-again", "warbreaker"), id = "same", series = MISTBORN)
            val states = mapOf(BookId("elantris") to done(2), BookId("alloy") to done(1))

            fun names(second: ReadingOrder) =
                upNextCards(
                    ReadingOrderResolver(
                        cosmereHierarchy(),
                        ReadingOrders(
                            [first, second],
                            mapOf(COSMERE to first.choice, MISTBORN to second.choice),
                            readableBooks = setOf(BookId("warbreaker")),
                        ),
                    ).followed(),
                    states,
                ).map { it.part?.name }

            names(other) shouldContainExactly ["a", "b"]
            names(same) shouldContainExactly ["a"]
        }

        // ── What comes after ────────────────────────────────────────────────────

        test("after a part comes the next entry of its order") {
            val followed = following(mixed(part("a", "warbreaker"), part("b", "warbreaker"))).followed()

            nextAfterPart(ReadingOrderEntryId("a"), followed, emptyMap(), emptyMap())
                .shouldNotBeNull()
                .part
                ?.name shouldBe "b"
            nextAfterPart(ReadingOrderEntryId("b"), followed, emptyMap(), parts("a" to done(1))).shouldBeNull()
            nextAfterPart(ReadingOrderEntryId("elsewhere"), followed, emptyMap(), emptyMap()).shouldBeNull()
        }

        test("after a whole book its own parts are done too") {
            val followed =
                following(mixed(whole("warbreaker"), part("a", "warbreaker"), part("b", "warbreaker"), whole("elantris"))).followed()

            nextAfter(BookId("warbreaker"), followed, emptyMap()).shouldNotBeNull().bookId shouldBe BookId("elantris")
        }

        // ── A book's state, and a part left halfway ─────────────────────────────

        test("a place left behind by a part says nothing about the whole book, unless it was marked as finished") {
            fun state(
                positionMs: Long,
                isFinished: Boolean,
            ) = bookReadingStateOf(positionMs, HOUR, isFinished, finishedAtMs = 7, lastPlayedAtMs = 9, isPlaceInPart = true)

            state(positionMs = 20 * MINUTE, isFinished = false) shouldBe BookReadingState.Unfinished
            state(positionMs = HOUR - 1, isFinished = false) shouldBe BookReadingState.Unfinished
            state(positionMs = 20 * MINUTE, isFinished = true) shouldBe BookReadingState.Finished(7)
        }
    })

private const val HOUR = 60 * MINUTE

private fun whole(book: String) = ReadingOrderEntry.WholeBook(ReadingOrderEntryId("whole-$book-${nextWhole++}"), BookId(book))

/** One book can be there twice, each time under an id of its own. */
private var nextWhole = 0

private fun part(
    id: String,
    book: String,
    startMs: Long = 0,
    endMs: Long = HOUR,
) = partEntry(id, book, startMs, endMs)

private fun mixed(
    vararg entries: ReadingOrderEntry,
    id: String = "mixed",
    series: SeriesId = COSMERE,
) = order(id, series).copy(entries = entries.toList())

private fun following(
    order: ReadingOrder,
    readable: List<String> = [],
) = ReadingOrderResolver(
    cosmereHierarchy(),
    ReadingOrders([order], mapOf(order.seriesId to order.choice), readable.mapTo(HashSet(), ::BookId)),
)

private fun parts(vararg states: Pair<String, BookReadingState>) = states.associate { [id, state] -> ReadingOrderEntryId(id) to state }

private fun done(atMs: Long) = BookReadingState.Finished(atMs)
