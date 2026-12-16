package com.calypsan.listenup.server.hardcover

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val MAX_DOUBLINGS = 20

/** [base] doubled for each attempt after the first, never more than [cap]: 1 → base, 2 → 2×base, … */
internal fun exponentialBackoff(
    attempt: Int,
    base: Duration,
    cap: Duration,
): Duration = minOf(base * (1 shl (attempt - 1).coerceIn(0, MAX_DOUBLINGS)), cap)

/**
 * How long to wait after Hardcover throttled the [attempt]th try: Hardcover's own `Retry-After` when it
 * asks for longer, never less than the [exponentialBackoff] for that attempt. A short `Retry-After`
 * repeated on every try would otherwise keep the client knocking at the same door every few seconds.
 */
internal fun throttleWait(
    retryAfterMs: Long?,
    attempt: Int,
    base: Duration,
    cap: Duration,
): Duration {
    val backoff = exponentialBackoff(attempt, base, cap)
    val asked = retryAfterMs?.milliseconds ?: return backoff
    return maxOf(asked, backoff)
}
