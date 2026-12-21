package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * Which order a series page shows, over a Cosmere library:
 *
 * cosmere ─┬─ mistborn ─┬─ era1 (final-empire, well, hero)
 *          │            └─ era2 (alloy, shadows)
 *          ├─ stormlight (way-of-kings, words)
 *          └─ elantris, warbreaker
 */
class ReadingOrderResolverTest :
    FunSpec({
        // ── Which choice wins ───────────────────────────────────────────────────

        test("with no choice anywhere, a page shows Series order") {
            resolver().shownOn(MISTBORN) shouldBe ShownOrder.SeriesOrder(decidedBy = null)
        }

        test("a series' own choice beats the one above it") {
            val resolver =
                resolver(
                    orders = [ultimate],
                    choices = mapOf(COSMERE to ultimate.choice, MISTBORN to ReadingOrderChoice.PublicationOrder),
                )

            resolver.shownOn(MISTBORN) shouldBe ShownOrder.Publication(decidedBy = MISTBORN)
            resolver.shownOn(COSMERE).asChoice() shouldBe ultimate.choice
        }

        test("choosing Series order on a series turns off the order it would inherit") {
            val resolver =
                resolver(
                    orders = [ultimate],
                    choices = mapOf(COSMERE to ultimate.choice, MISTBORN to ReadingOrderChoice.SeriesOrder),
                )

            resolver.shownOn(MISTBORN) shouldBe ShownOrder.SeriesOrder(decidedBy = MISTBORN)
        }

        test("a series with no choice inherits from its nearest ancestor that has one") {
            val fromGrandparent = resolver(orders = [ultimate], choices = mapOf(COSMERE to ultimate.choice))
            fromGrandparent.shownOn(ERA1).shouldBeInstanceOf<ShownOrder.UserMade>().decidedBy shouldBe COSMERE

            val parentChoseToo =
                resolver(
                    orders = [ultimate],
                    choices = mapOf(COSMERE to ultimate.choice, MISTBORN to ReadingOrderChoice.PublicationOrder),
                )
            parentChoseToo.shownOn(ERA1) shouldBe ShownOrder.Publication(decidedBy = MISTBORN)
        }

        test("a choice of an order that is deleted or not synced yet is passed over for the next one up") {
            val resolver =
                resolver(
                    choices =
                        mapOf(
                            ERA1 to ReadingOrderChoice.UserMade(ReadingOrderId("deleted")),
                            MISTBORN to ReadingOrderChoice.UserMade(ReadingOrderId("not-synced")),
                            COSMERE to ReadingOrderChoice.PublicationOrder,
                        ),
                )

            resolver.shownOn(ERA1) shouldBe ShownOrder.Publication(decidedBy = COSMERE)
        }

        test("an inherited order with none of this page's books is passed over for the next one up") {
            val era2Only = order("era2-only", MISTBORN, "alloy", "shadows")
            val resolver =
                resolver(
                    orders = [era2Only],
                    choices = mapOf(MISTBORN to era2Only.choice, COSMERE to ReadingOrderChoice.PublicationOrder),
                )

            resolver.shownOn(ERA1) shouldBe ShownOrder.Publication(decidedBy = COSMERE)
            resolver.shownOn(ERA2).asChoice() shouldBe era2Only.choice
        }

        test("a series' own choice of an order above it is passed over too when it has no books here") {
            val era2Only = order("era2-only", MISTBORN, "alloy")
            val resolver = resolver(orders = [era2Only], choices = mapOf(ERA1 to era2Only.choice))

            resolver.shownOn(ERA1) shouldBe ShownOrder.SeriesOrder(decidedBy = null)
        }

        test("an empty order still shows on the page it was made for, but never below it") {
            val empty = order("new", MISTBORN)
            val resolver = resolver(orders = [empty], choices = mapOf(MISTBORN to empty.choice))

            resolver.shownOn(MISTBORN) shouldBe
                ShownOrder.UserMade(decidedBy = MISTBORN, order = empty, places = [], total = 0)
            resolver.shownOn(ERA1) shouldBe ShownOrder.SeriesOrder(decidedBy = null)
        }

        test("a choice of an order from outside the series' lineage is passed over") {
            val stormlight = order("storm", STORMLIGHT, "way-of-kings", "final-empire")
            val below = order("era1-order", ERA1, "final-empire")
            val resolver =
                resolver(
                    orders = [stormlight, below],
                    choices = mapOf(ERA1 to stormlight.choice, MISTBORN to below.choice),
                )

            resolver.shownOn(ERA1) shouldBe ShownOrder.SeriesOrder(decidedBy = null)
            resolver.shownOn(MISTBORN) shouldBe ShownOrder.SeriesOrder(decidedBy = null)
        }

        // ── Numbers ─────────────────────────────────────────────────────────────

        test("a sub-series page numbers its books by their place in the full order") {
            val resolver = resolver(orders = [ultimate], choices = mapOf(COSMERE to ultimate.choice))

            val shown = resolver.shownOn(MISTBORN).shouldBeInstanceOf<ShownOrder.UserMade>()

            shown.numbered() shouldContainExactly [2 to "final-empire", 3 to "well", 4 to "hero", 8 to "alloy"]
            shown.total shouldBe 8
        }

        test("a book the reader can't see leaves no gap in the numbers and is not counted") {
            val resolver =
                resolver(
                    orders = [ultimate],
                    choices = mapOf(COSMERE to ultimate.choice),
                    memberships = MEMBERSHIPS.filter { it.bookId != "well" },
                )

            val shown = resolver.shownOn(MISTBORN).shouldBeInstanceOf<ShownOrder.UserMade>()

            shown.numbered() shouldContainExactly [2 to "final-empire", 3 to "hero", 7 to "alloy"]
            shown.total shouldBe 7
            resolver
                .offeredOn(COSMERE)
                .single()
                .orders
                .single()
                .total shouldBe 7
        }

        test("a book with two entries takes two places, told apart by their entry ids") {
            val twice = order("twice", ERA1, "final-empire", "well", "final-empire")
            val resolver = resolver(orders = [twice], choices = mapOf(ERA1 to twice.choice))

            val shown = resolver.shownOn(ERA1).shouldBeInstanceOf<ShownOrder.UserMade>()

            shown.numbered() shouldContainExactly [1 to "final-empire", 2 to "well", 3 to "final-empire"]
            shown.places.map { it.entryId.value } shouldContainExactly ["twice-0", "twice-1", "twice-2"]
        }

        test("a book with two places is one of the order's books, not two") {
            val twice = order("twice", MISTBORN, "final-empire", "alloy", "final-empire", "alloy", "well")
            val resolver = resolver(orders = [twice], choices = mapOf(MISTBORN to twice.choice))

            resolver.shownOn(ERA1).shouldBeInstanceOf<ShownOrder.UserMade>().total shouldBe 3
            resolver.offeredOn(ERA1) shouldContainExactly
                [OfferedOrders(MISTBORN, "Mistborn", [OfferedOrder(twice, booksHere = 2, total = 3)])]
        }

        // ── What a page offers ──────────────────────────────────────────────────

        test("a page offers its own orders by name, then those above it that reach a book here, nearest first") {
            val novellas = order("novellas", MISTBORN, "final-empire", name = "with novellas")
            val another = order("another", MISTBORN, name = "Another")
            val stormlightOnly = order("storm", COSMERE, "words", name = "Stormlight first")
            val era2Only = order("era2-only", MISTBORN, "alloy", name = "Era 2")
            val resolver = resolver(orders = [stormlightOnly, ultimate, novellas, another, era2Only])

            resolver.offeredOn(MISTBORN) shouldContainExactly
                [
                    OfferedOrders(
                        MISTBORN,
                        "Mistborn",
                        [
                            OfferedOrder(another, booksHere = 0, total = 0),
                            OfferedOrder(era2Only, booksHere = 1, total = 1),
                            OfferedOrder(novellas, booksHere = 1, total = 1),
                        ],
                    ),
                    OfferedOrders(COSMERE, "Cosmere", [OfferedOrder(ultimate, booksHere = 4, total = 8)]),
                ]
            resolver.offeredOn(ERA1).map { it.seriesName } shouldContainExactly ["Mistborn", "Cosmere"]
        }

        test("a page with no orders to offer offers no groups") {
            resolver().offeredOn(MISTBORN).shouldBeEmpty()
        }

        // ── What a pick stores ──────────────────────────────────────────────────

        test("picking what the series would inherit anyway clears its own choice") {
            val resolver =
                resolver(
                    orders = [ultimate],
                    choices = mapOf(COSMERE to ultimate.choice, MISTBORN to ReadingOrderChoice.SeriesOrder),
                )

            resolver.choiceToStore(MISTBORN, ultimate.choice).shouldBeNull()
        }

        test("picking anything else is stored") {
            val other = order("other", COSMERE, "hero")
            val resolver = resolver(orders = [ultimate, other], choices = mapOf(COSMERE to ultimate.choice))

            for (choice in [ReadingOrderChoice.SeriesOrder, ReadingOrderChoice.PublicationOrder, other.choice]) {
                resolver.choiceToStore(MISTBORN, choice) shouldBe choice
            }
        }

        test("with nothing chosen above, picking Series order clears the choice") {
            val resolver = resolver(choices = mapOf(MISTBORN to ReadingOrderChoice.PublicationOrder))

            resolver.choiceToStore(MISTBORN, ReadingOrderChoice.SeriesOrder).shouldBeNull()
        }

        test("what a series would inherit passes over a choice above it that can't show here") {
            val stormlightOnly = order("storm", COSMERE, "words")
            val resolver = resolver(orders = [stormlightOnly], choices = mapOf(COSMERE to stormlightOnly.choice))

            resolver.choiceToStore(MISTBORN, ReadingOrderChoice.SeriesOrder).shouldBeNull()
        }
    })

private val COSMERE = SeriesId("cosmere")
private val MISTBORN = SeriesId("mistborn")
private val ERA1 = SeriesId("era1")
private val ERA2 = SeriesId("era2")
private val STORMLIGHT = SeriesId("stormlight")

private val MEMBERSHIPS: List<SeriesBookRef> =
    [
        SeriesBookRef("era1", "final-empire"),
        SeriesBookRef("era1", "well"),
        SeriesBookRef("era1", "hero"),
        SeriesBookRef("era2", "alloy"),
        SeriesBookRef("era2", "shadows"),
        SeriesBookRef("stormlight", "way-of-kings"),
        SeriesBookRef("stormlight", "words"),
        SeriesBookRef("cosmere", "elantris"),
        SeriesBookRef("cosmere", "warbreaker"),
    ]

/** Eight of the Cosmere's nine books; Mistborn's are its 2nd, 3rd, 4th and 8th. */
private val ultimate =
    order(
        "ultimate",
        COSMERE,
        "elantris",
        "final-empire",
        "well",
        "hero",
        "warbreaker",
        "way-of-kings",
        "words",
        "alloy",
        name = "Ultimate Read Order",
    )

private val ReadingOrder.choice get() = ReadingOrderChoice.UserMade(id)

private fun ShownOrder.UserMade.numbered(): List<Pair<Int, String>> = places.map { it.number to it.bookId.value }

private fun order(
    id: String,
    seriesId: SeriesId,
    vararg books: String,
    name: String = id,
) = ReadingOrder(
    id = ReadingOrderId(id),
    seriesId = seriesId,
    name = name,
    createdBy = "maker",
    makerName = null,
    lastChangedAt = 0,
    entries = books.mapIndexed { index, book -> ReadingOrderEntry(ReadingOrderEntryId("$id-$index"), BookId(book)) },
)

private fun resolver(
    orders: List<ReadingOrder> = [],
    choices: Map<SeriesId, ReadingOrderChoice> = emptyMap(),
    memberships: List<SeriesBookRef> = MEMBERSHIPS,
): ReadingOrderResolver {
    fun series(
        id: SeriesId,
        name: String,
        parent: SeriesId? = null,
        position: Int? = null,
    ) = Series(id = id, name = name, parentId = parent, parentPosition = position)

    return ReadingOrderResolver(
        hierarchy =
            SeriesHierarchy(
                series =
                    [
                        series(COSMERE, "Cosmere"),
                        series(MISTBORN, "Mistborn", COSMERE, 0),
                        series(ERA1, "Mistborn Era 1", MISTBORN, 0),
                        series(ERA2, "Mistborn Era 2", MISTBORN, 1),
                        series(STORMLIGHT, "Stormlight", COSMERE, 1),
                    ],
                memberships = memberships,
            ),
        readingOrders = ReadingOrders(orders, choices),
    )
}
