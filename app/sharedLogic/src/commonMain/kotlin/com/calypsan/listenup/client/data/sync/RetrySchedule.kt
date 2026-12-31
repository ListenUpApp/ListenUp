package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * How long an op waits after each attempt the server answered with an error, one per attempt that
 * [MAX_RETRYABLE_ATTEMPTS] allows. Short at first, for an error that is over in a moment; about 36 minutes in all, so
 * an edit outlasts a server that is restarting, updating or restoring a backup.
 */
private val RETRY_WAITS: List<Duration> = [2.seconds, 10.seconds, 1.minutes, 5.minutes, 30.minutes]

/**
 * How soon an op that was due is tried again when the server didn't answer at all. That costs it no attempt, so its own
 * wait doesn't grow, and without a floor it would be sent over and over.
 */
internal val RETRY_AFTER_NO_ANSWER: Duration = 1.minutes

/**
 * When an op the server answered with an error is due for the attempt that counts next.
 *
 * It is worked out from what the op's row already holds, how often it failed and when, so a restart of the app
 * neither forgets a wait nor starts it over.
 *
 * @param waits the wait after the first failure, the second, and so on; the last one stands for any after it.
 */
internal class RetrySchedule(
    private val waits: List<Duration> = RETRY_WAITS,
) {
    /** How long after [nowMillis] [op] is due; zero when it is due already, or has never failed. */
    fun waitLeft(
        op: PendingOperationV2Entity,
        nowMillis: Long,
    ): Duration {
        val lastAttemptAt = op.lastAttemptAt
        // A last attempt in the future means the device's clock was set back: nothing says how long ago it was.
        if (op.failureCount == 0 || lastAttemptAt == null || lastAttemptAt > nowMillis) return Duration.ZERO
        val wait = waits[minOf(op.failureCount, waits.size) - 1]
        return (wait - (nowMillis - lastAttemptAt).milliseconds).coerceAtLeast(Duration.ZERO)
    }
}
