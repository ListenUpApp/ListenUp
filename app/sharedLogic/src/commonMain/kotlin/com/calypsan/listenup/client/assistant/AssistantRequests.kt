package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.PLAYBACK_SPEED_MAX
import com.calypsan.listenup.client.playback.PLAYBACK_SPEED_MIN
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.chapterWindowAt
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ShelfId

/**
 * The rules an assistant's request meets before ListenUp acts on it, one set for every platform's assistant surface
 * (Android's assistant functions, iOS's App Intents), so each refuses exactly what the app's own controls would.
 *
 * A value out of range is refused, never clamped, so an assistant never reports a change that did not happen. Each
 * rule answers the value to act on, or why it can't: a [ValidationError] for a request the app can't take as asked,
 * or a [PlaybackError] for a player that can't take it right now. Every message is written for the person listening.
 */
object AssistantRequests {
    /** How many books in progress are answered when no limit is given. */
    const val DEFAULT_CONTINUE_LIMIT: Int = 5

    /** The most books in progress one request answers with. */
    const val MAX_CONTINUE_LIMIT: Int = 20

    /**
     * A sleep timer of [minutes] (from [SleepTimerChoices.CUSTOM_MIN_MINUTES] to
     * [SleepTimerChoices.CUSTOM_MAX_MINUTES], as the app's custom timer takes) or to the end of the chapter
     * ([untilEndOfChapter]): exactly one of the two, for the [loaded] book. The end of the chapter is refused on a book with no
     * [chapters], as the app's sleep sheet does not offer it there: a chapterless book's one chapter is the whole
     * book, and the timer, which fires when playback crosses into the next chapter, would never fire.
     */
    fun sleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean?,
        loaded: PlayerSessionState.Loaded?,
        chapters: List<Chapter>,
    ): AppResult<SleepTimerMode> {
        val endOfChapter = untilEndOfChapter == true
        val mode =
            when {
                minutes != null && endOfChapter -> {
                    return invalid("Choose minutes or the end of the chapter, not both.", field = "minutes")
                }

                endOfChapter -> {
                    SleepTimerMode.EndOfChapter
                }

                minutes == null -> {
                    return invalid("Choose how many minutes, or the end of the chapter.", field = "minutes")
                }

                minutes !in SleepTimerChoices.CUSTOM_MIN_MINUTES..SleepTimerChoices.CUSTOM_MAX_MINUTES -> {
                    return invalid(
                        "The minutes must be from ${SleepTimerChoices.CUSTOM_MIN_MINUTES} to " +
                            "${SleepTimerChoices.CUSTOM_MAX_MINUTES}.",
                        field = "minutes",
                    )
                }

                else -> {
                    SleepTimerMode.Duration(minutes)
                }
            }
        if (loaded == null) return AppResult.Failure(PlaybackError.NothingLoaded())
        if (mode is SleepTimerMode.EndOfChapter && chapters.isEmpty()) {
            return AppResult
                .Failure(PlaybackError.NoChapters(debugInfo = "end of chapter, bookId=${loaded.bookId.value}"))
        }
        return AppResult.Success(mode)
    }

    /**
     * [speed] for the [loaded] book, from [PLAYBACK_SPEED_MIN] to [PLAYBACK_SPEED_MAX] inclusive, as the app's speed
     * control takes; anything else, a value that is not a number or infinite among it, is refused. Only a book the
     * player holds has a speed to change: one restored and not played since the app opened, still preparing, or let go
     * by the player after sitting idle is refused, as the player would ignore it.
     */
    fun playbackSpeed(
        speed: Float,
        loaded: PlayerSessionState.Loaded?,
    ): AppResult<ValidatedSpeed> {
        // NaN fails every comparison, so the range check refuses it along with the infinities.
        if (speed !in PLAYBACK_SPEED_MIN..PLAYBACK_SPEED_MAX) {
            return AppResult.Failure(speedOutOfRange(PLAYBACK_SPEED_MIN, PLAYBACK_SPEED_MAX))
        }
        if (loaded == null) return AppResult.Failure(PlaybackError.NothingLoaded())
        if (!loaded.isEngineBound) {
            return AppResult.Failure(PlaybackError.NotStarted(debugInfo = "speed, bookId=${loaded.bookId.value}"))
        }
        return AppResult.Success(ValidatedSpeed(bookId = loaded.bookId, speed = speed))
    }

    /**
     * The chapter the app shows as [chapterNumber] in the [loaded] book's [chapters]. Numbers start again at each book
     * of several in one, so it is the one in the book around [positionMs], the playhead. A finished book is refused:
     * moving its playhead plays it again from there, as the app's Listen again does, and an assistant asked to move it
     * was not asked to start it.
     */
    fun chapter(
        chapterNumber: Int,
        loaded: PlayerSessionState.Loaded?,
        chapters: List<Chapter>,
        positionMs: Long,
    ): AppResult<ValidatedChapter> {
        if (loaded == null) return AppResult.Failure(PlaybackError.NothingLoaded())
        if (loaded.phase is PlayerPhase.Finished) {
            return AppResult
                .Failure(PlaybackError.BookFinished(debugInfo = "go to chapter, bookId=${loaded.bookId.value}"))
        }
        val numbers = ChapterNumbers.of(chapters)
        val here = chapterWindowAt(positionMs, chapters, totalDurationMs = null).index
        val count = numbers.countAt(here)
        if (count == 0) {
            return AppResult
                .Failure(PlaybackError.NoChapters(debugInfo = "go to chapter, bookId=${loaded.bookId.value}"))
        }
        val index =
            numbers.indexOf(chapterNumber, index = here)
                ?: return invalid("The chapter number must be from 1 to $count.", field = "chapterNumber")
        return AppResult.Success(
            ValidatedChapter(
                bookId = loaded.bookId,
                number = chapterNumber,
                chapter = chapters[index],
                chapterCount = count,
            ),
        )
    }

    /** How many books in progress to answer: [limit] from 1 to [MAX_CONTINUE_LIMIT], or [DEFAULT_CONTINUE_LIMIT]. */
    fun continueListeningLimit(limit: Int?): AppResult<Int> {
        val count = limit ?: DEFAULT_CONTINUE_LIMIT
        if (count !in 1..MAX_CONTINUE_LIMIT) {
            return invalid("The limit must be from 1 to $MAX_CONTINUE_LIMIT.", field = "limit")
        }
        return AppResult.Success(count)
    }

    /** The words to search for, trimmed; blank is refused. */
    fun searchQuery(query: String): AppResult<String> {
        val words = query.trim()
        if (words.isEmpty()) return invalid("A search needs some words to look for.", field = "query")
        return AppResult.Success(words)
    }

    /** The audiobook [id] names; blank is refused. */
    fun bookId(id: String): AppResult<BookId> {
        if (id.isBlank()) return invalid("An audiobook ID is needed.", field = "bookId")
        return AppResult.Success(BookId(id))
    }

    /** The shelf [id] names; blank is refused. */
    fun shelfId(id: String): AppResult<ShelfId> {
        if (id.isBlank()) return invalid("A shelf ID is needed.", field = "shelfId")
        return AppResult.Success(ShelfId(id))
    }

    private fun invalid(
        message: String,
        field: String,
    ): AppResult.Failure = AppResult.Failure(ValidationError(message = message, field = field))
}

/** A speed [AssistantRequests.playbackSpeed] accepted: [speed] for [bookId], the book the player holds. */
data class ValidatedSpeed(
    /** The book the player holds, whose speed changes. */
    val bookId: BookId,
    /** The speed to play at, where 1.0 is normal. */
    val speed: Float,
)

/** A chapter [AssistantRequests.chapter] accepted: the [chapter] shown as [number] of [bookId]'s [chapterCount]. */
data class ValidatedChapter(
    /** The loaded book. */
    val bookId: BookId,
    /** The number the app shows for the chapter, as a person says it. */
    val number: Int,
    /** The chapter itself. */
    val chapter: Chapter,
    /** How many chapters are numbered in that book, or in the one the playhead is in when there are several. */
    val chapterCount: Int,
)

/**
 * The refusal of a speed outside [min] to [max], with each bound written as every surface writes a speed
 * ([PlaybackPresets.speedNumber]): a decimal point always, so a browser, which prints the float 3.0 as "3", says "3.0".
 */
internal fun speedOutOfRange(
    min: Float,
    max: Float,
): ValidationError =
    ValidationError(
        message = "The speed must be from ${PlaybackPresets.speedNumber(min)} to ${PlaybackPresets.speedNumber(max)}.",
        field = "speed",
    )
