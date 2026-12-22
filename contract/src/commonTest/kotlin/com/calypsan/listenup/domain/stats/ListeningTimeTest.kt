package com.calypsan.listenup.domain.stats

import com.calypsan.listenup.api.dto.activity.ListenSpan
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.random.Random

private const val MINUTE = 60_000L

private fun span(
    startMin: Long,
    endMin: Long,
    bookId: String = "red-rising",
) = ListenSpan(userId = "kyle", bookId = bookId, startedAtMs = startMin * MINUTE, endedAtMs = endMin * MINUTE)

/** Minutes each span is counted for, in the order the rule returns them (by end). */
private fun List<ListenSpan>.countedMinutes(): List<Long> = countedOnce().map { it.countedMs / MINUTE }

/** The one rule for adding listening up: every total on every surface reads it. */
class ListeningTimeTest :
    FunSpec({
        test("spans that don't overlap each count whole") {
            [span(0, 10), span(10, 25), span(30, 40)].countedMinutes() shouldBe [10, 15, 10]
        }

        test("an hour on two devices together is an hour") {
            [span(0, 60), span(0, 60)].countedMinutes() shouldBe [60, 0]
        }

        test("the stretch two spans share belongs to the one that ended first, whatever the books") {
            [span(30, 90, bookId = "dune"), span(0, 60)].countedMinutes() shouldBe [60, 30]
        }

        test("a span around several others counts only what none of them did") {
            [span(0, 60), span(10, 20), span(15, 30), span(40, 50)].countedMinutes() shouldBe [10, 10, 10, 30]
        }

        test("a span that ends before it begins counts nothing and hides nothing") {
            [span(20, 10), span(0, 30)].countedMinutes() shouldBe [0, 30]
        }

        test("a window counts whole the spans that ended in it") {
            [span(0, 40), span(50, 70)].countedOnce().secondsSince(60 * MINUTE) shouldBe 20 * 60L
        }

        test("time already counted before the window opened is not counted again inside it") {
            val counted = [span(0, 50), span(30, 90)].countedOnce()

            counted.secondsSince(60 * MINUTE) shouldBe 40 * 60L
            counted.secondsSince(0L) shouldBe 90 * 60L
        }

        test("each span is rounded down to whole seconds on its own") {
            val spans = [ListenSpan("kyle", "dune", 0L, 1_999L), ListenSpan("kyle", "dune", 5_000L, 6_999L)]

            spans.countedOnce().secondsSince(0L) shouldBe 2L
        }

        test("nothing in, nothing out") {
            emptyList<ListenSpan>().countedOnce().secondsSince(0L) shouldBe 0L
        }

        test("equals ticking off every instant by hand, in any arrival order") {
            repeat(500) { seed ->
                val random = Random(seed)
                val spans =
                    List(random.nextInt(0, 12)) {
                        val start = random.nextLong(0, 60)
                        ListenSpan("kyle", "b${random.nextInt(3)}", start, start + random.nextLong(-3, 25))
                    }

                withClue("seed=$seed spans=$spans") {
                    val counted = spans.shuffled(random).countedOnce()

                    counted.map { it.endedAtMs to it.countedMs } shouldBe byHand(spans)
                    counted.sumOf { it.countedMs } shouldBe
                        spans.flatMap { it.startedAtMs until it.endedAtMs }.toSet().size
                }
            }
        }
    })

/** The rule as an instant-by-instant tally: spans in end order, each taking the instants nobody has taken yet. */
private fun byHand(spans: List<ListenSpan>): List<Pair<Long, Long>> {
    val taken = mutableSetOf<Long>()
    return spans
        .sortedWith(compareBy({ it.endedAtMs }, { it.startedAtMs }))
        .map { span -> span.endedAtMs to (span.startedAtMs until span.endedAtMs).count { taken.add(it) }.toLong() }
}
