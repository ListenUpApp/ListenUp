package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.playback.AudioPlayer
import com.calypsan.listenup.client.playback.PlaybackManager
import com.calypsan.listenup.client.playback.PlaybackStart
import com.calypsan.listenup.client.playback.landingMs
import com.calypsan.listenup.client.playback.ChapterInfo
import com.calypsan.listenup.client.playback.PlaybackManager.PrepareResult
import com.calypsan.listenup.client.playback.PlaybackState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Test fake for [PlaybackManager] — implements the interface without inheritance.
 * Tests drive backing flows directly; assertions
 * check recorder lists.
 *
 * Mirrors the [FakeProgressTracker] pattern in spirit (rubric-aligned "fakes for
 * seams"), but lighter — no `super(...)` ceremony since the interface has no
 * superclass.
 *
 * Note: `playbackManager.chapterChange` and `playbackManager.sleepTimerEvent` are NOT
 * on the [PlaybackManager] interface. The VM observes chapter changes via
 * [currentChapter] (drive [currentChapterFlow] directly). Sleep events come from
 * `sleepTimerManager.sleepEvent` — back the SleepTimerManager mock with a SharedFlow
 * in those tests, not here.
 */
class FakePlaybackManager : PlaybackManager {
    // === Backing flows for read-side observers ===

    val currentBookIdFlow = MutableStateFlow<BookId?>(null)
    override val currentBookId: StateFlow<BookId?> = currentBookIdFlow.asStateFlow()

    val currentTimelineFlow = MutableStateFlow<PlaybackTimeline?>(null)
    override val currentTimeline: StateFlow<PlaybackTimeline?> = currentTimelineFlow.asStateFlow()

    val currentChapterFlow = MutableStateFlow<ChapterInfo?>(null)
    override val currentChapter: StateFlow<ChapterInfo?> = currentChapterFlow.asStateFlow()

    val chaptersFlow = MutableStateFlow<List<Chapter>>([])
    override val chapters: StateFlow<List<Chapter>> = chaptersFlow.asStateFlow()

    val currentPositionMsFlow = MutableStateFlow(0L)
    override val currentPositionMs: StateFlow<Long> = currentPositionMsFlow.asStateFlow()

    val totalDurationMsFlow = MutableStateFlow(0L)
    override val totalDurationMs: StateFlow<Long> = totalDurationMsFlow.asStateFlow()

    val playbackSpeedFlow = MutableStateFlow(1.0f)
    override val playbackSpeed: StateFlow<Float> = playbackSpeedFlow.asStateFlow()

    val volumeBoostDbFlow = MutableStateFlow(0f)
    override val volumeBoostDb: StateFlow<Float> = volumeBoostDbFlow.asStateFlow()

    val playingFlow = MutableStateFlow(false)

    override val playing: StateFlow<Boolean> = playingFlow.asStateFlow()

    val bufferingFlow = MutableStateFlow(false)

    override val buffering: StateFlow<Boolean> = bufferingFlow.asStateFlow()

    val playbackStateFlow = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    override val playbackState: StateFlow<PlaybackState> = playbackStateFlow.asStateFlow()

    val playbackErrorFlow = MutableStateFlow<AppError?>(null)
    override val playbackError: StateFlow<AppError?> = playbackErrorFlow.asStateFlow()

    val effectiveGainDbFlow = MutableStateFlow(0f)
    override val effectiveGainDb: StateFlow<Float> = effectiveGainDbFlow.asStateFlow()

    // === Notification callback hook ===

    override var onChapterChanged: ((ChapterInfo) -> Unit)? = null

    // === Stubbed return values & recorder lists for write-side assertions ===

    var stubbedPrepareResult: PrepareResult? = null

    /** When set, [prepareForPlayback] fails with this error instead of consulting [stubbedPrepareResult]. */
    var stubbedPrepareError: AppError? = null

    /**
     * Optional suspension hook invoked by [prepareForPlayback] before it returns. No-op by
     * default, so most tests resolve synchronously once the dispatcher advances. Tests that need
     * to exercise cancellation of an in-flight prepare (e.g. a superseding tap for a different
     * book) set this to something that genuinely suspends — e.g. `{ someDeferred.await() }` —
     * so the coroutine can be cancelled mid-flight instead of completing before the second tap.
     */
    var prepareForPlaybackSuspension: suspend () -> Unit = {}

    val activatedBookIds: MutableList<BookId> = []
    val prepareForPlaybackCalls: MutableList<BookId> = []
    val prepareForPlaybackStarts: MutableList<PlaybackStart> = []
    val startPlaybackCalls: MutableList<StartPlaybackCall> = []
    val reportedErrors: MutableList<AppError> = []
    var clearPlaybackCalls: Int = 0

    /** Test hook: what [clearPlayback] also tears down, as the real manager forgets the tracker's start offsets. */
    var onClearPlayback: () -> Unit = {}
    var clearErrorCalls: Int = 0
    val setPlayingCalls: MutableList<Boolean> = []
    val setBufferingCalls: MutableList<Boolean> = []
    val setPlaybackStateCalls: MutableList<PlaybackState> = []
    val updatedPositions: MutableList<Long> = []

    /** `(from, to)` of every [onSeek]; the seek also lands in [updatedPositions], as the playhead moves with it. */
    val seeks: MutableList<Pair<Long, Long>> = []
    val updatedSpeeds: MutableList<Float> = []
    val speedChanges: MutableList<Float> = []
    val speedResets: MutableList<Float> = []
    val boostChanges: MutableList<Float> = []
    val boostResets: MutableList<Float> = []

    data class StartPlaybackCall(
        val player: AudioPlayer,
        val resumePositionMs: Long,
        val resumeSpeed: Float,
    )

    // === Write-side overrides ===

    override fun activateBook(bookId: BookId) {
        activatedBookIds += bookId
        currentBookIdFlow.value = bookId
    }

    override fun forgetPause() = Unit

    override fun letGoOfPlayer() = Unit

    override suspend fun prepareForPlayback(
        bookId: BookId,
        start: PlaybackStart,
    ): AppResult<PrepareResult> {
        prepareForPlaybackCalls += bookId
        prepareForPlaybackStarts += start
        prepareForPlaybackSuspension()
        stubbedPrepareError?.let { return AppResult.Failure(it) }
        val prepared = stubbedPrepareResult ?: return AppResult.Failure(PlaybackError.CouldNotStart())
        // A picked place replaces the resume position; moves replay from it, as the real preparer does.
        val resumeAt =
            when (start) {
                PlaybackStart.Resume, PlaybackStart.GoOn, PlaybackStart.Part -> {
                    prepared.resumePositionMs
                }

                is PlaybackStart.At -> {
                    start.positionMs
                }

                is PlaybackStart.Moved -> {
                    landingMs(
                        prepared.resumePositionMs,
                        start.moves,
                        chapters.value,
                        Long.MAX_VALUE,
                    )
                }
            }
        return AppResult.Success(prepared.copy(resumePositionMs = resumeAt))
    }

    override suspend fun startPlayback(
        player: AudioPlayer,
        resumePositionMs: Long,
        resumeSpeed: Float,
    ) {
        startPlaybackCalls += StartPlaybackCall(player, resumePositionMs, resumeSpeed)
    }

    override fun onSeek(
        fromPositionMs: Long,
        toPositionMs: Long,
    ) {
        seeks += fromPositionMs to toPositionMs
        updatePosition(toPositionMs)
    }

    override fun onSpeedChanged(speed: Float) {
        speedChanges += speed
        playbackSpeedFlow.value = speed
    }

    override fun onSpeedReset(defaultSpeed: Float) {
        speedResets += defaultSpeed
        playbackSpeedFlow.value = defaultSpeed
    }

    override fun onVolumeBoostChanged(boostDb: Float) {
        boostChanges += boostDb
        volumeBoostDbFlow.value = boostDb
    }

    override fun onBoostReset(defaultBoostDb: Float) {
        boostResets += defaultBoostDb
        volumeBoostDbFlow.value = defaultBoostDb
    }

    // === PlaybackStateProvider overrides ===

    override fun clearPlayback() {
        clearPlaybackCalls += 1
        onClearPlayback()
        currentBookIdFlow.value = null
        playingFlow.value = false
    }

    // === PlaybackStateWriter overrides ===

    override fun setPlaying(playing: Boolean) {
        setPlayingCalls += playing
        playingFlow.value = playing
    }

    override fun setBuffering(buffering: Boolean) {
        setBufferingCalls += buffering
        bufferingFlow.value = buffering
    }

    override fun setPlaybackState(state: PlaybackState) {
        setPlaybackStateCalls += state
        playbackStateFlow.value = state
    }

    override fun updatePosition(positionMs: Long) {
        updatedPositions += positionMs
        currentPositionMsFlow.value = positionMs
    }

    /** Records raw `(index, offset)` calls, then converts via [currentTimelineFlow] like production. */
    val updatedMediaItemPositions: MutableList<Pair<Int, Long>> = []

    override fun updatePositionFromMediaItem(
        mediaItemIndex: Int,
        positionInItemMs: Long,
    ) {
        updatedMediaItemPositions += mediaItemIndex to positionInItemMs
        val bookPositionMs =
            currentTimelineFlow.value?.toBookPosition(mediaItemIndex, positionInItemMs)
                ?: positionInItemMs
        updatePosition(bookPositionMs)
    }

    override fun updateSpeed(speed: Float) {
        updatedSpeeds += speed
        playbackSpeedFlow.value = speed
    }

    override fun reportError(error: AppError) {
        reportedErrors += error
        playbackErrorFlow.value = error
    }

    override fun clearError() {
        clearErrorCalls += 1
        playbackErrorFlow.value = null
    }
}
