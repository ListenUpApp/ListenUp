package com.calypsan.listenup.client.widget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.shouldBe

class WidgetLayoutTest :
    FunSpec({
        test("each size the picker and the launcher offer gets its own shape") {
            mapOf(
                DpSize(169.dp, 107.dp) to WidgetShape.COVER_AND_BUTTON,
                DpSize(350.dp, 107.dp) to WidgetShape.ROW,
                DpSize(169.dp, 227.dp) to WidgetShape.SQUARE,
                DpSize(350.dp, 227.dp) to WidgetShape.WIDE,
                DpSize(350.dp, 346.dp) to WidgetShape.TALL,
                // The tightest published grid, a Pixel 4's five columns.
                DpSize(130.dp, 102.dp) to WidgetShape.COVER_AND_BUTTON,
                DpSize(276.dp, 102.dp) to WidgetShape.ROW,
                DpSize(130.dp, 220.dp) to WidgetShape.SQUARE,
                DpSize(276.dp, 220.dp) to WidgetShape.WIDE,
            ).forEach { [size, shape] -> widgetLayout(size, fontScale = 1f).shape shouldBe shape }
        }

        test("covers, margins and buttons are the board's, smaller on a narrow grid") {
            val roomy = widgetLayout(DpSize(169.dp, 107.dp), 1f)
            [roomy.cover, roomy.button, roomy.margin] shouldBe [72.dp, 56.dp, 16.dp]
            val narrow = widgetLayout(DpSize(130.dp, 102.dp), 1f)
            [narrow.cover, narrow.button, narrow.margin] shouldBe [50.dp, 48.dp, 12.dp]
            widgetLayout(DpSize(350.dp, 227.dp), 1f).cover shouldBe 120.dp
            widgetLayout(DpSize(276.dp, 220.dp), 1f).cover shouldBe 96.dp
        }

        test("the picker's 4 by 2 frame shows the wide shape on phones with short rows too") {
            for (frame in [DpSize(373.dp, 200.dp), DpSize(350.dp, 227.dp), DpSize(290.dp, 200.dp)]) {
                val shown = previewSizes.filter { it.width <= frame.width && it.height <= frame.height }
                val largest = shown.maxBy { it.width.value * it.height.value }
                widgetLayout(largest, 1f).shape shouldBe WidgetShape.WIDE
            }
        }

        test("the default size adds author and chapter") {
            val layout = widgetLayout(DpSize(350.dp, 227.dp), 1f)
            [layout.showsAuthor, layout.showsChapter] shouldBe [true, true]
            layout.titleLines shouldBe 2
        }

        test("a tall widget with nothing up next is the default layout, not a bar adrift in empty space") {
            val layout = widgetLayout(DpSize(350.dp, 346.dp), 1f, hasUpNext = false)
            layout.shape shouldBe WidgetShape.WIDE
            layout.cover shouldBe 120.dp
        }

        test("the tall size keeps the chapter beside its smaller cover") {
            widgetLayout(DpSize(350.dp, 346.dp), 1f).showsChapter shouldBe true
        }

        test("large text on a narrow grid wraps the time left instead of cutting it") {
            widgetLayout(DpSize(130.dp, 220.dp), 2f).run { [titleLines, timeLines] shouldBe [1, 2] }
        }

        test("rows appear with height: three at 4 by 3, taller ones at 4 by 4, none that would not fit") {
            widgetLayout(DpSize(350.dp, 346.dp), 1f).run { [rows, rowHeight] shouldBe [3, 48.dp] }
            widgetLayout(DpSize(350.dp, 465.dp), 1f).run { [rows, rowHeight] shouldBe [3, 64.dp] }
            widgetLayout(DpSize(350.dp, 300.dp), 1f).rows shouldBe 2
        }

        test("the largest text drops author and chapter first, then the bar or the cover") {
            widgetLayout(DpSize(169.dp, 227.dp), 2f).run {
                [bar, cover] shouldBe [null, 64.dp]
                titleLines shouldBe 2
            }
            widgetLayout(DpSize(350.dp, 107.dp), 2f).run { [bar, cover] shouldBe [null, null] }
            widgetLayout(DpSize(350.dp, 227.dp), 2f).run {
                [showsAuthor, showsChapter] shouldBe [false, false]
                cover shouldBe 72.dp
            }
            widgetLayout(DpSize(350.dp, 346.dp), 2f).run {
                cover shouldBe null
                [rows, rowHeight] shouldBe [2, 84.dp]
            }
        }

        test("at any size it can be stretched to, the button keeps 48dp and nothing is larger than the space") {
            for (width in 110..560 step 15) {
                for (height in 50..480 step 15) {
                    for (scale in listOf(0.85f, 1f, 1.3f, 1.5f, 2f)) {
                        val layout = widgetLayout(DpSize(width.dp, height.dp), scale)
                        val room = height.dp - layout.verticalMargin * 2
                        layout.button shouldBeGreaterThanOrEqualTo 48.dp
                        room shouldBeGreaterThanOrEqualTo 48.dp
                        room shouldBeGreaterThanOrEqualTo (layout.cover ?: 0.dp)
                        (layout.bar ?: 1.dp) shouldBeGreaterThanOrEqualTo 1.dp
                    }
                }
            }
        }
    })
