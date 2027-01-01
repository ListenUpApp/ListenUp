package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/**
 * What [PlayerSession] reads out for the loaded book: the engine's values while it holds the book, else Room's,
 * the saved position's and the pending start's. Every flow is `Eagerly` shared, so a command can read `.value`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PlayerReadout(
    engine: PlayerEngine,
    stage: StateFlow<SessionStage?>,
    val pendingStart: StateFlow<PlaybackStart>,
    bookRepository: BookRepository,
    downloadRepository: DownloadRepository,
    private val positionRepository: PlaybackPositionRepository,
    playbackPreferences: PlaybackPreferences,
    parts: PlayingParts,
    scope: CoroutineScope,
) {
    /** Forward skip, in seconds. */
    val skipForwardSec: StateFlow<Int> =
        playbackPreferences
            .observeDefaultSkipForwardSec()
            .stateIn(scope, SharingStarted.Eagerly, PlaybackPreferences.DEFAULT_SKIP_FORWARD_SEC)

    /** Back skip, in seconds. */
    val skipBackwardSec: StateFlow<Int> =
        playbackPreferences
            .observeDefaultSkipBackwardSec()
            .stateIn(scope, SharingStarted.Eagerly, PlaybackPreferences.DEFAULT_SKIP_BACKWARD_SEC)

    val stageBookId: Flow<BookId?> = stage.map { it?.bookId }.distinctUntilChanged()

    val engineBound: StateFlow<Boolean> =
        combine(stage, engine.loadedBookId) { s, held -> s is SessionStage.Engine && held == s.bookId }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** The stage's book's saved position once it has been read, and null until then: no row is an answer too. */
    private val savedRead: StateFlow<SavedRead?> =
        stageBookId
            .flatMapLatest { id ->
                id?.let { bookId ->
                    positionRepository
                        .observe(bookId)
                        .map<PlaybackPosition?, SavedRead?> { SavedRead(it) }
                        .resubscribeOnFailure("readout.savedPosition")
                        .onStart { emit(null) }
                } ?: flowOf(null)
            }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The stage's book's Room position row: this device's saves and whatever sync applied from other devices. */
    val savedPosition: StateFlow<PlaybackPosition?> =
        savedRead.map { it?.position }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The part the stage's book is played as, or null for the book itself. */
    private val part: Flow<PlayingPart?> =
        combine(stageBookId, parts.loaded) { id, part -> part?.takeIf { it.bookId == id } }.distinctUntilChanged()

    /**
     * Where the stage's book was left, or, played as a part, where it was left in that part: its beginning when it has
     * no saved position, and null until that has been read.
     */
    private val savedStartMs: StateFlow<Long?> =
        combine(savedRead, part) { read, part ->
            read?.let { [saved] -> part?.startsFrom(saved) ?: saved?.positionMs ?: 0L }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    val roomChapters: StateFlow<List<Chapter>> =
        stageBookId
            .flatMapLatest { id ->
                id?.let { bookId ->
                    bookRepository
                        .observeChapters(bookId.value)
                        .resubscribeOnFailure("readout.roomChapters")
                        .onStart { emit([]) }
                } ?: flowOf([])
            }.stateIn(scope, SharingStarted.Eagerly, [])

    val roomDurationMs: StateFlow<Long> =
        stageBookId
            .flatMapLatest { id ->
                id?.let { bookId ->
                    bookRepository
                        .observeBookDurationMs(bookId.value)
                        .map { duration -> duration ?: 0L }
                        .resubscribeOnFailure("readout.roomDurationMs")
                        .onStart { emit(0L) }
                } ?: flowOf(0L)
            }.stateIn(scope, SharingStarted.Eagerly, 0L)

    /**
     * Where a not-prepared book shows it will start, or null for the saved position. Moves are shown
     * from this device's saved position; Play replays them from the reconciled one, which may be another device's.
     */
    val pendingStartMs: StateFlow<Long?> =
        combine(
            flow = pendingStart,
            flow2 = savedStartMs,
            flow3 = roomChapters,
            flow4 = roomDurationMs,
            flow5 = part,
        ) { start, savedMs, chapters, duration, part ->
            when (start) {
                PlaybackStart.Resume, PlaybackStart.GoOn, PlaybackStart.Part -> {
                    null
                }

                is PlaybackStart.At -> {
                    start.positionMs
                }

                is PlaybackStart.Moved -> {
                    landingMs(
                        fromMs = savedMs ?: 0L,
                        moves = start.moves,
                        chapters = chapters,
                        durationMs = duration,
                        part = part,
                    )
                }
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /** [positionMs], or null while the engine doesn't hold the book and its saved position has yet to be read. */
    val knownPositionMs: Flow<Long?> =
        combine(
            flow = engineBound,
            flow2 = engine.positionMs,
            flow3 = pendingStartMs,
            flow4 = savedStartMs,
        ) { bound, enginePosition, pending, savedMs ->
            pending ?: if (bound) enginePosition else savedMs
        }

    /**
     * Book-relative playhead: the engine's while it holds the book, else the pending start or the saved position.
     * Ticks. A pending start wins over the engine too: an engine-bound book has one only when a seek was made while
     * a failure stopped the engine (see `PlayerSession.seekTo`), or briefly while a prepare's queued seek lands.
     */
    val positionMs: StateFlow<Long> =
        knownPositionMs.map { it ?: 0L }.stateIn(scope, SharingStarted.Eagerly, 0L)

    /**
     * The engine's playhead, attributed to a book only from a position it reports after it took that book: an engine
     * names its next book before it moves its position (PlaybackManager sets the id, then the start), so a position
     * from before the switch is never paired with the new id. Null until such a position arrives.
     */
    private val enginePlayhead: StateFlow<BookPlayhead?> =
        merge(
            engine.loadedBookId.map { EngineReport.Book(it) },
            engine.positionMs.map { EngineReport.Position(it) },
        ).scan(EngineHeld(bookId = null, positionMs = null)) { held, report ->
            when (report) {
                is EngineReport.Book -> EngineHeld(bookId = report.bookId, positionMs = null)
                is EngineReport.Position -> held.copy(positionMs = report.positionMs)
            }
        }.map { held -> held.bookId?.let { id -> held.positionMs?.let { BookPlayhead(id, it) } } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** [enginePlayhead] while the engine holds the session's book; null otherwise (the saved position stands). */
    val playhead: StateFlow<BookPlayhead?> =
        combine(stage, enginePlayhead) { s, live ->
            live?.takeIf { s is SessionStage.Engine && it.bookId == s.bookId }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * How the part that is loaded stands, by the engine's [playhead]. It still stands so when the engine lets go of the
     * book, as Android's does when it has been silent for a while, until the part is loaded or picked again.
     */
    val partStanding: StateFlow<PartStanding> =
        combine(flow = part, flow2 = playhead, flow3 = engine.phase, flow4 = stage) { part, live, phase, stage ->
            { before: PartStood ->
                val standing =
                    when {
                        part == null -> PartStanding.None
                        live != null && (part.isAtEnd(live.positionMs) || phase == EnginePhase.ENDED) -> PartStanding.Over
                        live == null && part == before.part && stage !is SessionStage.Preparing -> before.standing
                        else -> PartStanding.UnderWay
                    }
                PartStood(part, standing)
            }
        }.scan(PartStood(part = null, standing = PartStanding.None)) { before, stands -> stands(before) }
            .map { it.standing }
            .stateIn(scope, SharingStarted.Eagerly, PartStanding.None)

    /** The loaded book's chapters: the engine's prepared list, or Room's before a prepare. */
    val chapters: StateFlow<List<Chapter>> =
        combine(engineBound, engine.chapters, roomChapters) { bound, prepared, room -> if (bound) prepared else room }
            .stateIn(scope, SharingStarted.Eagerly, [])

    /** The loaded book's duration, in ms. */
    val durationMs: StateFlow<Long> =
        combine(
            engineBound,
            engine.durationMs,
            roomDurationMs,
        ) { bound, prepared, room -> if (bound) prepared else room }
            .stateIn(scope, SharingStarted.Eagerly, 0L)

    /** The current chapter, from the one derivation ([chapterInfoAt]) whichever side holds the book. */
    val currentChapter: StateFlow<ChapterInfo?> =
        combine(
            flow = engineBound,
            flow2 = engine.currentChapter,
            flow3 = positionMs,
            flow4 = roomChapters.map { it to ChapterNumbers.of(it) },
            flow5 = roomDurationMs,
        ) { bound, engineChapter, position, [room, numbers], duration ->
            if (bound) {
                engineChapter
            } else {
                chapterInfoAt(
                    positionMs = position,
                    chapters = room,
                    numbers = numbers,
                    totalDurationMs = duration,
                )
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The rate: the engine's, else this book's saved rate, else the default. */
    val speed: StateFlow<Float> =
        combine(
            flow = engineBound,
            flow2 = engine.speed,
            flow3 = savedRead,
            flow4 = playbackPreferences.observeDefaultPlaybackSpeed().resubscribeOnFailure("readout.defaultSpeed"),
        ) { bound, engineSpeed, read, default ->
            if (bound) engineSpeed else read?.position?.playbackSpeed ?: default
        }.stateIn(scope, SharingStarted.Eagerly, PlaybackPreferences.DEFAULT_PLAYBACK_SPEED)

    /** The boost in dB: the engine's, else this book's saved boost, else the default. */
    val boostDb: StateFlow<Float> =
        combine(
            flow = engineBound,
            flow2 = engine.boostDb,
            flow3 = savedRead,
            flow4 = playbackPreferences.observeDefaultVolumeBoostDb().resubscribeOnFailure("readout.defaultBoostDb"),
        ) { bound, engineBoost, read, default ->
            if (bound) engineBoost else read?.position?.volumeBoostDb ?: default
        }.stateIn(scope, SharingStarted.Eagerly, PlaybackPreferences.DEFAULT_VOLUME_BOOST_DB)

    /** The finish and start instants on [bookId]'s position row (the finished state's "6 Sep – 10 Oct"). */
    fun finishDates(bookId: BookId): Flow<FinishDates> =
        positionRepository
            .observe(bookId)
            .map { FinishDates(finishedAtMs = it?.finishedAtMs, startedAtMs = it?.startedAtMs) }
            .distinctUntilChanged()

    /**
     * The loaded book's standing in the local mirror, keyed on the book too: one revoked book straight after
     * another must still tear the second down.
     */
    val liveness: Flow<Pair<BookId?, Liveness>> =
        stageBookId
            .flatMapLatest { id ->
                val verdicts =
                    if (id == null) {
                        flowOf(Liveness.Live)
                    } else {
                        combine(
                            flow = bookRepository.observeBookExists(id.value),
                            flow2 = bookRepository.observeIsBookLive(id.value),
                            flow3 = downloadRepository.observeBookStatus(id),
                            flow4 = positionRepository.observe(id),
                        ) { exists, live, download, position ->
                            livenessOf(
                                rowExists = exists,
                                isLive = live,
                                isDownloaded = download is BookDownloadStatus.Completed,
                                positionMs = position?.positionMs ?: 0L,
                                isFinished = position?.isFinished == true,
                            )
                        }.resubscribeOnFailure("readout.liveness")
                    }
                verdicts.map { verdict -> id to verdict }
            }.distinctUntilChanged()
}

/** What reading a book's saved position answered: the [position], or null when it has none. */
private data class SavedRead(
    val position: PlaybackPosition?,
)

/** One report from the engine, in the order it made them. */
private sealed interface EngineReport {
    /** The engine now holds [bookId] (null: nothing). */
    data class Book(
        val bookId: BookId?,
    ) : EngineReport

    /** The engine's playhead moved to [positionMs]. */
    data class Position(
        val positionMs: Long,
    ) : EngineReport
}

/** The book the engine holds and the first position it reported for it, if it has yet. */
private data class EngineHeld(
    val bookId: BookId?,
    val positionMs: Long?,
)

/** How [part] stood when something last changed. */
private data class PartStood(
    val part: PlayingPart?,
    val standing: PartStanding,
)

/** Where this part starts with its book left at [saved]: there, when that was in this part, else at its beginning. */
private fun PlayingPart.startsFrom(saved: PlaybackPosition?): Long =
    saved?.takeIf { it.readingOrderEntryId == entryId.value }?.let { goingOnFrom(it.positionMs) } ?: startMs
