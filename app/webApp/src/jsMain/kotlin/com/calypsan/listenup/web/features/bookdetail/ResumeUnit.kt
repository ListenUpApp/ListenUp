package com.calypsan.listenup.web.features.bookdetail

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.bookdetail.FinishedSpan
import com.calypsan.listenup.client.presentation.bookdetail.ReadingStage
import com.calypsan.listenup.web.design.ProgressBar
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import kotlin.js.Date
import kotlin.js.dateLocaleOptions
import kotlin.time.Duration.Companion.milliseconds

/**
 * Book Detail's progress unit on the web: "Ch. 6 · Bridge Four" with "11% · 40h 31m left" over the bar
 * while in progress (the title alone for a chapter shown as its part's header); "Finished · 12 Feb – 3 Mar 2026" once finished; nothing before it starts. It sits directly
 * above the action row, so where you are reads before what to do next.
 */
@Composable
internal fun ResumeUnit(ready: BookDetailUiState.Ready) {
    when (ready.readingStage) {
        ReadingStage.NotStarted -> {}

        ReadingStage.Finished -> {
            // A finish with no recorded date still says Finished rather than leaving a gap.
            Div(attrs = { classes("bd-unit") }) {
                Span(attrs = { classes("bd-unit-finished") }) {
                    Text(ready.finishedSpan?.let(::finishedSpanText) ?: "Finished")
                }
            }
        }

        ReadingStage.InProgress -> {
            val fraction = ready.progress ?: 0f
            val percent = ready.progressPercent ?: 0
            val left = ready.timeRemainingMs?.let { DurationFormatter.hoursMinutesAlways(it.milliseconds) }
            Div(attrs = { classes("bd-unit") }) {
                Div(attrs = { classes("bd-unit-row") }) {
                    Span(attrs = { classes("bd-unit-ch") }) {
                        ready.currentChapter?.let { chapter ->
                            Text(
                                listOfNotNull(
                                    chapter.partTitle,
                                    chapter.number?.let { "Ch. $it" },
                                    chapter.title,
                                ).joinToString(" · "),
                            )
                        }
                    }
                    Span(attrs = { classes("bd-unit-left") }) {
                        Text(listOfNotNull("$percent%", left?.let { "$it left" }).joinToString(" · "))
                    }
                }
                ProgressBar(value = fraction, label = "Listening progress", percent = percent)
            }
        }
    }
}

/** "Finished · 12 Feb – 3 Mar 2026", or "Finished · 3 Mar 2026" within a day or when the start was never recorded. */
internal fun finishedSpanText(span: FinishedSpan): String {
    val finished = calendarDay(span.finishedAtMs, withYear = true)
    val started = span.startedAtMs?.takeIf { calendarDay(it, withYear = true) != finished }
    return listOfNotNull(
        started?.let {
            calendarDay(it, withYear = false)
        },
        finished,
    ).joinToString(" – ", prefix = "Finished · ")
}

/** A calendar day in the reader's own locale ("12 Feb 2026", or "Feb 12, 2026" in the US). */
internal fun calendarDay(
    epochMs: Long,
    withYear: Boolean,
): String =
    Date(epochMs.toDouble()).toLocaleDateString(
        "default",
        dateLocaleOptions {
            day = "numeric"
            month = "short"
            if (withYear) year = "numeric"
        },
    )
