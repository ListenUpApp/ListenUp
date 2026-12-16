package com.calypsan.listenup.client.playback

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val logger = KotlinLogging.logger {}

/**
 * Bedtime: during the listener's sleep hours, starting playback starts the sleep timer for them, and so does bedtime
 * beginning mid-listen. A timer already running (or fading) always wins, whoever set it. Cancelling a bedtime timer
 * means "not tonight" on this device until the window ends. Reads the device's clock and zone, never the account's
 * stats zone.
 *
 * A fresh play is the engine reaching PLAYING from a settled phase that wasn't PLAYING (a buffering blip mid-listen
 * doesn't count), or playing a different book than last time: a book change cancels the old book's timer silently, and
 * an engine may switch books without ever settling in between. The book is the timer's own
 * ([SleepTimerManager.currentBookId]), not the engine's, so the new book is seen only once its cancel has happened. Bedtime beginning is a re-check, while playing, finding
 * a window it hasn't seen before (tonight's, or one a settings or zone change just put around now); the re-check runs
 * at least once a minute, so a clock or zone change the platform doesn't announce is caught too.
 *
 * Touched only on [scope], like the [SleepTimerManager] it drives. Its state is in memory, so the decision about a
 * play never suspends (and so is never lost to the next engine update cancelling it).
 */
internal class BedtimeSleep(
    private val phase: StateFlow<EnginePhase>,
    private val settings: StateFlow<BedtimeSettings>,
    private val timer: SleepTimerManager,
    private val dismissals: BedtimeDismissalStore,
    private val clock: Clock,
    private val zone: () -> TimeZone,
    private val scope: CoroutineScope,
) {
    private var lastSettledPhase = EnginePhase.IDLE
    private var lastPlayedBook: String? = null

    // The start of the last window seen (bedtime off forgets it, so turning bedtime on inside a window is bedtime
    // beginning). Bedtime begins when a window not yet seen is entered; the first evaluation only records where now
    // is. Identity, not "outside then inside", so a fall-back night's repeated hour doesn't begin the window again.
    private var lastWindowStart: Instant? = null
    private var evaluated = false

    // The store's value, loaded once at start; this class is its only writer.
    private var dismissedUntil: Instant? = null

    /** Start watching playback, the settings and the clock. Call once. */
    fun start() {
        scope.launch {
            dismissedUntil = readDismissal()
            launch {
                timer.userCancellations.collect { source -> if (source == SleepTimerSource.Bedtime) dismissTonight() }
            }
            val inputs = combine(flow = phase, flow2 = timer.currentBookId, flow3 = settings, transform = ::Inputs)
            inputs.collectLatest { (enginePhase, book, bedtime) ->
                val playing = isPlaying(enginePhase)
                val freshPlay = isFreshPlay(enginePhase, book)
                if (enginePhase != EnginePhase.BUFFERING) lastSettledPhase = enginePhase
                if (enginePhase == EnginePhase.PLAYING) lastPlayedBook = book
                evaluate(bedtime, playing = playing, freshPlay = freshPlay)
                while (playing && bedtime.enabled) {
                    delay(untilNextCheck(bedtime.window, clock.now(), zone()))
                    evaluate(bedtime, playing = true, freshPlay = false)
                }
            }
        }
    }

    // Audio is advancing, or briefly stalled mid-listen.
    private fun isPlaying(phase: EnginePhase): Boolean =
        phase == EnginePhase.PLAYING || (phase == EnginePhase.BUFFERING && lastSettledPhase == EnginePhase.PLAYING)

    private fun isFreshPlay(
        phase: EnginePhase,
        book: String?,
    ): Boolean = phase == EnginePhase.PLAYING && (lastSettledPhase != EnginePhase.PLAYING || book != lastPlayedBook)

    private fun evaluate(
        bedtime: BedtimeSettings,
        playing: Boolean,
        freshPlay: Boolean,
    ) {
        val now = clock.now()
        val windowStart = if (bedtime.enabled) bedtime.window.startOfCurrent(now, zone()) else null
        val inWindow = windowStart != null
        val bedtimeBegan = playing && inWindow && evaluated && windowStart != lastWindowStart
        evaluated = true
        if (windowStart != null || !bedtime.enabled) lastWindowStart = windowStart
        val shouldStart =
            inWindow &&
                (freshPlay || bedtimeBegan) &&
                timer.state.value == SleepTimerState.Inactive &&
                dismissedUntil.let { it == null || it <= now }
        if (!shouldStart) return
        logger.info { "Bedtime: starting a ${bedtime.length} sleep timer" }
        timer.setTimer(bedtime.length, SleepTimerSource.Bedtime)
    }

    private suspend fun dismissTonight() {
        val window = settings.value.window
        val now = clock.now()
        if (!window.contains(now, zone())) return
        val until = window.nextEndAfter(now, zone())
        logger.info { "Bedtime: not tonight, off until $until" }
        dismissedUntil = until
        try {
            dismissals.dismissUntil(until)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Could not store the bedtime dismissal; it holds until the app restarts" }
        }
    }

    private suspend fun readDismissal(): Instant? =
        try {
            dismissals.dismissedUntil()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Could not read the bedtime dismissal; treating bedtime as not dismissed" }
            null
        }

    private data class Inputs(
        val enginePhase: EnginePhase,
        val book: String?,
        val bedtime: BedtimeSettings,
    )

    /** The re-check cadence. */
    internal companion object {
        private val SHORTEST_RECHECK = 1.seconds
        private val LONGEST_RECHECK = 60.seconds

        /**
         * How long to wait before the next re-check at [now]: until [window] next begins, but at least a second (so
         * a clock that disagrees with the scheduler can never spin the loop) and at most a minute (so an
         * unannounced clock or zone change is caught soon).
         */
        fun untilNextCheck(
            window: BedtimeWindow,
            now: Instant,
            zone: TimeZone,
        ): Duration = (window.nextStartAfter(now, zone) - now).coerceIn(SHORTEST_RECHECK, LONGEST_RECHECK)
    }
}
