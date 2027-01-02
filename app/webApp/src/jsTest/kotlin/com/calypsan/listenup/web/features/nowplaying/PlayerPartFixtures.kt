package com.calypsan.listenup.web.features.nowplaying

import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartEndedNext
import com.calypsan.listenup.client.presentation.player.PartListened
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Instant

/** Builds [PartActions] with no-op defaults for specs. */
@Suppress("LongParameterList")
internal fun partActions(
    onReturnToPart: () -> Unit = {},
    onPlayNext: () -> Unit = {},
    onKeepPlayingTheBook: () -> Unit = {},
    onListenAgain: () -> Unit = {},
    onMarkBookFinished: () -> Unit = {},
    onUndoMarkBookFinished: () -> Unit = {},
): PartActions =
    PartActions(
        onReturnToPart = onReturnToPart,
        onPlayNext = onPlayNext,
        onKeepPlayingTheBook = onKeepPlayingTheBook,
        onListenAgain = onListenAgain,
        onMarkBookFinished = onMarkBookFinished,
        onUndoMarkBookFinished = onUndoMarkBookFinished,
    )

/** A [PartPlayback] whose [state] never changes; the whole book plays unless a spec says otherwise. */
internal fun fixedPartPlayback(
    state: PlayingPartUiState = PlayingPartUiState.WholeBook,
    onLeaveEnding: () -> Unit = {},
    actions: PartActions = partActions(),
    jumps: Flow<UndoableJump> = emptyFlow(),
): PartPlayback =
    PartPlayback(
        state = MutableStateFlow(state),
        jumps = jumps,
        onPlayFrom = { _, _ -> },
        onGoToChapter = {},
        actions = actions,
        onLeaveEnding = onLeaveEnding,
        close = {},
    )

/** "Winter Tales", twelve chapters of ten minutes, of which a reading order plays 4 to 6 as "The Ferry". */
internal object WinterTales {
    const val TITLE = "Winter Tales"
    const val FERRY = "The Ferry"
    const val BOOK_ID = "winter"
    const val CHAPTER_MS = 600_000L

    private val chapters =
        (0 until 12).map { index ->
            PlayerChapterRow(
                index = index,
                number = index + 1,
                title = "Night ${index + 1}",
                startMs = index * CHAPTER_MS,
                durationMs = CHAPTER_MS,
                isCurrent = false,
            )
        }

    /** The book, at the chapter with this place in its list. */
    fun book(
        chapterIndex: Int = 4,
        phase: PlayerPhase = PlayerPhase.Playing,
        id: String = BOOK_ID,
    ): PlayerUiState.Loaded =
        loadedPlayerState(
            title = TITLE,
            bookId = id,
            phase = phase,
            durationMs = 12 * CHAPTER_MS,
            chapters = chapters,
            currentChapterIndex = chapterIndex,
        )

    fun part(name: String = FERRY): PlayingPart =
        PlayingPart(
            entryId = ReadingOrderEntryId("ferry"),
            bookId = BookId(BOOK_ID),
            name = name,
            startMs = 3 * CHAPTER_MS,
            endMs = 6 * CHAPTER_MS,
            bookDurationMs = 12 * CHAPTER_MS,
        )

    /** What the player shows [minutes] into the part. */
    fun progress(minutes: Int = 15): PlayerProgress {
        val positionMs = 3 * CHAPTER_MS + minutes * MINUTE_MS
        return PlayerProgress(
            // The part's last moment is its last chapter's, not the first of the next.
            chapterPositionMs = (positionMs - 1) % CHAPTER_MS + 1,
            chapterDurationMs = CHAPTER_MS,
            bookPositionMs = positionMs,
            bookDurationMs = 12 * CHAPTER_MS,
        )
    }

    /** "Lucky Tom", of the same book, fifth of seven. */
    fun next(partName: String? = "Lucky Tom"): PartEndedNext =
        PartEndedNext(
            orderName = "Winter, in order",
            number = 5,
            total = 7,
            bookId = BOOK_ID,
            bookTitle = TITLE,
            partEntryId = partName?.let { ReadingOrderEntryId("tom") },
            partName = partName,
            durationMs = CHAPTER_MS,
            coverPath = null,
            coverHash = null,
        )

    @Suppress("LongParameterList") // one knob per thing a spec varies
    fun ended(
        part: PlayingPart = part(),
        next: PartEndedNext? = next(),
        completedOrder: String? = null,
        book: PartEndedBook = PartEndedBook.KeepPlaying,
        isTimerUp: Boolean = false,
        listened: PartListened? = PartListened(DEC_14, DEC_14 + CHAPTER_MS),
    ): PartEnded = PartEnded(part, next, completedOrder, book, isTimerUp, listened)

    /** Noon UTC on 8 and on 14 December 2026. */
    val DEC_8: Long = Instant.parse("2026-12-08T12:00:00Z").toEpochMilliseconds()
    val DEC_14: Long = Instant.parse("2026-12-14T12:00:00Z").toEpochMilliseconds()

    private const val MINUTE_MS = 60_000L
}
