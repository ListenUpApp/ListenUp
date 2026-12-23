package com.calypsan.listenup.konsist

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/** Planted inputs for [rawSpanLengthLines], so the rule is known to fire before it is trusted. */
class ListeningTimeComesFromCountedOnceRuleSelfTest :
    FunSpec({
        test("every shape the old totals used is reported by line") {
            val source =
                """
                |val wallSeconds = (event.endedAt - event.startedAt) / 1000L
                |SELECT SUM((ended_at - started_at) / 1000) FROM listening_events
                |total += span.endedAtMs - span.startedAtMs
                """.trimMargin()
            rawSpanLengthLines(source) shouldBe [1, 2, 3]
        }

        test("a subtraction by name or over two lines, and a sum of span lengths, are reported by the line they start on") {
            val source =
                """
                |val wall = event.endedAt.minus(event.startedAt)
                |val split =
                |    span.endedAtMs -
                |        span.startedAtMs
                |val total = spans.sumOf { it.listenedMs }
                |val perBook = spans.filter { it.bookId == id }.sumOf { span ->
                |    span.listenedMs
                |}
                |val byReference = spans.sumOf(ListenSpan::listenedMs)
                """.trimMargin()
            rawSpanLengthLines(source) shouldBe [1, 3, 5, 6, 9]
        }

        test("comments, comparisons and the shared rule are not reported") {
            val source =
                """
                |// endedAt - startedAt
                | * `(endedAt - startedAt) / 1000`
                |-- ended_at - started_at
                |if (endedAt < startedAt) return
                |spans.countedOnce().secondsSince(weekStart)
                |spans.countedOnce().sumOf { it.countedMs }
                |chapters.sumOf { it.durationMs }
                |val ended = span.endedAt // - span.startedAt
                """.trimMargin()
            rawSpanLengthLines(source).shouldBeEmpty()
        }
    })
