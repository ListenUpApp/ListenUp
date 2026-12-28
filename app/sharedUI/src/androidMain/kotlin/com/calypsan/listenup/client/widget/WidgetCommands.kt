package com.calypsan.listenup.client.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.resultWithin
import com.calypsan.listenup.client.di.openProfileGraph
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.StartEnding
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.shortcuts.ShortcutActions
import com.calypsan.listenup.core.BookId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val ACTION_PLAY = "com.calypsan.listenup.action.WIDGET_PLAY"
private const val ACTION_PAUSE = "com.calypsan.listenup.action.WIDGET_PAUSE"
private const val ACTION_REFRESH = "com.calypsan.listenup.action.WIDGET_REFRESH"

/**
 * What a tap may spend, counted from the tap. Android gives a foreground broadcast ten seconds, and lets audio start
 * from the background only for the moments after the tap, so a book not playing by [START_BY] is called off, which
 * leaves time to say so and to draw.
 */
private val START_BY = 6.5.seconds
private val DONE_BY = 8.seconds

/** How long a tap waits to learn who is signed in. */
private val LOOKUP_WITHIN = 1.seconds

/** The least that saying why a book did not start gets, however little time is left. */
private val NOTICE_AT_LEAST = 1.seconds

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
    /** Starts [bookId], and answers once it plays, fails, the listener takes it over, or [within] has passed. */
    suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<StartEnding>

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
    ): AppResult<StartEnding> = starter.playAndAwait(bookId, within)

    override fun pause() {
        session.pause()
    }
}

/** Carries out a [WidgetCommand], and leaves the widget showing what came of it. */
internal class WidgetCommands(
    private val player: WidgetPlayer,
    private val nowListening: Flow<NowListening>,
    private val connectPlayer: suspend () -> Unit,
    private val onRefused: suspend (AppError) -> Unit,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val redraw: suspend () -> Unit,
) {
    /** Runs [command] within one budget, of which [alreadySpent] went before this call. */
    suspend fun run(
        command: WidgetCommand,
        alreadySpent: Duration = Duration.ZERO,
    ) {
        val tappedAt = clock.markNow() - alreadySpent
        when (command) {
            is WidgetCommand.Play -> play(BookId(command.bookId), tappedAt)
            WidgetCommand.Pause -> player.pause()
            WidgetCommand.Refresh -> Unit
        }
        val _ = withTimeoutOrNull(tappedAt.left(DONE_BY)) { redraw() }
    }

    private suspend fun play(
        bookId: BookId,
        tappedAt: TimeMark,
    ) {
        // A widget the launcher had not redrawn yet must not play the last account's book.
        val now = resultWithin(minOf(LOOKUP_WITHIN, tappedAt.left(START_BY))) { nowListening.first() }
        if (now == NowListening.SignedOut) return
        val outcome =
            resultWithin(tappedAt.left(START_BY)) {
                // The screen and the playback service connect the player; a process this tap woke has neither.
                connectPlayer()
                player.play(bookId, tappedAt.left(START_BY))
            } ?: AppResult.Failure(PlaybackError.CouldNotStart(debugInfo = "${bookId.value} not started by $START_BY"))
        if (outcome is AppResult.Failure) {
            val _ = withTimeoutOrNull(NOTICE_AT_LEAST) { onRefused(outcome.error) }
        }
    }
}

/** What is left of a budget that ends [by] this long after the mark. */
private fun TimeMark.left(by: Duration): Duration = (by - elapsedNow()).coerceAtLeast(Duration.ZERO)

/**
 * How long a tap waited for ListenUp to start, when the tap is what started it: Android's limit on a broadcast has been
 * running since. The process's first broadcast is handed over before anything posted while the app starts, so until
 * [settle] runs from there, whatever arrives is what woke it.
 */
internal class WakeClock(
    private val processStartedAt: () -> Long = Process::getStartElapsedRealtime,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    @Volatile private var hasSettled = false

    /** ListenUp has started: what arrives from here on found it running. */
    fun settle() {
        hasSettled = true
    }

    fun spentStarting(): Duration = if (hasSettled) Duration.ZERO else (now() - processStartedAt()).milliseconds
}

/**
 * Receives the widget's Play and Pause, and the system's later check.
 *
 * Not exported (see the manifest): these intents come from our own [android.app.PendingIntent] and nowhere else.
 */
class WidgetCommandReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val command = WidgetCommand.from(intent) ?: return
        val profile = openProfileGraph() ?: return
        val alreadySpent = profile.get<WakeClock>().spentStarting()
        val pending = goAsync()
        // Not a `finally`: a scope that closes first never runs the block at all.
        profile
            .get<CoroutineScope>()
            .launch { profile.get<WidgetCommands>().run(command, alreadySpent) }
            .invokeOnCompletion { pending.finish() }
    }
}
