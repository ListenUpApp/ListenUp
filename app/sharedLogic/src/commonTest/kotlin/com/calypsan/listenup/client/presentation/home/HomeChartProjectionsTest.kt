package com.calypsan.listenup.client.presentation.home

import com.calypsan.listenup.client.domain.DayBucket
import com.calypsan.listenup.client.domain.GenreShare
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * The Home chart projections, pinned because every failure mode here is silent: the bars still
 * draw, they are just against the wrong day or the wrong denominator.
 */
class HomeChartProjectionsTest :
    FunSpec({

        // Today is a Wednesday. Chosen so the expected labels are not palindromic and a reversal shows up.
        fun bucket(
            offset: Int,
            seconds: Long,
        ) = DayBucket(offset, seconds, date = "2026-12-${16 - offset}")

        fun week(vararg seconds: Long) = seconds.mapIndexed { offset, s -> bucket(offset, s) }

        test("today is the LAST column, not the first") {
            val columns = weekChartColumns(week(10, 20, 30, 40, 50, 60, 70))

            columns.last().isToday shouldBe true
            columns.first().isToday shouldBe false
            columns.last().totalSeconds shouldBe 10
        }

        test("labels come from each bucket's own weekday, oldest first, ending on today's") {
            val columns = weekChartColumns(week(1, 1, 1, 1, 1, 1, 1))

            // Six days before Wednesday is Thursday; the week reads T F S S M T W.
            columns.map { it.label } shouldBe ["T", "F", "S", "S", "M", "T", "W"]
        }

        test("each column carries its own date, for opening that day's history") {
            weekChartColumns(week(1, 1, 1)).map { it.date } shouldBe ["2026-12-14", "2026-12-15", "2026-12-16"]
        }

        test("a day's own offset decides isToday, so a short week still marks the right column") {
            // Only three buckets, and today is not at either end of the input order.
            val columns = weekChartColumns([bucket(2, 5), bucket(0, 9), bucket(1, 7)])

            columns.single { it.isToday }.totalSeconds shouldBe 9
        }

        test("a label is the bucket's stamped weekday, not one re-derived from a clock") {
            // Stamped as if counted in a zone already past midnight: today is Thursday there.
            val columns = weekChartColumns([DayBucket(0, 1, date = "2026-12-17"), DayBucket(1, 1, date = "2026-12-16")])

            columns.map { it.label } shouldBe ["W", "T"]
        }

        test("genre percentages are a share of the genres SHOWN, so they sum to about 100") {
            val bars =
                genreShareBars(
                    [
                        GenreShare("Fiction", 3),
                        GenreShare("Sci-Fi", 2),
                        GenreShare("Mystery", 1),
                    ],
                )

            // Raw seconds are 3/2/1 — nothing near a percentage — so this only passes if the
            // seconds are normalised against the sum of the three, not passed through.
            bars.map { it.percent } shouldBe [50, 33, 16]
        }

        test("all-zero listening yields zero bars rather than dividing by zero") {
            val bars = genreShareBars([GenreShare("Fiction", 0), GenreShare("Sci-Fi", 0)])

            bars.map { it.percent } shouldBe [0, 0]
        }

        test("no genres yields no bars") {
            genreShareBars([]) shouldBe []
        }
    })
