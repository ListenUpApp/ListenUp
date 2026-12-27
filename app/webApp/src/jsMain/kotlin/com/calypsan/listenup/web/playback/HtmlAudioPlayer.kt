package com.calypsan.listenup.web.playback

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.MediaFailure
import com.calypsan.listenup.client.playback.AudioPlayer
import com.calypsan.listenup.client.playback.AudioSegment
import com.calypsan.listenup.client.playback.PLAYBACK_DROP_GRACE
import com.calypsan.listenup.client.playback.PlaybackState
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.domain.FinishedPolicy
import com.calypsan.listenup.web.dom.WebAudioContext
import com.calypsan.listenup.web.dom.browserAudioContext
import kotlinx.browser.document
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.w3c.dom.HTMLAudioElement
import org.w3c.dom.MediaError
import kotlin.js.Promise

/** Where a book-relative position lands: which segment, and how far into it. */
internal data class SegmentSeek(
    val index: Int,
    val offsetInSegmentMs: Long,
)

/** What a segment should be played from, and by which mechanism. */
internal sealed interface SegmentSource {
    /** An HLS playlist — needs hls.js, or Safari's native support. */
    data class Hls(
        val url: String,
    ) : SegmentSource

    /** Plain bytes the element can take on `src` directly. */
    data class Direct(
        val url: String,
    ) : SegmentSource
}

/**
 * Book-relative → segment coordinates, clamped at both ends.
 *
 * Clamping rather than throwing is deliberate: a seek past the end arrives routinely from a
 * scrubber released at the last pixel, and an exception on the play path is the worst possible
 * answer to "the listener dragged slightly too far".
 */
internal fun resolveSegment(
    segments: List<AudioSegment>,
    bookPositionMs: Long,
): SegmentSeek {
    if (segments.isEmpty()) return SegmentSeek(index = 0, offsetInSegmentMs = 0)
    if (bookPositionMs <= 0) return SegmentSeek(index = 0, offsetInSegmentMs = 0)
    val last = segments.lastIndex
    segments.forEachIndexed { index, segment ->
        val end = segment.offsetMs + segment.durationMs
        if (bookPositionMs < end) {
            return SegmentSeek(index = index, offsetInSegmentMs = bookPositionMs - segment.offsetMs)
        }
    }
    return SegmentSeek(index = last, offsetInSegmentMs = segments[last].durationMs)
}

/**
 * HLS wins whenever the server sent one, with no platform branching: its presence means the
 * server was told this device needs a transcode, so preferring it is always right. The direct
 * url stays the fallback if the HLS attach fails.
 *
 * [AudioSegment.localPath] is deliberately not considered. On web it is always null — the
 * browser's `DownloadFileManager` throws on purpose, because offline audio in a browser is
 * undesigned — so a local-path branch here would be dead code pretending to be a feature.
 */
internal fun sourceFor(segment: AudioSegment): SegmentSource =
    segment.hlsUrl?.let { SegmentSource.Hls(it) } ?: SegmentSource.Direct(segment.url)

/**
 * The typed failure for a rejected `play()`, or null when the rejection is benign.
 *
 * `AbortError` is the ordinary consequence of re-pointing the element while a play is pending —
 * exactly what a segment advance does — so surfacing it would paint an error over correct
 * playback. `NotAllowedError` is the browser wanting a gesture. Every other rejection means the
 * audio did not start, and silence the listener cannot explain is the failure this player exists
 * to prevent.
 */
internal fun playRefusal(errorName: String): AppError? =
    when (errorName) {
        "AbortError" -> null
        "NotAllowedError" -> PlaybackError.AutoplayBlocked()
        else -> PlaybackError.CouldNotStart(debugInfo = "play() refused: $errorName")
    }

/**
 * A fatal hls.js failure, typed by its type; hls.js's own words go to `debugInfo`. A request the
 * server failed is typed by what the server said ([MediaFailure]): one it refused for good is not a
 * dropped connection, and must not be offered a Retry that can only fail the same way.
 */
internal fun hlsFailure(fatal: HlsFatalError): AppError {
    val debugInfo = "${fatal.type}: ${fatal.details}"
    val status = fatal.status
    if (fatal.type == "networkError" && status != null && status >= HTTP_SERVER_ERROR) {
        val failure = MediaFailure.of(status, fatal.body)
        if (failure is MediaFailure.Terminal) return failure.error
    }
    return when (fatal.type) {
        "networkError" -> PlaybackError.ConnectionLost(debugInfo = debugInfo)
        "mediaError" -> PlaybackError.UnsupportedFormat(debugInfo = debugInfo)
        else -> PlaybackError.CouldNotStart(debugInfo = debugInfo)
    }
}

private const val HTTP_SERVER_ERROR = 500

/** Buffered audio shorter than this is not worth playing out before reporting a failure. */
private const val PLAY_OUT_MIN_SECONDS = 0.25

/** The element's `MediaError` [code] (null when it gave none), typed (spec §4.6). */
internal fun mediaElementFailure(
    code: Short?,
    debugInfo: String,
): AppError =
    when (code) {
        MediaError.MEDIA_ERR_NETWORK -> {
            PlaybackError.ConnectionLost(debugInfo = debugInfo)
        }

        MediaError.MEDIA_ERR_DECODE, MediaError.MEDIA_ERR_SRC_NOT_SUPPORTED -> {
            PlaybackError.UnsupportedFormat(debugInfo = debugInfo)
        }

        else -> {
            PlaybackError.CouldNotStart(debugInfo = debugInfo)
        }
    }

/** hls.js never arrived: the network dropped it, or a server upgrade replaced the file this open tab asks for. */
private fun hlsLibraryNotLoaded(): AppError =
    PlaybackError.ConnectionLost(debugInfo = "hls.js could not be downloaded.")

private const val MS_PER_SECOND = 1000.0

/**
 * The browser's [AudioPlayer]: one `HTMLAudioElement`, re-pointed at each segment in turn, with
 * hls.js standing in wherever the element cannot decode the file itself.
 *
 * Wherever the element can answer for itself, it does: `playing`, `pause`, `waiting`, `ended`,
 * `canplay` and `error` drive [state], so the player reports what the browser actually did rather
 * than what it was asked to do. The calls in — [load] and [attach] — only ever publish
 * `Buffering`, an admission of not-knowing-yet that one of those events then resolves. Every such
 * optimistic write needs an event that will correct it; one without is how a book ends up
 * spinning forever.
 *
 * The one stall nothing in the browser corrects in time is a network that silently drops every packet, so a
 * [PlaybackStallWatch] on [stallScope] fails a listen that stalls with no progress at the shared drop grace.
 *
 * [element] is a parameter only so a spec can pause it from outside, the way the browser does when headphones
 * are unplugged. It is never added to the document: audio needs no layout box, and an element in the tree
 * invites CSS — and the next person's `querySelector` — to reach it. [fetchHlsLibrary] and [openAudioContext] are
 * parameters for the same reason: a spec cannot make this browser lose a download or suspend its audio.
 *
 * [playingPart] is the part of the book the audio is played as, asked for whenever it matters, or null for the book
 * itself. The player stops at the end of it.
 */
internal class HtmlAudioPlayer(
    stallScope: CoroutineScope = MainScope(),
    private val element: HTMLAudioElement = document.createElement("audio") as HTMLAudioElement,
    private val fetchHlsLibrary: suspend () -> HlsLibrary? = ::loadHlsLibrary,
    openAudioContext: () -> WebAudioContext? = ::browserAudioContext,
    private val playingPart: () -> PlayingPart? = { null },
) : AudioPlayer {
    override val state: StateFlow<PlaybackState>
        field = MutableStateFlow<PlaybackState>(PlaybackState.Idle)

    override val positionMs: StateFlow<Long>
        field = MutableStateFlow(0L)

    override val durationMs: StateFlow<Long>
        field = MutableStateFlow(0L)

    private var segments: List<AudioSegment> = []
    private var currentIndex: Int = 0
    private var hlsHandle: HlsHandle? = null

    /**
     * hls.js, fetched by [load] the first time a book needs it — never at startup. Held here so a
     * segment advance, which fires from a media event with nothing to suspend on, can attach
     * synchronously once the one fetch has landed.
     */
    private var hlsLibrary: HlsLibrary? = null
    private var speed: Float = 1.0f

    /**
     * Every volume multiplier this player applies, loudness gain and sleep fade alike.
     *
     * One owner rather than two, because the two would otherwise fight over the same
     * `element.volume`: a fade that wrote it directly would wipe out the boost, and a boost that
     * wrote it directly would cancel a fade mid-descent. See [WebGainStage].
     */
    private val gainStage = WebGainStage(element, openAudioContext)

    /** The current segment is one a part ended in: see [isPastAPartsFile]. */
    private var hasPartEndedHere: Boolean = false

    /**
     * Where inside the current segment playback is meant to be, re-asserted once the element has
     * metadata. [seekWithinSegment] is the only thing that sets it to a position; only
     * [applyPendingOffset] clears it, once it has been applied.
     */
    private var pendingOffsetMs: Long? = null

    /**
     * Whether the listener has asked for audio — re-asserted every time the element becomes ready.
     *
     * Set by [play], where the audio is already loaded and normally starts in the same call, and by
     * [primeForPlayback], whose request outlives the call by the RPC round-trip that supplies the segments.
     *
     * An unprimed [load] clears it: priming is a one-shot ([primedForNextLoad]) that the next load consumes, so a
     * book only starts by itself when the listener asked for that book. Also cleared by [pause], [forgetContent]
     * (so [releasePlayer], [primeForPlayback] and a `load(emptyList())` clear it too), [onPlayRejected] when it does
     * not return early, [onPaused] when the browser paused the element itself, and [onSegmentEnded] at the end of
     * the last segment.
     */
    private var resumeOnReady: Boolean = false

    /** [primeForPlayback] was called and no [load] has spent it yet: the next load keeps [resumeOnReady]. */
    private var primedForNextLoad: Boolean = false

    /**
     * Set by [releasePlayer] to stop late events reporting errors about a book nobody is listening
     * to any more, and cleared by [load]. Release is a return to the resting state, not a terminal
     * one — see [releasePlayer].
     */
    private var released: Boolean = false

    /**
     * Audio has played since the listener last asked for it, and they have not paused since: a stall now interrupts
     * a listen, which is the only stall [stallWatch] judges. A start or a fresh load is not one.
     */
    private var listening: Boolean = false

    /** The element's playhead when progress was last noted, in seconds. */
    private var lastProgressTime: Double = 0.0

    /**
     * True once a failure has torn the current source down. hls.js detaches on destroy, which resets
     * the element: its next `timeupdate` reads 0, and a `currentTime` written now positions nothing.
     * Until the next [attach], the last real position stands and a seek is not this engine's to
     * publish — the shared session records it as where a Retry starts (#1743).
     */
    private var detached: Boolean = false

    /**
     * A fatal failure hls.js reported while audio it had already fetched was still to play. hls.js
     * prefetches, so a segment it cannot get fails tens of seconds before the listener reaches it;
     * the buffered audio before it plays out, and the failure is reported when the element runs dry.
     */
    private var pendingFailure: AppError? = null

    private val stallWatch = PlaybackStallWatch(stallScope) { onNoProgress() }

    private val partEnd =
        PartEndTimer(
            scope = stallScope,
            untilTheEnd = ::untilThePartEnds,
            onEnd = { playingPart()?.let(::stopAtTheEndOf) },
        )

    init {
        element.preload = "auto"
        element.addEventListener("loadedmetadata", { applyPendingOffset() })
        element.addEventListener("canplay", { onReady() })
        element.addEventListener("timeupdate", {
            // First, so that no place past the end of a part is ever published.
            partEnd.set()
            publishPosition()
            notePlayheadProgress()
        })
        // Bytes arriving for a directly played file; hls.js reports its fragments through [attachHls].
        element.addEventListener("progress", { stallWatch.progressed() })
        // A seek while paused produces no `timeupdate`, so without this the reported position
        // would be the one that was *asked* for rather than the one the element actually took.
        element.addEventListener("seeked", { publishPosition() })
        element.addEventListener("playing", { onPlaying() })
        element.addEventListener("waiting", { onWaiting() })
        element.addEventListener("pause", { onPaused() })
        element.addEventListener("ended", { onSegmentEnded() })
        element.addEventListener("error", { reportElementError() })
    }

    override suspend fun load(segments: List<AudioSegment>) {
        released = false
        endListen()
        if (segments.isEmpty()) {
            // Forget the previous book as well as refusing this one: leaving its segments in place
            // would let a later play() or seekTo() operate on content the caller has replaced.
            forgetContent()
            state.value = PlaybackState.Error(PlaybackError.CouldNotStart(debugInfo = "no audio segments"))
            return
        }
        // Fetched before anything is re-pointed, and only for a book that has an HLS segment at all:
        // a directly-playable book never downloads hls.js.
        if (hlsLibrary == null && segments.any { sourceFor(it) is SegmentSource.Hls }) hlsLibrary = fetchHlsLibrary()
        this.segments = segments
        durationMs.value = segments.sumOf { it.durationMs }
        positionMs.value = 0
        // Only a load the listener primed for may start by itself; priming is spent either way, so the load after
        // it, and a play() left over from an earlier book, cannot start this one.
        if (!primedForNextLoad) resumeOnReady = false
        primedForNextLoad = false
        attach(index = 0, offsetInSegmentMs = 0)
    }

    /**
     * Spend the user's activation now, before the prepare that will supply the audio.
     *
     * A browser grants permission to make noise at the moment of a tap, not for the rest of the
     * session. Starting a book from cold is an RPC round-trip first, and a `play()` issued after
     * it resolves is several suspension points from the tap that caused it — which Chrome's
     * *sticky* activation forgives and iOS Safari's *transient* activation does not. So the
     * element is played here, empty, purely to consume the activation while it is still live; the
     * intent recorded in [resumeOnReady] is what turns into real audio once [load] and the
     * element's own `loadedmetadata` bring the book within reach (see [applyPendingOffset]).
     *
     * Whatever was loaded is dropped first. The listener asked for a *different* book, and letting
     * the previous one blurt out a moment of audio before being replaced would be a worse answer
     * than stopping it immediately.
     *
     * [PlaybackState.Buffering] is published rather than left stale for the same reason [attach]
     * publishes it: the honest report between "you asked" and "it is playing" is that the book is
     * on its way. A prepare that does not complete withdraws the intent via [pause] — see
     * `HtmlAudioStartGate`, which the shared `PlayerSession` drives; the session is also what turns
     * the failure into something the listener can read.
     */
    internal fun primeForPlayback() {
        released = false
        forgetContent()
        resumeOnReady = true
        primedForNextLoad = true
        state.value = PlaybackState.Buffering
        startPlayback()
    }

    override fun play() {
        if (segments.isEmpty()) return
        // Playing a finished book restarts it, which is what a bare media element does for a
        // single file — the spec seeks to the start when the position is already the end. Without
        // this, a multi-segment book would restart at its LAST segment, because `currentIndex` is
        // still parked there.
        val hasEnded = state.value == PlaybackState.Ended
        // A part starts over from its own end, which is seldom the end of the audio.
        val startsOverAtMs = playingPart()?.startsOverAt(positionMs.value, hasEnded) ?: 0L.takeIf { hasEnded }
        startsOverAtMs?.let(::seekTo)
        if (isPastAPartsFile()) {
            onSegmentEnded()
            if (state.value == PlaybackState.Ended) return
        }
        resumeOnReady = true
        startPlayback()
    }

    override fun pause() {
        resumeOnReady = false
        endListen()
        element.pause()
    }

    override fun seekTo(positionMs: Long) {
        // Nothing is loaded behind a failure: publishing the target would move the bar over silence.
        if (segments.isEmpty() || detached) return
        val seek = resolveSegment(segments, positionMs)
        this.positionMs.value = segments[seek.index].offsetMs + seek.offsetInSegmentMs
        // Seeking out of a finished book un-finishes it. Leaving `Ended` standing would show a
        // transport bar reading "finished" with the scrubber back at the beginning.
        if (state.value == PlaybackState.Ended) state.value = PlaybackState.Paused
        if (seek.index != currentIndex) {
            attach(index = seek.index, offsetInSegmentMs = seek.offsetInSegmentMs)
        } else {
            seekWithinSegment(seek.offsetInSegmentMs)
        }
    }

    override fun setSpeed(speed: Float) {
        this.speed = speed
        element.playbackRate = speed.toDouble()
        partEnd.set()
    }

    /**
     * Turn the book down to [volume] — the sleep timer's fade, 0.0 silent to 1.0 untouched.
     *
     * Not part of [AudioPlayer] — Desktop's `FfmpegAudioPlayer` exposes no volume control at all,
     * so adding it there would be a no-op forced onto every other platform. A browser can really
     * do this, so [WebPlaybackController] reaches this narrow method directly instead of
     * pretending the shared interface can do the job.
     *
     * Routed through [WebGainStage] rather than written to `element.volume` here, because a boost
     * may already be applying its own multiplier — and the two writing the same property in turn
     * is how a fade cancels a boost, or a boost cancels a fade halfway down. The stage also owns
     * the coercion: the element's `volume` setter throws `IndexSizeError` outside [0, 1], and a
     * fade computing a value a hair past either end must not crash playback over a rounding error.
     */
    internal fun setVolume(volume: Float) {
        gainStage.applyFade(volume)
    }

    /**
     * Apply [db] of loudness gain — the book's normalization plus the listener's boost, already
     * combined by `VolumeGain.effectiveGainDb` upstream.
     *
     * Not part of [AudioPlayer] for the same reason [setVolume] is not: Desktop's
     * `FfmpegAudioPlayer` has no gain stage, so the shared interface would carry a method one
     * implementation could only ignore. Android reaches the same number through Media3's
     * `GainAudioProcessor` and iOS through its audio engine; this is web's equivalent.
     *
     * Suspends because amplification may have to attach a Web Audio graph, and attaching it
     * safely means awaiting the context — see [WebGainStage].
     */
    internal suspend fun setGainDb(db: Float) {
        gainStage.applyGainDb(db)
    }

    /** Whether a boost was asked for and this browser would not give it. See [WebGainStage]. */
    internal val boostUnavailable: StateFlow<Boolean>
        get() = gainStage.unavailable

    /**
     * The multiplier this player is applying, gain and fade combined. 1.0 is untouched.
     *
     * The read that proves a boost travelled the whole way from a gesture to the audio path.
     * Reading `PlaybackManager.effectiveGainDb` instead would only prove the manager recomputed
     * a number — which it does whether or not anything is listening.
     */
    internal val appliedGain: Float
        get() = gainStage.appliedGain

    /** Whether the Web Audio graph is in the path. See [WebGainStage] for when it is not. */
    internal val boostAttached: Boolean
        get() = gainStage.isAttached

    /**
     * Reads back the element's own volume — the read half of the [setVolume] seam, for tests.
     *
     * ⛔ Not the multiplier in force. Once [WebGainStage] has attached, every multiplier moves to
     * the gain node and this reads a constant 1.0; `WebGainStage.appliedGain` is the value that
     * answers "how loud is this".
     */
    internal val volume: Double
        get() = element.volume

    /**
     * Whether the underlying element is actually stopped.
     *
     * Separate from [state] on purpose: [state] is this player's *report*, and the failure worth
     * asserting against — a session that tore itself down while the audio kept going — is exactly
     * the one where the report and the element disagree. Only the element can answer that.
     */
    internal val isPaused: Boolean
        get() = element.paused

    /**
     * Whether hls.js is driving the current segment, rather than the browser's own HLS decoder.
     *
     * [HlsHandle.usesHlsJs] answers this for one attachment; this is the same answer for the
     * attachment *this player* actually made. Worth reaching for, because the two can only be
     * proved together: a regression to a `canPlayType`-first branch inside [attachHls] would leave
     * a Chromium book attached natively — which it cannot decode — and every position, duration and
     * state assertion would still be reporting on an element that is silently doing nothing.
     */
    internal val usesHlsJs: Boolean
        get() = hlsHandle?.usesHlsJs == true

    /**
     * Bytes of audio the element has decoded since the current source was attached.
     *
     * The only observation that distinguishes playback from the appearance of it: `currentTime`
     * advances on a media element producing silence, so a spec that watches the clock alone goes
     * green over a book nobody could hear. `webkitAudioDecodedByteCount` is non-standard and
     * Chromium-only; a browser without it reports 0 here, which makes a "decoding happened"
     * assertion fail rather than pass vacuously.
     */
    internal val decodedAudioBytes: Long
        get() {
            val counter = element.asDynamic().webkitAudioDecodedByteCount
            return if (jsTypeOf(counter) == "number") counter.unsafeCast<Double>().toLong() else 0L
        }

    /**
     * Return to the resting state: nothing loaded, nothing playing, every published value zeroed.
     *
     * Not terminal — [load] revives the instance — so a DI graph is free to hold one of these as a
     * singleton and release it at the end of each listening session.
     */
    override fun releasePlayer() {
        released = true
        forgetContent()
        state.value = PlaybackState.Idle
    }

    /** Detach whatever is loaded and zero everything that described it. Leaves [state] to the caller. */
    private fun forgetContent() {
        resumeOnReady = false
        primedForNextLoad = false
        endListen()
        pendingOffsetMs = null
        pendingFailure = null
        releaseHls()
        detached = false
        element.pause()
        // `src = ""` would resolve against the document URL and fire a spurious error; removing the
        // attribute and re-loading is the spec's own "forget the current media" path.
        //
        // `load()` is also what makes the caller's next state assignment stick. The media element
        // load algorithm empties the element's queued event tasks, so the `pause` dispatched a line
        // above is discarded instead of arriving later and flipping the state back to `Paused`.
        // Dropping this call would silently reintroduce that race — `released` does not cover it,
        // because `onPaused` never consults it.
        element.removeAttribute("src")
        element.load()
        segments = []
        currentIndex = 0
        speed = 1.0f
        element.playbackRate = 1.0
        // Same reason the rate goes back to 1: a new book must not inherit the last one's boost in
        // the window before its own `effectiveGainDb` arrives.
        gainStage.reset()
        positionMs.value = 0L
        durationMs.value = 0L
        partEnd.set()
    }

    /** Point the element at [index], to be positioned at [offsetInSegmentMs] once it is ready. */
    private fun attach(
        index: Int,
        offsetInSegmentMs: Long,
    ) {
        releaseHls()
        detached = false
        pendingFailure = null
        currentIndex = index
        hasPartEndedHere = false
        state.value = PlaybackState.Buffering
        // A segment change or a seek into another file mid-listen stalls the listen like any other wait.
        watchStall()
        when (val source = sourceFor(segments[index])) {
            is SegmentSource.Direct -> {
                element.src = source.url
            }

            is SegmentSource.Hls -> {
                val attachment =
                    attachHls(
                        library = hlsLibrary,
                        element = element,
                        url = source.url,
                        onFatalError = ::reportHlsError,
                        onFragmentLoaded = stallWatch::progressed,
                    )
                when (attachment) {
                    is HlsAttachment.Attached -> {
                        hlsHandle = attachment.handle
                    }

                    HlsAttachment.LibraryNotLoaded -> {
                        state.value = PlaybackState.Error(hlsLibraryNotLoaded())
                        return
                    }

                    HlsAttachment.Unsupported -> {
                        state.value =
                            PlaybackState.Error(PlaybackError.UnsupportedFormat(debugInfo = "no MSE and no native HLS"))
                        return
                    }
                }
            }
        }
        element.playbackRate = speed.toDouble()
        seekWithinSegment(offsetInSegmentMs)
    }

    /**
     * The one path by which a within-segment position reaches the element.
     *
     * It both writes the position and records it. The write lands even before metadata arrives —
     * the HTML spec routes a `currentTime` set at `HAVE_NOTHING` into the element's *default
     * playback start position*, and Chromium honours it — but that is the spec for a plain `src`
     * load, and the HLS path hands start-position control to hls.js instead. Recording the intent
     * costs one field and makes [applyPendingOffset] re-assert it once the element is ready, so
     * neither path has to be trusted on its own.
     *
     * Recording it on *every* seek, not just on attach, is the load-bearing part: a same-segment
     * seek that left the recorded offset stale would be silently undone the moment
     * `loadedmetadata` fired. That is the shape of a resume — `load()` then `seekTo()` — for every
     * single-file `.m4b`, which is to say for most audiobooks.
     */
    private fun seekWithinSegment(offsetInSegmentMs: Long) {
        pendingOffsetMs = offsetInSegmentMs
        element.currentTime = offsetInSegmentMs / MS_PER_SECOND
    }

    /**
     * `element.play()` is typed `Unit` by the Kotlin DOM bindings, but the method really returns a
     * Promise — and that Promise rejects when an autoplay policy refuses the request. Left alone it
     * becomes an unhandled rejection in the console and nothing else, so the listener gets a
     * spinner that never resolves instead of a reason. iOS Safari refuses far more readily than
     * Chrome, and [applyPendingOffset] calls this from a media event, well outside any tap.
     */
    private fun startPlayback() {
        gainStage.playbackStarted()
        val started = element.play().unsafeCast<Promise<Unit>?>() ?: return
        val _ = started.catch { reason -> onPlayRejected(reason) }
    }

    private fun onPlayRejected(reason: Throwable) {
        if (released) return
        // The element gets the first and better word. Per the HTML spec, play() rejects with
        // NotSupportedError only when `element.error` is already MEDIA_ERR_SRC_NOT_SUPPORTED, so
        // this handler would otherwise overwrite a specific diagnosis ("could not decode the
        // audio") with a generic restatement of it — and mark a permanently broken source
        // retryable, which PlaybackManagerImpl turns into a Retry button that can only loop.
        if (state.value is PlaybackState.Error) return
        val name = reason.asDynamic().name as? String ?: ""
        val refusal = playRefusal(name) ?: return
        resumeOnReady = false
        state.value = PlaybackState.Error(refusal)
    }

    private fun releaseHls() {
        hlsHandle?.destroy()
        hlsHandle = null
    }

    private fun applyPendingOffset() {
        pendingOffsetMs?.let { offset ->
            pendingOffsetMs = null
            element.currentTime = offset / MS_PER_SECOND
        }
        if (resumeOnReady) startPlayback()
    }

    /**
     * Becoming playable carries no state-bearing event of its own — an element that was never
     * playing is not sent a `pause` — so a book that was loaded and not played would sit on the
     * `Buffering` that [attach] published, forever.
     */
    private fun onReady() {
        if (!resumeOnReady && state.value == PlaybackState.Buffering) {
            state.value = PlaybackState.Paused
        }
    }

    private fun publishPosition() {
        if (detached) return
        val segment = segments.getOrNull(currentIndex) ?: return
        positionMs.value = playingPart()?.let { placeIn(it, segment) }
            ?: (segment.offsetMs + (element.currentTime * MS_PER_SECOND).toLong())
    }

    /**
     * Where the element is in [part]. At the end that has to be the end exactly: a hair short of it, or a file a moment
     * shorter than the book says it is, would read as a part that still has something to play.
     */
    private fun placeIn(
        part: PlayingPart,
        segment: AudioSegment,
    ): Long {
        val isFilePlayed = element.currentTime >= element.duration
        return if (isFilePlayed && part.isAtEnd(segment.offsetMs + segment.durationMs)) {
            part.stopMs
        } else {
            segment.offsetMs + (element.currentTime * MS_PER_SECOND).roundToLong()
        }
    }

    private fun onWaiting() {
        // The buffered audio before a failed segment has run out: now is when it fails.
        pendingFailure?.let { return fail(it) }
        // A buffer draining after a fatal hls.js error must not be dressed up as ordinary
        // buffering: that swaps a real diagnosis for a spinner nothing will ever clear.
        if (state.value !is PlaybackState.Error) {
            state.value = PlaybackState.Buffering
            watchStall()
        }
    }

    private fun onPlaying() {
        stallWatch.stop()
        listening = true
        state.value = PlaybackState.Playing
        partEnd.set()
    }

    /** How long the audio plays until the part it is played as ends, or null when it is silent or the book itself. */
    private fun untilThePartEnds(): Duration? {
        // Asked last: a player that is let go of outlives whatever knows the part.
        val segment = segments.getOrNull(currentIndex) ?: return null
        if (state.value != PlaybackState.Playing) return null
        val part = playingPart() ?: return null
        val placeMs = segment.offsetMs + element.currentTime * MS_PER_SECOND
        return ((part.stopMs - placeMs) / speed).milliseconds
    }

    /** The silence comes first, and the player rests at the end of [part], where Play finds it. */
    private fun stopAtTheEndOf(part: PlayingPart) {
        pause()
        seekTo(part.stopMs)
        hasPartEndedHere = true
        state.value = PlaybackState.Paused
    }

    /**
     * Whether the book itself is to go on from a part that ended with its file, with nothing of that file left. An
     * element that stands at its end starts its file over when it is played, so the next file has to be put in first.
     */
    private fun isPastAPartsFile(): Boolean =
        hasPartEndedHere && element.currentTime >= element.duration && playingPart() == null

    /** Start judging this stall, if it interrupts a listen the listener still wants. */
    private fun watchStall() {
        if (listening && resumeOnReady) {
            lastProgressTime = element.currentTime
            stallWatch.stalled()
        }
    }

    /** The playhead moving is progress; a `timeupdate` that repeats the same time is not. */
    private fun notePlayheadProgress() {
        val now = element.currentTime
        if (now != lastProgressTime) {
            lastProgressTime = now
            stallWatch.progressed()
        }
    }

    private fun endListen() {
        listening = false
        stallWatch.stop()
    }

    /**
     * A whole drop grace stalled with nothing arriving: the connection is dead, though the browser has not said so.
     * Report it as the dropped connection it is, the failure Android's engine reports for the same network, and stop
     * hls.js's retry loop (recovery is a fresh prepare, as after any fatal hls.js error).
     */
    private fun onNoProgress() {
        if (released || state.value != PlaybackState.Buffering) return
        fail(
            pendingFailure
                ?: PlaybackError.ConnectionLost(
                    debugInfo = "No audio arrived for $PLAYBACK_DROP_GRACE while buffering.",
                ),
        )
    }

    /**
     * Stop for good on [failure]: tear the source down and report it — or, a second from the end, finish the book.
     *
     * The position is published once more before the teardown and then held ([detached]): the reset element's next
     * `timeupdate` would otherwise report 0, and a Retry would start from the saved place instead of this one.
     *
     * A failure inside the book's last second ([FinishedPolicy.failureEndsBook]) has played everything audible — a
     * transcoded book's last segment can be a fraction of a second, and an error card there strands the listener a
     * breath from the end (#1742). It reports [PlaybackState.Ended], as a book that played through does.
     */
    private fun fail(failure: AppError) {
        pendingFailure = null
        resumeOnReady = false
        endListen()
        publishPosition()
        detached = true
        // Fatal means hls.js has stopped; its buffers, timers and retry loop have not. Nothing else
        // will destroy this instance — a fatal error is neither a segment change nor a teardown —
        // so without this it runs until the tab closes. Destroying it makes hls.js detach the media,
        // which strips `src` and reloads the element, so a later play() on this attachment waits on
        // a promise that never settles: recovery is a fresh prepare, never a re-fire of this one.
        releaseHls()
        element.pause()
        state.value =
            if (FinishedPolicy.failureEndsBook(positionMs.value, durationMs.value)) {
                PlaybackState.Ended
            } else {
                PlaybackState.Error(failure)
            }
    }

    /**
     * A `pause` the element is still honouring withdraws [resumeOnReady], whoever caused it.
     *
     * Usually [pause] did, and has already withdrawn it. When the browser did — Chrome on Android and Safari on iOS
     * pause the element when the output device goes away, as when headphones are pulled out — nothing else would,
     * and the next file the element is pointed at (a chapter jump or a seek into another file) would start the book
     * through the speaker. iOS's coordinator keeps a lost route paused the same way (`PauseCause.routeLost`); web
     * has no interruption-end resume, so every pause the browser makes is that kind.
     *
     * [HTMLAudioElement.paused] is read rather than the event trusted: the `pause` from [pause] is dispatched after
     * a [play] issued in the same breath, and by then the element is playing again.
     */
    private fun onPaused() {
        // The element fires `pause` on its way to `ended` too; `ended` owns that transition. A pause
        // after a failure is the teardown's own, and the failure owns the state it left.
        if (!element.ended && !detached && state.value !is PlaybackState.Error) {
            if (element.paused) resumeOnReady = false
            endListen()
            state.value = PlaybackState.Paused
        }
    }

    private fun onSegmentEnded() {
        val endedAtMs = segments.getOrNull(currentIndex)?.let { it.offsetMs + it.durationMs }
        val part = endedAtMs?.let { playingPart() }
        // The next file would start before a part that ends with this one could be stopped.
        if (part != null && part.isAtEnd(endedAtMs)) return stopAtTheEndOf(part)
        val next = currentIndex + 1
        if (next > segments.lastIndex) {
            resumeOnReady = false
            endListen()
            state.value = PlaybackState.Ended
            return
        }
        attach(index = next, offsetInSegmentMs = 0)
    }

    private fun reportHlsError(fatal: HlsFatalError) {
        if (released) return
        val failure = hlsFailure(fatal)
        // Audio already fetched still plays; the failure is reported when it runs out (see [pendingFailure]).
        if (hasBufferedAhead()) {
            pendingFailure = failure
            return
        }
        fail(failure)
    }

    /** Whether the element holds more than [PLAY_OUT_MIN_SECONDS] of audio past its playhead. */
    private fun hasBufferedAhead(): Boolean {
        val now = element.currentTime
        val buffered = element.buffered
        return (0 until buffered.length).any { range ->
            buffered.start(range) <= now && buffered.end(range) - now > PLAY_OUT_MIN_SECONDS
        }
    }

    private fun reportElementError() {
        // After a failure the element is reset on purpose; anything it reports now is about that.
        if (released || detached) return
        endListen()
        val error = element.error
        state.value =
            PlaybackState.Error(
                // A browser may claim HLS it cannot play, as Chromium long did: without hls.js it takes the
                // playlist, then calls it an unknown format. The missing download is the failure, and can be retried.
                if (hlsHandle != null && hlsLibrary == null) {
                    hlsLibraryNotLoaded()
                } else {
                    // Only a network stall is typed retryable; a codec the browser cannot decode will fail
                    // identically every time. describe() only ever feeds debugInfo.
                    mediaElementFailure(error?.code, describe(error))
                },
            )
    }

    private fun describe(error: MediaError?): String =
        when (error?.code) {
            null -> "The browser stopped playback without saying why."
            MediaError.MEDIA_ERR_ABORTED -> "Loading was aborted."
            MediaError.MEDIA_ERR_NETWORK -> "The connection dropped while loading audio."
            MediaError.MEDIA_ERR_DECODE -> "This browser could not decode the audio."
            MediaError.MEDIA_ERR_SRC_NOT_SUPPORTED -> "This browser does not support this audio format."
            else -> "The browser reported media error ${error.code}."
        }
}
