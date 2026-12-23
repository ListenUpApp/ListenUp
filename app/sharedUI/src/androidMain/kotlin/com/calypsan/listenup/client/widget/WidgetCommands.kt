package com.calypsan.listenup.client.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.shortcuts.ShortcutActions
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val ACTION_PLAY = "com.calypsan.listenup.action.WIDGET_PLAY"
private const val ACTION_PAUSE = "com.calypsan.listenup.action.WIDGET_PAUSE"
private const val ACTION_REFRESH = "com.calypsan.listenup.action.WIDGET_REFRESH"

/**
 * How long a tapped book has to start. A foreground broadcast may run for ten seconds, and Android lets audio start
 * from the background only for the moments after the tap, so a start still on its way by then is called off and said so.
 */
private val START_WITHIN = 7.seconds

/** How long a tap waits to learn who is signed in, and the drawing after it for something to draw. */
private val LOOKUP_WITHIN = 1.seconds

/** What the widget asks for without opening ListenUp. */
internal sealed interface WidgetCommand {
    /** Play [bookId] from where the listener left it. */
    data class Play(
        val bookId: String,
    ) : WidgetCommand

    /** Pause, if anything plays. */
    data object Pause : WidgetCommand

    /** Draw the truth: the system checking back on a widget that said "playing". */
    data object Refresh : WidgetCommand

    /** The broadcast that carries this to [WidgetCommandReceiver]. */
    fun toIntent(context: Context): Intent {
        val intent = Intent(context, WidgetCommandReceiver::class.java)
        return when (this) {
            is Play -> {
                intent
                    .setAction(ACTION_PLAY)
                    .putExtra(ShortcutActions.EXTRA_BOOK_ID, bookId)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }

            Pause -> {
                intent.setAction(ACTION_PAUSE).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }

            Refresh -> {
                intent.setAction(ACTION_REFRESH)
            }
        }
    }

    /** Reads [toIntent] back. */
    companion object {
        fun from(intent: Intent): WidgetCommand? =
            when (intent.action) {
                ACTION_PLAY -> intent.getStringExtra(ShortcutActions.EXTRA_BOOK_ID)?.let(::Play)
                ACTION_PAUSE -> Pause
                ACTION_REFRESH -> Refresh
                else -> null
            }
    }
}

/** The player as the widget commands it. */
internal interface WidgetPlayer {
    /** Starts [bookId], and answers once it plays, fails, or [within] has passed. */
    suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<BookId>

    /** Pauses what plays or is about to; nothing playing stays as it is. */
    fun pause()
}

/** [WidgetPlayer] over the app's one player. */
internal class SessionWidgetPlayer(
    private val session: PlayerSession,
    private val starter: PlaybackStarter,
) : WidgetPlayer {
    override suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<BookId> = starter.playAndAwait(bookId, within)

    override fun pause() {
        if (session.state.value.isPausable()) session.playPause()
    }
}

/** Whether the player's one play/pause command would pause: asked first, as a stale widget may say "Pause" at rest. */
internal fun PlayerSessionState.isPausable(): Boolean = this is PlayerSessionState.Loaded && phase.isPausable()

internal fun PlayerPhase.isPausable(): Boolean =
    when (this) {
        PlayerPhase.Playing,
        PlayerPhase.SleepFading,
        PlayerPhase.Preparing,
        PlayerPhase.Buffering,
        PlayerPhase.Reconnecting,
        -> true

        PlayerPhase.Restored,
        PlayerPhase.Paused,
        PlayerPhase.Finished,
        is PlayerPhase.Failed,
        is PlayerPhase.Unavailable,
        -> false
    }

/** Carries out a [WidgetCommand], and leaves the widget showing what came of it. */
internal class WidgetCommands(
    private val player: WidgetPlayer,
    private val nowListening: Flow<NowListening>,
    private val connectPlayer: suspend () -> Unit,
    private val onRefused: suspend (AppError) -> Unit,
    private val redraw: suspend () -> Unit,
) {
    suspend fun run(command: WidgetCommand) {
        when (command) {
            is WidgetCommand.Play -> play(BookId(command.bookId))
            WidgetCommand.Pause -> player.pause()
            WidgetCommand.Refresh -> Unit
        }
        val _ = withTimeoutOrNull(LOOKUP_WITHIN) { redraw() }
    }

    private suspend fun play(bookId: BookId) {
        // A widget the launcher had not redrawn yet must not play the last account's book.
        val now = withTimeoutOrNull(LOOKUP_WITHIN) { nowListening.first() }
        if (now == NowListening.SignedOut) return
        // The screen and the playback service connect the player; a process this tap woke has neither.
        connectPlayer()
        val outcome = player.play(bookId, START_WITHIN)
        if (outcome is AppResult.Failure) onRefused(outcome.error)
    }
}

/**
 * Receives the widget's Play and Pause, and the system's later check.
 *
 * Not exported (see the manifest): these intents come from our own [android.app.PendingIntent] and nowhere else.
 */
class WidgetCommandReceiver :
    BroadcastReceiver(),
    KoinComponent {
    private val commands: WidgetCommands by inject()
    private val scope: CoroutineScope by inject()

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val command = WidgetCommand.from(intent) ?: return
        val pending = goAsync()
        scope.launch {
            try {
                commands.run(command)
            } finally {
                pending.finish()
            }
        }
    }
}
