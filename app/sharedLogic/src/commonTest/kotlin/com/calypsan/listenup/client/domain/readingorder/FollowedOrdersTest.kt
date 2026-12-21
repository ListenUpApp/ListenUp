package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/** Which orders the reader follows, and which orders hold a book: what Book Detail's lines are drawn from. */
class FollowedOrdersTest :
    FunSpec({
        // ── Following ───────────────────────────────────────────────────────────

        test("an order chosen on a series is followed there, with every book of that page") {
            val followed = resolver([ultimate], mapOf(COSMERE to ultimate.choice)).followed().single()

            followed.order shouldBe ultimate
            followed.pages.map { it.seriesId } shouldContainExactly [COSMERE]
            followed.places.size shouldBe 8
            followed.total shouldBe 8
        }

        test("an outer order followed only on a sub-series counts that page's books, numbered in the full order") {
            val followed = resolver([ultimate], mapOf(MISTBORN to ultimate.choice)).followed().single()

            followed.places.map { it.number to it.bookId.value } shouldContainExactly
                [2 to "final-empire", 3 to "well", 4 to "hero", 8 to "alloy"]
            followed.total shouldBe 8
        }

        test("an order chosen on two series is followed once, over the books of both, the outer page first") {
            val both =
                resolver([ultimate], mapOf(ERA1 to ultimate.choice, COSMERE to ultimate.choice)).followed().single()
            both.pages.map { it.seriesId } shouldContainExactly [COSMERE, ERA1]
            both.places.size shouldBe 8

            val siblings =
                resolver([ultimate], mapOf(ERA2 to ultimate.choice, STORMLIGHT to ultimate.choice)).followed().single()
            siblings.places.map { it.bookId.value } shouldContainExactly ["way-of-kings", "words", "alloy"]
        }

        test("a choice the page can't show is not following") {
            val stormlightOnly = order("storm", COSMERE, "words")
            val resolver =
                resolver(
                    orders = [stormlightOnly],
                    choices =
                        mapOf(
                            // Nothing of it is on this page.
                            MISTBORN to stormlightOnly.choice,
                            // Deleted, or not synced yet.
                            STORMLIGHT to ReadingOrderChoice.UserMade(ReadingOrderId("gone")),
                            COSMERE to ReadingOrderChoice.PublicationOrder,
                        ),
                )

            resolver.followed().shouldBeEmpty()
        }

        test("a series moved out from under the order's series no longer follows it") {
            val stormlight = order("stormlight-order", STORMLIGHT, "words", "alloy")

            resolver([stormlight], mapOf(ERA2 to stormlight.choice)).followed().shouldBeEmpty()
        }

        // ── The orders that hold a book ─────────────────────────────────────────

        test("no order holds the book") {
            resolver([ultimate], mapOf(COSMERE to ultimate.choice)).ordersOf(BookId("shadows")) shouldBe OrdersOfBook()
        }

        test("a followed order gives the book's number and opens the page it is followed on") {
            val orders = resolver([ultimate], mapOf(COSMERE to ultimate.choice)).ordersOf(BookId("hero"))

            orders.followed.map { it.summary() } shouldContainExactly ["ultimate 4/8 cosmere"]
            orders.others.shouldBeEmpty()
        }

        test("followed on several series, it opens the outermost one that holds the book") {
            val everywhere =
                mapOf(ERA1 to ultimate.choice, COSMERE to ultimate.choice, MISTBORN to ultimate.choice)
            resolver([ultimate], everywhere).opens("hero") shouldBe COSMERE

            val below = mapOf(ERA1 to ultimate.choice, STORMLIGHT to ultimate.choice, MISTBORN to ultimate.choice)
            resolver([ultimate], below).opens("hero") shouldBe MISTBORN
        }

        test("picking Series order on a sub-series leaves the outer order followed for its books") {
            val choices = mapOf(COSMERE to ultimate.choice, MISTBORN to ReadingOrderChoice.SeriesOrder)

            resolver([ultimate], choices).opens("hero") shouldBe COSMERE
        }

        test("followed only on a series without the book, it is one of the others and opens the series it was made for") {
            val orders = resolver([ultimate], mapOf(STORMLIGHT to ultimate.choice)).ordersOf(BookId("hero"))

            orders.followed.shouldBeEmpty()
            orders.others.map { it.summary() } shouldContainExactly ["ultimate 4/8 cosmere"]
        }

        test("followed on several series without the book, it says the outermost of them") {
            val orders =
                resolver([ultimate], mapOf(ERA1 to ultimate.choice, MISTBORN to ultimate.choice)).ordersOf(BookId("elantris"))

            orders.others.single().followedElsewhere shouldBe MISTBORN
        }

        test("orders made for outer series come first, then by name") {
            val novellas = order("a", MISTBORN, "final-empire", name = "Mistborn with novellas")
            val chronology = order("b", COSMERE, "final-empire", name = "in-world chronology")
            val beginners = order("c", COSMERE, "final-empire", name = "Beginners")
            val all = [novellas, ultimate, chronology, beginners]
            val following = resolver(all, mapOf(COSMERE to ultimate.choice, MISTBORN to novellas.choice))

            following.ordersOf(BookId("final-empire")).followed.map { it.order.name } shouldContainExactly
                ["Ultimate Read Order", "Mistborn with novellas"]
            following.ordersOf(BookId("final-empire")).others.map { it.order.name } shouldContainExactly
                ["Beginners", "in-world chronology"]
        }

        test("a book the reader can't see leaves no gap, and a held one has no orders") {
            val withoutFinalEmpire = MEMBERSHIPS.filter { it.bookId != "final-empire" }
            val resolver = resolver([ultimate], mapOf(COSMERE to ultimate.choice), withoutFinalEmpire)

            resolver.ordersOf(BookId("hero")).followed.map { it.summary() } shouldContainExactly ["ultimate 3/7 cosmere"]
            resolver.ordersOf(BookId("final-empire")) shouldBe OrdersOfBook()
        }

        test("a book with two places shows its first, and the total counts places so the number never passes it") {
            val twice = order("twice", ERA1, "final-empire", "well", "final-empire", "hero")
            val resolver = resolver([twice], mapOf(ERA1 to twice.choice))

            resolver.ordersOf(BookId("final-empire")).followed.map { it.summary() } shouldContainExactly ["twice 1/4 era1"]
            resolver.ordersOf(BookId("hero")).followed.map { it.summary() } shouldContainExactly ["twice 4/4 era1"]
        }

        test("an order of 200 books numbers its last one") {
            val ids = (1..200).map { "b$it" }.toTypedArray()
            val long = order("long", ERA1, *ids)
            val resolver = resolver([long], mapOf(ERA1 to long.choice), ids.map { SeriesBookRef("era1", it) })

            resolver.ordersOf(BookId("b200")).followed.map { it.summary() } shouldContainExactly ["long 200/200 era1"]
        }
    })

private fun BookInOrder.summary() = "${order.id.value} $number/$total ${seriesId.value}"

private fun ReadingOrderResolver.opens(book: String): SeriesId = ordersOf(BookId(book)).followed.single().seriesId
