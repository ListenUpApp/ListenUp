package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.features.nowplaying.PartActions
import com.calypsan.listenup.client.presentation.readingorder.PartStarterEvent
import com.calypsan.listenup.client.features.nowplaying.NO_COVER
import com.calypsan.listenup.client.features.nowplaying.chapteredState
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartEndedNext
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayerContributor
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId

private const val MINUTE_MS = 60_000L
private const val STORY_FIRST = 8
private const val STORY_LAST = 13
internal const val LONG_STORY = "A True Account of the Ferryman of Harrow Steps, and of the Bell That Rang Beneath the Water"

/** Its 24 chapters are half an hour each. The ninth to the fourteenth are the story. */
private val names =
    [
        "Low Water", "The Causeway", "A Lamp for Annis", "What the Gulls Took", "The Tide Table", "Spring Tide",
        "Mud", "The Long Way Home", "The Bell-Founder", "Slack Water", "The Far Bank", "Nine Strokes",
        "The Second Ferry", "What the Bell Said", "Salt", "Two Keys", "The Stair", "A Hired Boat", "Marram",
        "The Lock", "Ebb", "The Heron", "Harrow Steps", "Low Water Again",
    ]
private const val CHAPTER_MS = 30 * MINUTE_MS

/** One story of a collection, as an order plays it. */
internal fun story(
    name: String = "The Ferryman's Bell",
    last: Int = STORY_LAST,
) = PlayingPart(
    entryId = ReadingOrderEntryId("bell"),
    bookId = BookId("low-water"),
    name = name,
    startMs = STORY_FIRST * CHAPTER_MS,
    endMs = (last + 1) * CHAPTER_MS,
    bookDurationMs = names.size * CHAPTER_MS,
)

/** The collection in the player, in chapter [current] counted from zero: the eleventh unless told otherwise. */
internal fun collection(
    current: Int = 10,
    title: String = "Low Water and Other Stories",
    phase: PlayerPhase = PlayerPhase.Playing,
    primary: PrimaryControl = PrimaryControl.Pause,
): PlayerUiState.Loaded {
    val base = chapteredState(phase = phase, primary = primary)
    return base.copy(
        book =
            base.book.copy(
                id = "low-water",
                title = title,
                authors = [PlayerContributor("fenwick", "Odile Fenwick", 3)],
                series = [],
                durationMs = names.size * CHAPTER_MS,
            ),
        chapter =
            base.chapter.copy(
                index = current,
                number = current + 1,
                total = names.size,
                title = names[current],
                startMs = current * CHAPTER_MS,
                durationMs = CHAPTER_MS,
            ),
        chapters =
            names.mapIndexed { index, name ->
                PlayerChapterRow(
                    index = index,
                    number = index + 1,
                    title = name,
                    startMs = index * CHAPTER_MS,
                    durationMs = CHAPTER_MS,
                    isCurrent = index == current,
                )
            },
        canSkipToNextChapter = current < names.lastIndex,
    )
}

/** Twelve minutes into the chapter, with 18 to go. */
internal fun PlayerUiState.Loaded.twelveMinutesIn() =
    PlayerProgress(
        chapterPositionMs = 12 * MINUTE_MS,
        chapterDurationMs = chapter.durationMs,
        bookPositionMs = chapter.startMs + 12 * MINUTE_MS,
        bookDurationMs = book.durationMs,
    )

/** Where the story has ended. */
internal fun endedCollection() =
    collection(current = STORY_LAST, phase = PlayerPhase.Finished, primary = PrimaryControl.ListenAgain)

internal fun nextStory(
    partName: String? = "The Heron's Alibi",
    title: String = "Low Water and Other Stories",
) = PartEndedNext(
    orderName = "Saltmarsh, in story order",
    number = 4,
    total = 7,
    bookId = "next",
    bookTitle = title,
    partEntryId = partName?.let { ReadingOrderEntryId("alibi") },
    partName = partName,
    durationMs = 72 * MINUTE_MS,
    coverPath = NO_COVER,
    coverHash = null,
)

internal fun storyEnded(
    next: PartEndedNext? = nextStory(),
    completedOrder: String? = null,
    book: PartEndedBook = PartEndedBook.KeepPlaying,
    isTimerUp: Boolean = false,
    name: String = "The Ferryman's Bell",
) = PartEnded(part = story(name), next = next, completedOrder = completedOrder, book = book, isTimerUp = isTimerUp)

/** Playing the story [entryId] would lose their place, twelve minutes into chapter 31. */
internal fun lostPlace(
    entryId: String,
    name: String = "The Ferryman's Bell",
) = PartStarterEvent.WouldLosePlace(
    entryId = entryId,
    name = name,
    lost =
        HistoryPlace(
            bookId = "next",
            chapterNumber = 31,
            chapterTitle = "The Lamp Room",
            inChapterMs = 760_000,
            bookMs = 37_000_000,
        ),
)

/** A player whose every button does nothing. */
internal val noTvActions =
    TvPlayerActions(
        playPause = {},
        skipBack = {},
        skipForward = {},
        seekTo = {},
        previousChapter = {},
        nextChapter = {},
        chapter = {},
        returnToPlaceLeft = {},
        part =
            PartActions(
                goToChapter = {},
                returnToIt = {},
                playNext = {},
                keepPlayingTheBook = {},
                listenAgain = {},
                markBookFinished = {},
                undoMarkBookFinished = {},
            ),
        speed = {},
        stepSpeed = {},
        sleep = SleepActions(set = {}, extend = {}, cancel = {}),
        open = {},
        closePanel = {},
        book = {},
        retry = {},
        card = {},
        rate = {},
        close = {},
        home = {},
    )
