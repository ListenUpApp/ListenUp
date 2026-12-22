package com.calypsan.listenup.domain.stats

import com.calypsan.listenup.api.dto.activity.ListenSpan

private const val MILLIS_PER_SECOND = 1_000L

/**
 * What one listening span adds to a total, once the time an earlier-ending span already counted is left out.
 *
 * @property endedAtMs when the span ended, epoch milliseconds: the moment that decides its day and its windows.
 * @property countedMs the milliseconds only this span accounts for; 0 when earlier-ending spans covered all of it.
 */
data class CountedListen(
    val endedAtMs: Long,
    val countedMs: Long,
) {
    /** [countedMs] in whole seconds, rounded down: totals add these up, so a day's bar and its week agree. */
    val seconds: Long get() = countedMs / MILLIS_PER_SECOND
}

/**
 * The one rule for adding listening up, on the client and the server: each instant of one person's time counts
 * once, however many devices were playing and whichever books they played. An hour on a phone and a tablet
 * together is an hour.
 *
 * An instant several spans cover belongs to the one that ended first. So a day that is over keeps its number
 * when listening carries on past it, days add up to their week, and someone who never plays two devices at once
 * has every span counted whole on the day it ended. A span that ends before it begins counts nothing.
 *
 * [this] must be one person's spans, in any order; the result is in end order. To total a window, include the
 * spans that ended before it but overlap one that ended inside it: their time is already counted.
 */
fun List<ListenSpan>.countedOnce(): List<CountedListen> {
    val covered = Coverage(capacity = size)
    return sortedWith(compareBy({ it.endedAtMs }, { it.startedAtMs })).map { span ->
        CountedListen(endedAtMs = span.endedAtMs, countedMs = covered.add(span.startedAtMs, span.endedAtMs))
    }
}

/**
 * Whole seconds counted by the spans that ended at or after [windowStartMs]: the rule every [StatsWindow] shares.
 * A span that began before the window and ended inside it belongs to the window.
 */
fun List<CountedListen>.secondsSince(windowStartMs: Long): Long =
    sumOf { if (it.endedAtMs >= windowStartMs) it.seconds else 0L }

/**
 * The time covered so far, as separate stretches in time order. Spans arrive in end order, so a new one can only
 * touch the latest stretches: those it reaches back into are folded into it, and each is folded at most once.
 */
private class Coverage(
    capacity: Int,
) {
    private val starts = LongArray(capacity)
    private val ends = LongArray(capacity)
    private var size = 0

    /** Covers [startMs] to [endMs], which is no earlier than any end before it; returns how much of it was new. */
    fun add(
        startMs: Long,
        endMs: Long,
    ): Long {
        if (endMs <= startMs) return 0L
        var newMs = endMs - startMs
        var stretchStart = startMs
        while (size > 0 && ends[size - 1] > startMs) {
            size--
            newMs -= ends[size] - maxOf(starts[size], startMs)
            stretchStart = minOf(stretchStart, starts[size])
        }
        starts[size] = stretchStart
        ends[size] = endMs
        size++
        return newMs
    }
}
