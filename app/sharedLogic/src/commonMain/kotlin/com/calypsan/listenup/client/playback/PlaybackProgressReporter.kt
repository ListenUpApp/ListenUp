package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.time.Clock

private val logger = KotlinLogging.logger {}

/**
 * The single playback-session signal seam for the platforms whose playback core lives
 * in commonMain — iOS (via the native `PlayerCoordinator` → `KotlinProgressReporting`
 * adapter) and Desktop/macOS (via [PlaybackManagerImpl]). It fans every session signal
 * out to BOTH concerns that care about it:
 *
 *  1. **Position persistence** — delegated to [ProgressTracker] (never lose the user's place).
 *  2. **Listening-event recording** — delegated to [ListeningEventRecorder], the canonical
 *     span recorder that stamps events with the account user id and enqueues a server
 *     sync op.
 *
 * **Why this exists.** Before this seam, only Android drove [ListeningEventRecorder] (from
 * its Media3 `PlaybackService`); iOS and Desktop drove only [ProgressTracker], so their
 * listening history never reached the server. Routing both through one reporter fixes that
 * without duplicating the trigger→recorder mapping across platforms.
 *
 * **Android opts out.** Android's `PlaybackService` already drives [ListeningEventRecorder]
 * directly to integrate with Media3's player lifecycle. Android therefore binds this reporter
 * with a `null` [recorder] so the same playback signals — which Android *also* routes through
 * [PlaybackManagerImpl] via `MediaControllerHolder` — do not record a second time.
 *
 * **Trigger set.** Mirrors what Android records today: open on play/resume, advance on each
 * heartbeat tick, finalize on pause, on book finish and on a stop without a pause
 * ([onPlaybackStopped]), and **split the span on a seek** (see [onSeek]) so a jumped-over range is
 * never counted as listened content. Speed-change does not split the span — the span keeps its
 * opening speed, which is metadata only; stats derive listening time from wall-clock and content
 * from positions, both accurate regardless.
 *
 * **One listen, one start.** The reporter keeps the span's phase ([SpanPhase]) itself, so a
 * player that reports playing again without having paused — the web player does after every
 * stall and at every file change of a multi-file book — continues the listen instead of starting
 * it over: [onPlaybackStarted] while the same book's span is open does nothing.
 *
 * **Also the in-session pause→resume auto-rewind seam (#1220).** [notePlaybackPaused] /
 * [notePlaybackResumed] are a SEPARATE pair of methods from the trigger set above — they carry
 * no persistence side effect of their own, so they are safe to call unconditionally from every
 * platform's isPlaying-transition signal, even Android's (which opts OUT of routing
 * [onPlaybackStarted]/[onPlaybackPaused] through this reporter — see [PlaybackManagerImpl]'s
 * `persistTransitionsViaReporter`). [PlaybackManagerImpl.setPlaying] calls them on Android and
 * Desktop. **iOS does not currently call them** — iOS's native `PlayerCoordinator` drives this
 * reporter directly but only for the persisted trigger set; wiring `notePlaybackPaused` /
 * `notePlaybackResumed` into its own play/pause transitions (plus registering
 * [onAutoRewindSeek] and calling [resetAutoRewindWindow] at prepare/book-switch time) is
 * outstanding native work, not yet done as of #1220.
 *
 * @property progressTracker Position-persistence collaborator; always driven.
 * @property recorder Listening-event recorder; `null` on Android, non-null on
 *   iOS/Desktop/macOS. When `null`, every recording call is skipped and only [progressTracker]
 *   runs.
 * @property scope Scope on which the recorder's suspend calls are launched, mirroring
 *   [ProgressTracker]'s own fire-and-forget style. Recording failures are non-fatal (the
 *   recorder logs and self-heals via orphan recovery), so they never block playback.
 * @property localPreferences Read for `autoRewindEnabled` — the same user preference that
 *   gates the prepare-time ladder in [PlaybackPreparer].
 * @property nowMillis Injectable wall clock for the pause-window measurement, mirroring the
 *   `nowMillis` seam already used by [PlaybackPreparer] / [ProgressTracker] / [SleepTimerManager].
 */
class PlaybackProgressReporter(
    private val progressTracker: ProgressTracker,
    private val recorder: ListeningEventRecorder?,
    private val scope: CoroutineScope,
    private val localPreferences: LocalPreferences,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /** Whether a listening span is open, and for which book. */
    private val spanPhase = atomic<SpanPhase>(SpanPhase.Closed)

    /**
     * Playback started or resumed: save the position (starting a re-listen when a finished book plays
     * again outside the end credits of [durationMs] — see [ProgressTracker.onPlaybackStarted]) and
     * open a listening span. A no-op while [bookId]'s span is already open: playing again after a
     * stall is the same listen going on (see the class KDoc).
     */
    fun onPlaybackStarted(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        val open = SpanPhase.Open(bookId)
        if (spanPhase.getAndSet(open) == open) return
        progressTracker.onPlaybackStarted(
            bookId = bookId,
            positionMs = positionMs,
            speed = speed,
            durationMs = durationMs,
        )
        record { it.onPlay(bookId.value, positionMs, speed) }
    }

    /**
     * Playback paused or stopped: save the position (or finish the book, when [positionMs] is in the
     * end credits of [durationMs] — see [ProgressTracker.onPlaybackPaused]) and finalize the open span.
     */
    fun onPlaybackPaused(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        spanPhase.value = SpanPhase.Closed
        progressTracker.onPlaybackPaused(
            bookId = bookId,
            positionMs = positionMs,
            speed = speed,
            durationMs = durationMs,
        )
        record { it.onPause(bookId.value, positionMs) }
    }

    /**
     * Playback stopped without pausing — the player failed, or the session was torn down while it
     * was still playing or buffering: when a span is open this is the pause it never got
     * ([onPlaybackPaused]), and otherwise nothing. Without it the open span would absorb the next
     * play of the same book, stretching one listen across the gap.
     */
    fun onPlaybackStopped(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        if (spanPhase.value == SpanPhase.Closed) return
        onPlaybackPaused(bookId = bookId, positionMs = positionMs, speed = speed, durationMs = durationMs)
    }

    /**
     * Periodic heartbeat during playback: save the position and extend the open span. The recorder
     * hears it only while this book's listen is open: its heartbeat means "audio is playing", and
     * opens a span the recorder lost track of. A report that lands after the pause (iOS samples the
     * position as the player stops) is not playing, and must open nothing.
     */
    fun onPositionUpdate(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
    ) {
        progressTracker.onPositionUpdate(bookId, positionMs, speed)
        if (spanPhase.value != SpanPhase.Open(bookId)) return
        record { it.onPeriodicTick(bookId.value, positionMs, speed) }
    }

    /**
     * User seeked within the book: persist the post-seek position and SPLIT the listening span so
     * the jumped-over range is not counted as listened content. Finalizes the pre-seek span at
     * [beforeMs] and opens a fresh one at [afterMs] (see [ListeningEventRecorder.onSeek]). Without
     * this, a seek routed through [onPositionUpdate] would inflate a single span to span the jump,
     * fabricating content coverage that corrupts the books-finished / coverage-derived stats.
     */
    fun onSeek(
        bookId: BookId,
        beforeMs: Long,
        afterMs: Long,
        speed: Float,
        durationMs: Long,
    ) {
        progressTracker.onSeek(bookId = bookId, positionMs = afterMs, speed = speed, durationMs = durationMs)
        record { it.onSeek(positionBeforeSeek = beforeMs, positionAfterSeek = afterMs) }
    }

    /** User changed playback speed for this book. Speed is not span-split (see class KDoc). */
    fun onSpeedChanged(
        bookId: BookId,
        positionMs: Long,
        newSpeed: Float,
    ) {
        progressTracker.onSpeedChanged(bookId, positionMs, newSpeed)
    }

    /** User reset this book's speed to the universal default. Not span-split (see class KDoc). */
    fun onSpeedReset(
        bookId: BookId,
        positionMs: Long,
        defaultSpeed: Float,
    ) {
        progressTracker.onSpeedReset(bookId, positionMs, defaultSpeed)
    }

    /** User picked a per-book boost. Fire-and-forget; the AppResult folds inside the tracker. */
    fun onVolumeBoostChanged(
        bookId: BookId,
        positionMs: Long,
        newBoostDb: Float,
    ) {
        progressTracker.onVolumeBoostChanged(bookId, positionMs, newBoostDb)
    }

    /** User reset this book to the global default boost. */
    fun onBoostReset(
        bookId: BookId,
        positionMs: Long,
        defaultBoostDb: Float,
    ) {
        progressTracker.onBoostReset(bookId, positionMs, defaultBoostDb)
    }

    /** A refined loudness measurement for this book. Never touches hasCustomBoost. */
    fun onMeasuredGain(
        bookId: BookId,
        positionMs: Long,
        gainDb: Float,
    ) {
        progressTracker.onMeasuredGain(bookId, positionMs, gainDb)
    }

    /**
     * Playback reports the end of the book. The tracker decides whether the signal is genuine
     * ([ProgressTracker.onBookFinished]); either way the open span is finalized — at the full
     * [durationMs] when accepted, at the real [positionMs] when the signal was spurious. The
     * recorder's [ListeningEventRecorder.onPause] is the "finalize the current span at this
     * position" operation, and it is needed because iOS does not fire a pause at a natural end —
     * without it the span would be left open and only recovered (lossily) on the next launch.
     *
     * @return whether the book was marked finished
     */
    @IgnorableReturnValue
    fun onBookFinished(
        bookId: BookId,
        positionMs: Long,
        durationMs: Long,
    ): Boolean {
        spanPhase.value = SpanPhase.Closed
        val accepted = progressTracker.onBookFinished(bookId, positionMs, durationMs)
        record { it.onPause(bookId.value, if (accepted) durationMs else positionMs) }
        return accepted
    }

    /**
     * Test-only accessor for the DI-wiring guard tests that resolve this class from the real
     * platform Koin modules and assert the single-recorder invariant (`null` on Android,
     * non-null on iOS/Desktop) — see `androidPlaybackModule` / `desktopPlaybackModule`.
     */
    internal fun recorderForTest(): ListeningEventRecorder? = recorder

    // ── In-session pause→resume auto-rewind (#1220) ──────────────────────────────────────

    /** Wall-clock ms when playback last paused, or `null` when not currently paused (or the
     *  window was cleared by [resetAutoRewindWindow]). */
    private var pausedAtMs: Long? = null

    /**
     * Seeks the active player back by `rewindMs` when [notePlaybackResumed] decides a rewind
     * applies. A TRANSIENT seek, never a persisted position — see [autoRewindMs] KDoc for why.
     * Registered by whichever platform glue owns the real player handle: Android's
     * `PlaybackService` (via the shared `MediaLibrarySession` player), Desktop's
     * [PlaybackManagerImpl.startPlayback] (via its local `AudioPlayer`). `null` until wired;
     * a computed rewind with no actuator registered is silently a no-op.
     */
    var onAutoRewindSeek: ((rewindMs: Long) -> Unit)? = null

    /** The player has the audio that was prepared as [audioId] in place of what it had ([PlayingParts.handOver]). */
    internal fun onAudioGiven(audioId: Long) = progressTracker.parts.handOver(audioId)

    /** The nearest place to [positionMs] that a rewind of [bookId] may go to: inside the part the player has, if any. */
    internal fun withinPart(
        bookId: BookId,
        positionMs: Long,
    ): Long = progressTracker.parts.heldAs(bookId)?.clamp(positionMs) ?: positionMs.coerceAtLeast(0L)

    /**
     * Playback paused: record the moment so [notePlaybackResumed] can measure how long the
     * listener was away. See class KDoc for why this is safe to call unconditionally from every
     * platform's isPlaying-transition signal, independent of the persisted trigger set.
     */
    fun notePlaybackPaused() {
        pausedAtMs = nowMillis()
    }

    /**
     * Playback resumed after an in-session pause: apply the same graduated [autoRewindMs] ladder
     * used at prepare-time, backing playback up via [onAutoRewindSeek]. No-op when auto-rewind is
     * disabled, the break was too short to earn a rung, no pause was recorded (including a window
     * cleared by [resetAutoRewindWindow] — see there for why), or no actuator is registered.
     */
    fun notePlaybackResumed() {
        val pausedAt = pausedAtMs ?: return
        pausedAtMs = null
        if (!localPreferences.autoRewindEnabled.value) return
        val rewindMs = autoRewindMs(nowMillis() - pausedAt)
        if (rewindMs > 0) {
            onAutoRewindSeek?.invoke(rewindMs)
        }
    }

    /**
     * Clears the in-session pause window WITHOUT applying a rewind. Call when a book activates
     * (or playback tears down) — otherwise a pause left open on the PREVIOUS book/session would
     * leak a transition rewind onto the next book's first play, stacking on top of the
     * prepare-time offset [PlaybackPreparer] already applied for that book.
     */
    fun resetAutoRewindWindow() {
        pausedAtMs = null
    }

    /** Playback was torn down: no prepared start is pending any more (see [ProgressTracker.noteStartOffset]). */
    internal fun forgetStartOffsets() = progressTracker.forgetStartOffsets()

    /** Resume position read at prepare time — pure position concern, no recording. */
    suspend fun getResumePosition(bookId: BookId): PlaybackPosition? = progressTracker.getResumePosition(bookId)

    /** Durable position save for lifecycle teardown — pure position concern, no recording. */
    suspend fun savePositionNow(
        bookId: BookId,
        positionMs: Long,
        durationMs: Long,
    ) {
        progressTracker.savePositionNow(bookId, positionMs, durationMs)
    }

    /**
     * Launch a recorder action on [scope] when a [recorder] is bound; skip silently otherwise
     * (Android). Mirrors [ProgressTracker]'s fire-and-forget style so a slow or failing write
     * never blocks the playback signal that triggered it. Started undispatched, so each action reaches the
     * recorder's lock on the caller's thread, in event order: a multi-threaded [scope] could otherwise run a
     * resume ahead of the pause before it.
     */
    private inline fun record(crossinline action: suspend (ListeningEventRecorder) -> Unit) {
        val recorder = recorder ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                action(recorder)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "[PlaybackProgressReporter] Listening-event recording failed (non-fatal)" }
            }
        }
    }
}

/** Whether [PlaybackProgressReporter] has a listening span open, and for which book. */
private sealed interface SpanPhase {
    /** No span open: the next play starts a listen. */
    data object Closed : SpanPhase

    /** A span open for [bookId]: another play of it is the same listen going on. */
    data class Open(
        val bookId: BookId,
    ) : SpanPhase
}
