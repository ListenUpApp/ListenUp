package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantPlayerCommands
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionNotSupportedException
import com.calypsan.listenup.client.assistant.AssistantPlayer
import com.calypsan.listenup.client.assistant.RestoredPlayer
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The sleep timer, speed and chapter an assistant sets on the loaded book. Robolectric, because an assistant exception
 * carries an Android `Bundle`.
 */
@RunWith(RobolectricTestRunner::class)
class AssistantPlayerControlsTest {
    private val player = FakeAssistantPlayer()
    private val controls = AssistantPlayerControls(AssistantPlayerCommands(player), FakeSignIn())

    // The rules themselves are AssistantRequests' (AssistantRequestsTest); these pin what each answer becomes.

    @Test
    fun `a timer in minutes is started for those minutes`() =
        runTest {
            controls.setSleepTimer(minutes = 45, untilEndOfChapter = null) shouldBe
                SleepTimerSetting(
                    bookId = "b1",
                    bookTitle = "The Girl Who Kicked the Hornet's Nest",
                    minutes = 45,
                    untilEndOfChapter = false,
                )
            player.commands shouldBe ["sleep ${SleepTimerMode.Duration(45)}"]
        }

    @Test
    fun `untilEndOfChapter starts the end-of-chapter timer`() =
        runTest {
            controls.setSleepTimer(minutes = null, untilEndOfChapter = true) shouldBe
                SleepTimerSetting(
                    bookId = "b1",
                    bookTitle = "The Girl Who Kicked the Hornet's Nest",
                    minutes = null,
                    untilEndOfChapter = true,
                )
            player.commands shouldBe ["sleep ${SleepTimerMode.EndOfChapter}"]
        }

    @Test
    fun `a speed accepted is set on the loaded book`() =
        runTest {
            controls.setPlaybackSpeed(1.5f) shouldBe
                PlaybackSpeed(bookId = "b1", bookTitle = "The Girl Who Kicked the Hornet's Nest", speed = 1.5f)
            player.commands shouldBe ["speed 1.5"]
        }

    @Test
    fun `a chapter number accepted moves to that chapter's start`() =
        runTest {
            controls.goToChapter(3) shouldBe
                ChapterPosition(
                    bookId = "b1",
                    bookTitle = "The Girl Who Kicked the Hornet's Nest",
                    chapterNumber = 3,
                    chapterTitle = "Epilogue",
                    chapterCount = 3,
                )
            player.commands shouldBe ["seek 120000"]
        }

    @Test
    fun `a value the rules refuse is an invalid argument, and nothing is done`() =
        runTest {
            shouldThrow<AppFunctionInvalidArgumentException> { controls.setSleepTimer(minutes = 0, untilEndOfChapter = null) }
            shouldThrow<AppFunctionInvalidArgumentException> { controls.setPlaybackSpeed(Float.NaN) }
            shouldThrow<AppFunctionInvalidArgumentException> { controls.goToChapter(4) }
            player.commands.shouldBeEmpty()
        }

    @Test
    fun `a player that can't take the command right now is not supported, and nothing is done`() =
        runTest {
            player.loadedBook = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Restored, isEngineBound = false)
            shouldThrow<AppFunctionNotSupportedException> { controls.setPlaybackSpeed(1.5f) }

            player.chapters = []
            shouldThrow<AppFunctionNotSupportedException> { controls.goToChapter(1) }

            player.loadedBook = null
            shouldThrow<AppFunctionNotSupportedException> { controls.setSleepTimer(minutes = 30, untilEndOfChapter = null) }
            player.commands.shouldBeEmpty()
        }

    @Test
    fun `a finished book restored from the library is not moved, so it does not play again unasked`() =
        runTest {
            player.loadedBook = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Finished, isEngineBound = false)

            shouldThrow<AppFunctionNotSupportedException> { controls.goToChapter(2) }
            player.commands.shouldBeEmpty()
        }
}

/** The loaded book [loadedBook] with [chapters], as the restored player has them, and the commands it was given. */
private class FakeAssistantPlayer : AssistantPlayer {
    var loadedBook: PlayerSessionState.Loaded? =
        PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Playing, isEngineBound = true)
    var chapters: List<Chapter> = [chapter("Prologue", 0L), chapter("One", 60_000L), chapter("Epilogue", 120_000L)]
    var title: String? = "The Girl Who Kicked the Hornet's Nest"
    val commands = mutableListOf<String>()

    override suspend fun restored(): RestoredPlayer = RestoredPlayer(loadedBook, chapters, title)

    override fun setSleepTimer(mode: SleepTimerMode) {
        commands += "sleep $mode"
    }

    override fun setSpeed(speed: Float) {
        commands += "speed $speed"
    }

    override fun seekTo(positionMs: Long) {
        commands += "seek $positionMs"
    }
}

private fun chapter(
    title: String,
    startTime: Long,
): Chapter = Chapter(id = title, title = title, duration = 60_000L, startTime = startTime)
