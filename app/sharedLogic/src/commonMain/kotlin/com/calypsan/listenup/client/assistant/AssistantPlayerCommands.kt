package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrElse
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.SleepTimerMode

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
class SessionAssistantPlayer(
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
 * What every platform's assistant asks of the loaded book: the sleep timer, the speed and the chapter. What each
 * accepts is [AssistantRequests]' to decide; this acts only on what they accept, and answers why when they refuse.
 */
class AssistantPlayerCommands(
    private val player: AssistantPlayer,
) {
    /** Start the sleep timer for [minutes] or until the current chapter ends ([untilEndOfChapter]). */
    suspend fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean?,
    ): AppResult<SleepTimerMode> {
        val [loadedBook, chapters] = player.restored()
        val mode =
            AssistantRequests
                .sleepTimer(
                    minutes = minutes,
                    untilEndOfChapter = untilEndOfChapter,
                    loaded = loadedBook,
                    chapters = chapters,
                )
                .getOrElse { return AppResult.Failure(it) }
        player.setSleepTimer(mode)
        return AppResult.Success(mode)
    }

    /** Play the loaded book at [speed]. */
    suspend fun setPlaybackSpeed(speed: Float): AppResult<ValidatedSpeed> {
        val change =
            AssistantRequests.playbackSpeed(speed, player.restored().loadedBook).getOrElse {
                return AppResult.Failure(it)
            }
        player.setSpeed(change.speed)
        return AppResult.Success(change)
    }

    /** Move to the start of chapter [chapterNumber], counted from 1, of the loaded book. */
    suspend fun goToChapter(chapterNumber: Int): AppResult<ValidatedChapter> {
        val [loadedBook, chapters] = player.restored()
        val move =
            AssistantRequests.chapter(chapterNumber, loadedBook, chapters).getOrElse { return AppResult.Failure(it) }
        // The chapter's own start, not its index: a restored book's chapters come from the library, not the player.
        player.seekTo(move.chapter.startTime)
        return AppResult.Success(move)
    }
}
