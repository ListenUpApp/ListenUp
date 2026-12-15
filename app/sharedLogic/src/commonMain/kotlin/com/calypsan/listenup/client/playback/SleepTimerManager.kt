package com.calypsan.listenup.client.playback

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.TimeSource

private val logger = KotlinLogging.logger {}

// Anchor for elapsed-time math. MONOTONIC, not wall-clock: a duration timer measures "time since
// the timer was armed", and on a wall clock an NTP step or a manual clock change (in either
// direction) would fire it early or stall it indefinitely — while the listener is asleep and
// cannot notice, let alone correct it. One module-level mark rather than one per timer keeps the
// seam a plain `() -> Long`, which tests satisfy with the coroutines-test scheduler.
private val processStartMark = TimeSource.Monotonic.markNow()

/**
 * Manages the sleep timer for audiobook playback.
 *
 * Features:
 * - Duration-based timers (15, 30, 45, 60, 120 minutes)
 * - End of chapter mode (pauses when chapter ends)
 * - Extend timer while active
 *
 * The actual fade-out and pause is performed by the consumer (PlayerSession), which drives
 * the engine.
 */
class SleepTimerManager(
    private val scope: CoroutineScope,
    /**
     * Wall-clock read seam. Its ONLY job is stamping the display-facing
     * [SleepTimerState.Active.startedAt]; elapsed time comes from [elapsedMillis] instead, so a
     * clock step can never move a deadline. Tests inject a virtual clock.
     */
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /**
     * Elapsed-time seam, read off a monotonic source (see [processStartMark]). Only differences
     * between two reads are meaningful — the absolute value has no epoch. Tests inject the
     * coroutines-test scheduler so the fire-after-duration behaviour is deterministic.
     */
    private val elapsedMillis: () -> Long = { processStartMark.elapsedNow().inWholeMilliseconds },
) {
    val state: StateFlow<SleepTimerState>
        field = MutableStateFlow<SleepTimerState>(SleepTimerState.Inactive)

    // Event emitted when timer fires - consumer performs fade and pause
    private val sleepEventChannel = Channel<Unit>(Channel.BUFFERED)
    val sleepEvent: Flow<Unit> = sleepEventChannel.receiveAsFlow()

    // Who started the running or fading timer, or null when none is. Kept here rather than read off the state
    // because FadingOut carries no source, and "Keep listening" during a fade must still know whose fade it was.
    private var activeSource: SleepTimerSource? = null

    private val userCancellationChannel = Channel<SleepTimerSource>(Channel.BUFFERED)

    /**
     * Each cancel the listener made (the sleep sheet, the notification, Keep listening), carrying the source of the
     * timer they cancelled. Internal cancels ([cancelTimer]: a book change, Close) are never announced.
     */
    val userCancellations: Flow<SleepTimerSource> = userCancellationChannel.receiveAsFlow()

    private var timerJob: Job? = null
    private var endOfChapterJob: Job? = null

    /**
     * The last chapter index the consumer reported, or -1 before it has reported any.
     *
     * ⛔ Deliberately NOT reset when a timer is cancelled or completed. It is not timer state — it
     * is where the listener *is*, fed continuously from `currentChapter` whether or not a timer is
     * running. Wiping it at [setTimer] (which cancels first) discards the baseline the very moment
     * one is needed, so the next boundary is spent re-learning it and end-of-chapter fires a whole
     * chapter late: the listener asks to stop at the end of chapter 5 and wakes up in chapter 7.
     * That is the one failure this mode cannot have, because they are asleep when it happens.
     *
     * It IS reset on a book change ([onBookChanged]) — the baseline is where the listener is *in
     * this book*, and it means nothing in the next one.
     */
    private var lastKnownChapterIndex: Int = -1

    /**
     * The book the timer belongs to, as last reported to [onBookChanged]. A new value is published only after the old
     * book's timer is cancelled, so a watcher seeing it can rely on that timer being gone.
     */
    val currentBookId: StateFlow<String?>
        field = MutableStateFlow<String?>(null)

    companion object {
        private const val TICK_INTERVAL_MS = 1000L
        private const val MS_PER_MINUTE = 60_000L
    }

    /**
     * Start a sleep timer with the specified mode, replacing any running one. [source] is who asked for it.
     */
    fun setTimer(
        mode: SleepTimerMode,
        source: SleepTimerSource = SleepTimerSource.Manual,
    ) {
        logger.info { "Setting sleep timer: $mode ($source)" }
        cancelTimer()
        activeSource = source

        when (mode) {
            is SleepTimerMode.Duration -> startDurationTimer(mode.minutes, source)
            is SleepTimerMode.EndOfChapter -> startEndOfChapterTimer(source)
        }
    }

    /**
     * Cancel the active timer silently: the internal cancel, for a book change or Close. A cancel the listener made
     * goes through [cancelByUser] instead.
     */
    fun cancelTimer() {
        logger.info { "Canceling sleep timer" }
        timerJob?.cancel()
        timerJob = null
        endOfChapterJob?.cancel()
        endOfChapterJob = null
        activeSource = null
        state.value = SleepTimerState.Inactive
    }

    /**
     * The listener cancelled the timer (or chose Keep listening during its fade). Cancels like [cancelTimer], then
     * announces the cancelled timer's source on [userCancellations]. With no timer running, it announces nothing.
     */
    fun cancelByUser() {
        val source = activeSource.takeIf { state.value != SleepTimerState.Inactive }
        cancelTimer()
        if (source != null) userCancellationChannel.trySend(source)
    }

    /**
     * Add time to an active duration timer.
     */
    fun extendTimer(additionalMinutes: Int) {
        val current = state.value
        if (current is SleepTimerState.Active && current.mode is SleepTimerMode.Duration) {
            val additionalMs = additionalMinutes * MS_PER_MINUTE
            val newRemaining = current.remainingMs + additionalMs
            val newTotal = current.totalMs + additionalMs

            logger.info {
                "Extending timer by $additionalMinutes min, new remaining: ${newRemaining / MS_PER_MINUTE} min"
            }

            state.value =
                current.copy(
                    remainingMs = newRemaining,
                    totalMs = newTotal,
                )
        }
    }

    /**
     * Tell the timer which book the listener is on. A change of book cancels any running timer
     * and clears the end-of-chapter baseline: a timer is a request about *this* book's chapters,
     * and carrying it (or its baseline) into the next book fires the fade at a boundary nobody
     * asked for — while the listener is asleep and cannot correct it. Re-reporting the same book
     * is a no-op, so a re-emitting upstream flow never cancels a live timer.
     */
    fun onBookChanged(bookId: String?) {
        if (bookId == currentBookId.value) return
        lastKnownChapterIndex = -1
        cancelTimer()
        currentBookId.value = bookId
    }

    /**
     * The listener moved the playhead into chapter [chapterIndex] (Next chapter, a chapter tap, a skip, a scrub).
     * An end-of-chapter timer means the end of the chapter they are now in, so the move is a new baseline and never
     * a chapter that ended: called before the engine reports the new chapter to [onChapterChanged].
     */
    fun onUserMovedTo(chapterIndex: Int) {
        lastKnownChapterIndex = chapterIndex
    }

    /**
     * Called by PlayerSession when the engine reports a new chapter: playback crossing a boundary on its own fires an
     * end-of-chapter timer. Moves the listener made are re-baselined first ([onUserMovedTo]).
     */
    @Suppress("CollapsibleIfStatements") // Nested if improves readability here
    fun onChapterChanged(newChapterIndex: Int) {
        val current = state.value
        if (current is SleepTimerState.Active && current.mode is SleepTimerMode.EndOfChapter) {
            // Chapter moved forward - previous chapter ended naturally
            if (lastKnownChapterIndex >= 0 && newChapterIndex > lastKnownChapterIndex) {
                logger.info { "Chapter ended ($lastKnownChapterIndex -> $newChapterIndex), triggering sleep" }
                triggerSleep()
            }
        }
        lastKnownChapterIndex = newChapterIndex
    }

    /**
     * Called by PlayerSession after fade completes.
     * Resets state to Inactive.
     */
    fun onFadeCompleted() {
        activeSource = null
        state.value = SleepTimerState.Inactive
        timerJob = null
        endOfChapterJob = null
        logger.info { "Sleep timer completed" }
    }

    private fun startDurationTimer(
        minutes: Int,
        source: SleepTimerSource,
    ) {
        val totalMs = minutes * MS_PER_MINUTE
        val startedAt = nowMillis()
        val startElapsedMs = elapsedMillis()

        state.value =
            SleepTimerState.Active(
                mode = SleepTimerMode.Duration(minutes),
                remainingMs = totalMs,
                totalMs = totalMs,
                startedAt = startedAt,
                source = source,
            )

        timerJob =
            scope.launch {
                logger.debug { "Starting $minutes minute timer" }

                while (isActive) {
                    delay(TICK_INTERVAL_MS)

                    val current = state.value
                    if (current !is SleepTimerState.Active) break

                    val elapsed = elapsedMillis() - startElapsedMs
                    val remaining = (current.totalMs - elapsed).coerceAtLeast(0)

                    state.value = current.copy(remainingMs = remaining)

                    if (remaining <= 0) {
                        logger.info { "Duration timer completed" }
                        triggerSleep()
                        break
                    }
                }
            }
    }

    private fun startEndOfChapterTimer(source: SleepTimerSource) {
        state.value =
            SleepTimerState.Active(
                mode = SleepTimerMode.EndOfChapter,
                remainingMs = 0,
                totalMs = 0,
                startedAt = nowMillis(),
                source = source,
            )
        logger.debug { "Started end-of-chapter timer, waiting for chapter change" }
    }

    private fun triggerSleep() {
        state.value = SleepTimerState.FadingOut
        sleepEventChannel.trySend(Unit)
    }
}
