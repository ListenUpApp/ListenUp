package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.data.repository.SeriesLineageResolver
import com.calypsan.listenup.client.presentation.seriesdetail.EntryBooks
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesPage
import com.calypsan.listenup.client.presentation.seriesdetail.book
import com.calypsan.listenup.client.presentation.seriesdetail.ordersOn
import com.calypsan.listenup.client.presentation.seriesdetail.seriesPage
import com.calypsan.listenup.client.presentation.seriesdetail.seriesWithBooks
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.random.Random

/** The next book of each order the reader follows. `ultimate` is elantris, final-empire, well, hero, warbreaker, … */
class UpNextTest :
    FunSpec({
        // ── A book's state ──────────────────────────────────────────────────────

        test("a book is finished when marked so or stopped in its credits, and in progress when past the start") {
            state(positionMs = 0, isFinished = true, finishedAtMs = 7) shouldBe BookReadingState.Finished(7)
            state(positionMs = HOUR - 1, finishedAtMs = null) shouldBe BookReadingState.Finished(LAST_PLAYED)
            state(positionMs = 1_000) shouldBe BookReadingState.InProgress
            state(positionMs = 1_000, durationMs = 0) shouldBe BookReadingState.InProgress
            state(positionMs = 0) shouldBe BookReadingState.Unfinished
        }

        // ── When an order has a card ────────────────────────────────────────────

        test("no card until something in the order is finished") {
            cards(followingUltimate).shouldBeEmpty()
        }

        test("the card is the first unfinished book, with its place and the page to open") {
            val card = cards(followingUltimate, "elantris" to done(1), "final-empire" to done(2)).single()

            card.bookId shouldBe BookId("well")
            card.orderName shouldBe "Ultimate Read Order"
            card.number shouldBe 3
            card.total shouldBe 8
            card.seriesId shouldBe COSMERE
        }

        test("a book skipped earlier is next, even with later ones finished") {
            cards(followingUltimate, "elantris" to done(1), "warbreaker" to done(2)).books() shouldContainExactly
                ["final-empire"]
        }

        test("no card while any book in the order is in progress: started, skipped ahead, abandoned or reread") {
            for (reading in ["final-empire", "alloy"]) {
                cards(followingUltimate, "elantris" to done(1), reading to BookReadingState.InProgress).shouldBeEmpty()
            }
        }

        test("a book in progress that the shelf doesn't have is the card, also in an order with nothing finished") {
            val inProgress = statesOf("well" to BookReadingState.InProgress)

            upNextCards(followingUltimate.followed(), inProgress).books() shouldContainExactly ["well"]
            upNextCards(followingUltimate.followed(), inProgress + statesOf("elantris" to done(1))).books() shouldContainExactly
                ["well"]
        }

        test("a book in the player is no card, but doesn't hide another one in progress") {
            val loaded = LoadedReading(book = BookId("final-empire"))
            val reading = "final-empire" to BookReadingState.InProgress

            fun cardsBeside(vararg read: Pair<String, BookReadingState>) =
                upNextCards(followingUltimate.followed(), statesOf(reading, *read), loaded = loaded).books()

            cardsBeside("elantris" to done(1)).shouldBeEmpty()
            cardsBeside("elantris" to done(1), "well" to BookReadingState.InProgress) shouldContainExactly ["well"]
        }

        test("an order with nothing finished comes after those with a finish") {
            val a = order("1", ERA1, "final-empire", "well")
            val b = order("2", STORMLIGHT, "way-of-kings", "words")
            val resolver = resolver([a, b], mapOf(ERA1 to a.choice, STORMLIGHT to b.choice))
            val states = statesOf("final-empire" to BookReadingState.InProgress, "way-of-kings" to done(1))

            upNextCards(resolver.followed(), states).books() shouldContainExactly ["words", "final-empire"]
        }

        test("a book outside the order in progress changes nothing") {
            cards(followingUltimate, "elantris" to done(1), "shadows" to BookReadingState.InProgress).books() shouldContainExactly
                ["final-empire"]
        }

        test("a finished order has no card") {
            val everything = ultimate.entries.map { it.bookId.value to done(1) }.toTypedArray()
            cards(followingUltimate, *everything).shouldBeEmpty()
        }

        test("only the books of the pages it is followed on count") {
            val onMistborn = resolver([ultimate], mapOf(MISTBORN to ultimate.choice))

            cards(onMistborn, "elantris" to done(1)).shouldBeEmpty()
            cards(onMistborn, "final-empire" to done(1), "warbreaker" to BookReadingState.InProgress).books() shouldContainExactly
                ["well"]
        }

        test("a book the reader can't see is passed over, and so is one they finished and lost") {
            val withoutWell = MEMBERSHIPS.filter { it.bookId != "well" }
            val resolver = resolver([ultimate], mapOf(COSMERE to ultimate.choice), withoutWell)

            cards(resolver, "elantris" to done(1), "final-empire" to done(1)).single().run { number to bookId.value } shouldBe
                (3 to "hero")
            cards(resolver, "well" to done(1)).shouldBeEmpty()
        }

        test("finishing a book with two places finishes both") {
            val twice = order("twice", ERA1, "final-empire", "well", "final-empire", "hero")
            val resolver = resolver([twice], mapOf(ERA1 to twice.choice))

            cards(resolver, "final-empire" to done(1), "well" to done(2)).single().run { number to bookId.value } shouldBe
                (4 to "hero")
        }

        // ── Several orders ──────────────────────────────────────────────────────

        test("the most recent finish comes first, ties go by name, and three show at most") {
            val a = order("1", ERA1, "final-empire", "well", name = "Beta")
            val b = order("2", ERA2, "alloy", "shadows", name = "alpha")
            val c = order("3", STORMLIGHT, "way-of-kings", "words")
            val d = order("4", COSMERE, "elantris", "warbreaker")
            val resolver =
                resolver([a, b, c, d], mapOf(ERA1 to a.choice, ERA2 to b.choice, STORMLIGHT to c.choice, COSMERE to d.choice))

            cards(
                resolver,
                "final-empire" to done(5),
                "alloy" to done(5),
                "way-of-kings" to done(9),
                "elantris" to done(1),
            ).map { it.orderId.value } shouldContainExactly ["3", "2", "1"]
        }

        test("a book two orders point to is the first one's card, and the next orders move up") {
            val short = order("short", MISTBORN, "final-empire", "well", name = "A short one")
            val other = order("other", STORMLIGHT, "way-of-kings", "words")
            val last = order("last", ERA2, "alloy", "shadows")
            val resolver =
                resolver(
                    [ultimate, short, other, last],
                    mapOf(
                        COSMERE to ultimate.choice,
                        MISTBORN to short.choice,
                        STORMLIGHT to other.choice,
                        ERA2 to last.choice,
                    ),
                )
            // Ultimate has the later finish, so its card stays; `way-of-kings` belongs to it as well.
            val read = ["elantris" to done(3), "final-empire" to done(2), "way-of-kings" to done(1), "alloy" to done(0)]

            cards(resolver, *read.toTypedArray()).map { it.orderId.value to it.bookId.value } shouldContainExactly
                ["ultimate" to "well", "other" to "words", "last" to "shadows"]
        }

        // ── After a finished book ───────────────────────────────────────────────

        test("the book after a finished one is what the order continues with") {
            fun next(vararg read: Pair<String, BookReadingState>) =
                nextAfter(BookId("final-empire"), followingUltimate.followed(), statesOf(*read))?.run { bookId.value }

            next() shouldBe "elantris"
            next("elantris" to done(1)) shouldBe "well"
            next("elantris" to done(1), "hero" to BookReadingState.InProgress) shouldBe "hero"
            // Its own finish may not be saved yet.
            next("elantris" to done(1), "final-empire" to BookReadingState.InProgress) shouldBe "well"
        }

        test("a book in no followed order, or in a finished one, has no next from an order") {
            val short = order("short", ERA1, "final-empire", "well")
            val resolver = resolver([short], mapOf(ERA1 to short.choice))

            nextAfter(BookId("alloy"), resolver.followed(), emptyMap()).shouldBeNull()
            nextAfter(BookId("well"), resolver.followed(), statesOf("final-empire" to done(1))).shouldBeNull()
        }

        test("with two orders followed, the one with nothing in progress answers, as it does on Home; then the first by name") {
            val a = order("2", MISTBORN, "final-empire", "shadows", "well", name = "a")
            val b = order("1", COSMERE, "final-empire", "warbreaker", "elantris", name = "B")

            fun next(vararg read: Pair<String, BookReadingState>): String? {
                val followed = resolver([a, b], mapOf(MISTBORN to a.choice, COSMERE to b.choice)).followed()
                // They come in no particular order, so either way round must do.
                return [followed, followed.reversed()]
                    .map { nextAfter(BookId("final-empire"), it, statesOf("final-empire" to done(1), *read))?.run { bookId.value } }
                    .distinct()
                    .single()
            }

            next() shouldBe "shadows"
            next("shadows" to BookReadingState.InProgress) shouldBe "warbreaker"
            next("warbreaker" to BookReadingState.InProgress) shouldBe "shadows"
            next("well" to BookReadingState.InProgress, "elantris" to BookReadingState.InProgress) shouldBe "well"
            // Nothing left to read in B.
            next("well" to BookReadingState.InProgress, "warbreaker" to done(1), "elantris" to done(1)) shouldBe "well"
        }

        // ── Home and the series page agree ──────────────────────────────────────

        test("whatever is read and however it is followed, a card names the book its page continues with") {
            val random = Random(962)
            var shown = 0
            repeat(500) {
                val orders =
                    [COSMERE, MISTBORN, ERA1, STORMLIGHT].mapIndexed { index, series ->
                        val books = BOOKS.shuffled(random).take(random.nextInt(1, BOOKS.size + 1))
                        order("o$index", series, *books.toTypedArray())
                    }
                val choices = mutableMapOf<SeriesId, ReadingOrderChoice>()
                for (series in [COSMERE, MISTBORN, ERA1, ERA2, STORMLIGHT]) {
                    if (random.nextInt(3) > 0) choices[series] = orders.random(random).choice
                }
                val resolver = resolver(orders, choices)
                val states =
                    BOOKS.associate { book ->
                        BookId(book) to
                            when (random.nextInt(8)) {
                                0 -> BookReadingState.InProgress
                                in 1..4 -> done(random.nextLong(10))
                                else -> BookReadingState.Unfinished
                            }
                    }
                val shelf = shelfOf(states).filter { random.nextBoolean() }
                for (card in upNextCards(resolver.followed(), states, shelf = shelf)) {
                    shown++
                    val page = cosmerePage(resolver, card.seriesId)
                    page
                        .next(
                            inProgress = states.filterValues { state -> state is BookReadingState.InProgress }.keys,
                            finished = states.filterValues { state -> state is BookReadingState.Finished }.keys,
                            entries = page.entryProgress(states),
                        )?.bookId shouldBe card.bookId.value
                    page.order.selected shouldBe SeriesOrderChoiceUi.UserMade(card.orderId.value)
                }
            }
            (shown > 100) shouldBe true
        }
    })

private const val HOUR = 3_600_000L
private const val LAST_PLAYED = 5L

private val BOOKS = MEMBERSHIPS.map { it.bookId }

private val followingUltimate = resolver([ultimate], mapOf(COSMERE to ultimate.choice))

private fun done(at: Long) = BookReadingState.Finished(at)

private fun state(
    positionMs: Long,
    durationMs: Long = HOUR,
    isFinished: Boolean = false,
    finishedAtMs: Long? = null,
) = bookReadingStateOf(
    positionMs = positionMs,
    durationMs = durationMs,
    isFinished = isFinished,
    finishedAtMs = finishedAtMs,
    lastPlayedAtMs = LAST_PLAYED,
)

private fun statesOf(vararg read: Pair<String, BookReadingState>) = read.associate { [id, state] -> BookId(id) to state }

private fun cards(
    resolver: ReadingOrderResolver,
    vararg read: Pair<String, BookReadingState>,
): List<UpNext> {
    val states = statesOf(*read)
    return upNextCards(resolver.followed(), states, shelf = shelfOf(states))
}

/** Continue listening, which has every book in progress. */
private fun shelfOf(states: Map<BookId, BookReadingState>) =
    states.filterValues { it is BookReadingState.InProgress }.keys.map { OnTheShelf(it) }

private fun List<UpNext>.books(): List<String> = map { it.bookId.value }

/** [id]'s page as the reader would see it. */
private fun cosmerePage(
    resolver: ReadingOrderResolver,
    id: SeriesId,
): SeriesPage {
    val hierarchy = cosmereHierarchy()
    val books = MEMBERSHIPS.map { book(it.bookId, it.seriesId, sequence = null, year = null) }
    return seriesPage(
        seriesWithBooks = checkNotNull(hierarchy.seriesWithBooks(id.value, books)),
        lineage =
            SeriesLineageResolver(hierarchy.series)
                .resolve(id.value, books.filter { it.id.value in hierarchy.subtreeBookIds(id.value) }),
        orders = resolver.ordersOn(id, ReadingOrderAccess(userId = "me", isAdmin = false, canMake = false)),
        entryBooks = EntryBooks(),
    )
}

/** Where the reader is with each entry of the order [this] page lists, by entry id. */
private fun SeriesPage.entryProgress(states: Map<BookId, BookReadingState>): Map<String, EntryProgressUi> =
    buildMap {
        for (row in (order.list as? SeriesOrderList.Numbered)?.rows.orEmpty()) {
            when (states.getValue(row.book.id)) {
                is BookReadingState.Finished -> put(row.entryId, EntryProgressUi.Finished)
                is BookReadingState.InProgress -> put(row.entryId, EntryProgressUi.InProgress(50, 0.5f, HOUR / 2))
                is BookReadingState.Unfinished -> Unit
            }
        }
    }
