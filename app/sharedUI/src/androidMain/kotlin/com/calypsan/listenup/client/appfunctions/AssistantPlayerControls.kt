package com.calypsan.listenup.client.appfunctions

import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionNotSupportedException
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.PLAYBACK_SPEED_MAX
import com.calypsan.listenup.client.playback.PLAYBACK_SPEED_MIN
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode

/** What the assistant's player functions need of the [PlayerSession]: the loaded book, and three commands. */
internal interface AssistantPlayer {
    /** The loaded book, or null when nothing is loaded. */
    val loadedBook: PlayerSessionState.Loaded?

    /** The loaded book's chapters, in order. */
    val chapters: List<Chapter>

    /** Start the sleep timer in [mode]. */
    fun setSleepTimer(mode: SleepTimerMode)

    /** Play the loaded book at [speed]. */
    fun setSpeed(speed: Float)

    /** Move to the start of the chapter at [index], counted from 0. */
    fun seekToChapter(index: Int)
}

/** [AssistantPlayer] over this device's one [PlayerSession]. */
internal class SessionAssistantPlayer(
    private val session: PlayerSession,
) : AssistantPlayer {
    override val loadedBook: PlayerSessionState.Loaded? get() = session.state.value as? PlayerSessionState.Loaded
    override val chapters: List<Chapter> get() = session.chapters.value

    override fun setSleepTimer(mode: SleepTimerMode) = session.setSleepTimer(mode)

    override fun setSpeed(speed: Float) = session.setSpeed(speed)

    override fun seekToChapter(index: Int) = session.seekToChapter(index)
}

/**
 * The assistant functions that act on the loaded book: the sleep timer, the speed and the chapter. Each checks what it
 * was asked against what the app's own controls accept, and refuses rather than quietly doing something else: a value
 * out of range is an invalid argument, never clamped, so an assistant never reports a change that did not happen.
 */
internal class AssistantPlayerControls(
    private val player: AssistantPlayer,
) {
    /**
     * Start the sleep timer for [minutes] (1 to 720, as the app's own custom timer takes) or until the current
     * chapter ends ([untilEndOfChapter]): exactly one of the two.
     */
    fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean?,
    ): SleepTimerSetting {
        val endOfChapter = untilEndOfChapter == true
        val mode =
            when {
                minutes != null && endOfChapter -> {
                    throw AppFunctionInvalidArgumentException("Give minutes or untilEndOfChapter, not both.")
                }

                endOfChapter -> {
                    SleepTimerMode.EndOfChapter
                }

                minutes == null -> {
                    throw AppFunctionInvalidArgumentException("Give minutes, or set untilEndOfChapter.")
                }

                minutes !in SleepTimerChoices.CUSTOM_MIN_MINUTES..SleepTimerChoices.CUSTOM_MAX_MINUTES -> {
                    throw AppFunctionInvalidArgumentException(
                        "The minutes must be from ${SleepTimerChoices.CUSTOM_MIN_MINUTES} to " +
                            "${SleepTimerChoices.CUSTOM_MAX_MINUTES}.",
                    )
                }

                else -> {
                    SleepTimerMode.Duration(minutes)
                }
            }
        val _ = requireLoaded()
        player.setSleepTimer(mode)
        return SleepTimerSetting(
            minutes = (mode as? SleepTimerMode.Duration)?.minutes,
            untilEndOfChapter = endOfChapter,
        )
    }

    /**
     * Play the loaded book at [speed], 0.5 to 3.0 as the app's speed control takes. Only a book the player holds has
     * a speed to change: one loaded but not started since ListenUp opened is refused, as the session would ignore it.
     */
    fun setPlaybackSpeed(speed: Float): PlaybackSpeed {
        if (speed !in PLAYBACK_SPEED_MIN..PLAYBACK_SPEED_MAX) {
            throw AppFunctionInvalidArgumentException(
                "The speed must be from $PLAYBACK_SPEED_MIN to $PLAYBACK_SPEED_MAX.",
            )
        }
        val book = requireLoaded()
        if (!book.isEngineBound) {
            throw AppFunctionNotSupportedException("The audiobook needs to be started before its speed can change.")
        }
        player.setSpeed(speed)
        return PlaybackSpeed(bookId = book.bookId.value, speed = speed)
    }

    /** Move to the start of chapter [chapterNumber], counted from 1, of the loaded book. */
    fun goToChapter(chapterNumber: Int): ChapterPosition {
        val book = requireLoaded()
        val chapters = player.chapters
        if (chapters.isEmpty()) throw AppFunctionNotSupportedException("This audiobook has no chapters.")
        val chapter =
            chapters.getOrNull(chapterNumber - 1)
                ?: throw AppFunctionInvalidArgumentException("The chapter number must be from 1 to ${chapters.size}.")
        player.seekToChapter(chapterNumber - 1)
        return ChapterPosition(
            bookId = book.bookId.value,
            chapterNumber = chapterNumber,
            chapterTitle = chapter.title,
            chapterCount = chapters.size,
        )
    }

    private fun requireLoaded(): PlayerSessionState.Loaded =
        player.loadedBook ?: throw AppFunctionNotSupportedException("No audiobook is loaded in ListenUp.")
}
