package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrElse
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.core.BookId

/** The player as an assistant acts on it, over this device's one [PlayerSession]. */
interface AssistantPlayer {
    /** The loaded book and its chapters, once this process has restored the player ([AssistantReadiness]). */
    suspend fun restored(): RestoredPlayer

    /** Start the sleep timer in [mode]. */
    fun setSleepTimer(mode: SleepTimerMode)

    /** Play the loaded book at [speed]. */
    fun setSpeed(speed: Float)

    /** Move the loaded book's playhead to [positionMs]. */
    fun seekTo(positionMs: Long)
}

/** [AssistantPlayer] over this device's one [PlayerSession], read once [readiness] has it restored. */
internal class SessionAssistantPlayer(
    private val session: PlayerSession,
    private val readiness: AssistantReadiness,
) : AssistantPlayer {
    override suspend fun restored(): RestoredPlayer = readiness.restoredPlayer()

    override fun setSleepTimer(mode: SleepTimerMode) {
        session.setSleepTimer(mode)
    }

    override fun setSpeed(speed: Float) {
        session.setSpeed(speed)
    }

    override fun seekTo(positionMs: Long) {
        session.seekTo(positionMs)
    }
}

/**
 * What every platform's assistant asks of the loaded book: the sleep timer, the speed and the chapter. Each acts on the
 * book in ListenUp's player, which after a restart is the latest book in progress, opened on this device or not; so
 * each answer names that book ([CommandedBook]). What each accepts is [AssistantRequests]' to decide; this acts only on
 * what they accept, and answers why when they refuse.
 */
class AssistantPlayerCommands(
    private val player: AssistantPlayer,
) {
    /** Start the sleep timer for [minutes] or until the current chapter ends ([untilEndOfChapter]). */
    suspend fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean?,
    ): AppResult<SleepTimerSet> {
        val restored = player.restored()
        val mode =
            AssistantRequests
                .sleepTimer(
                    minutes = minutes,
                    untilEndOfChapter = untilEndOfChapter,
                    loaded = restored.loadedBook,
                    chapters = restored.chapters,
                ).getOrElse { return AppResult.Failure(it) }
        val book = restored.commandedBook() ?: return AppResult.Failure(PlaybackError.NothingLoaded())
        player.setSleepTimer(mode)
        return AppResult.Success(SleepTimerSet(book, mode))
    }

    /** Play the loaded book at [speed]. */
    suspend fun setPlaybackSpeed(speed: Float): AppResult<SpeedSet> {
        val restored = player.restored()
        val change =
            AssistantRequests.playbackSpeed(speed, restored.loadedBook).getOrElse {
                return AppResult.Failure(it)
            }
        player.setSpeed(change.speed)
        return AppResult.Success(SpeedSet(CommandedBook(change.bookId, restored.loadedTitle), change.speed))
    }

    /** Move to the start of the chapter the app shows as [chapterNumber] in the loaded book. */
    suspend fun goToChapter(chapterNumber: Int): AppResult<ChapterMoved> {
        val restored = player.restored()
        val move =
            AssistantRequests
                .chapter(
                    chapterNumber = chapterNumber,
                    loaded = restored.loadedBook,
                    chapters = restored.chapters,
                    positionMs = restored.positionMs,
                ).getOrElse { return AppResult.Failure(it) }
        // The chapter's own start, not its index: a restored book's chapters come from the library, not the player.
        player.seekTo(move.chapter.startTime)
        return AppResult.Success(ChapterMoved(CommandedBook(move.bookId, restored.loadedTitle), move))
    }

    private fun RestoredPlayer.commandedBook(): CommandedBook? =
        loadedBook?.let { CommandedBook(it.bookId, loadedTitle) }
}

/** The book a player command acted on: the one in ListenUp's player. */
data class CommandedBook(
    /** The book's id. */
    val bookId: BookId,
    /** What the book goes by, the story of it that is loaded or its title ([PlayedName]); null when this device has none. */
    val title: String?,
)

/** A sleep timer [AssistantPlayerCommands.setSleepTimer] started on [book], in [mode]. */
data class SleepTimerSet(
    /** The book the timer runs for. */
    val book: CommandedBook,
    /** When the timer stops playback. */
    val mode: SleepTimerMode,
)

/** A speed [AssistantPlayerCommands.setPlaybackSpeed] set on [book]. */
data class SpeedSet(
    /** The book that plays at [speed] now. */
    val book: CommandedBook,
    /** The speed it plays at, where 1.0 is normal. */
    val speed: Float,
)

/** A chapter [AssistantPlayerCommands.goToChapter] moved [book] to. */
data class ChapterMoved(
    /** The book whose playhead moved. */
    val book: CommandedBook,
    /** The chapter it moved to. */
    val chapter: ValidatedChapter,
)
