package com.calypsan.listenup.server.scheduler

import com.calypsan.listenup.server.backup.AfterRestore
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.services.StaleStatsHealer
import com.calypsan.listenup.server.services.homeTimeZone
import com.calypsan.listenup.server.util.runCatchingCancellable
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime

private val log = loggerFor<StatsFreshnessSweepTask>()

/**
 * Rolls every listener's stats over at their own local midnight.
 *
 * Every clock-relative stat — the calendar week/month/year windows
 * ([com.calypsan.listenup.domain.stats.StatsWindow]) and the current streak — only moves when the
 * listener's local date changes. A user who keeps listening stays fresh via the `StatsRecorder`
 * cascade, and one who opens the app self-heals on pull (`UserStatsRepository.pullSince`'s lazy
 * path). A fully idle user does neither, so without this sweep their `user_stats` row — and the global
 * `public_profiles` leaderboard everyone else reads — would keep last week's numbers.
 *
 * Each tick heals the users whose local date (in their home timezone) has changed since the previous
 * tick; the first tick after startup or a restore heals everyone, which is also how totals stored under an older
 * counting rule are corrected after an upgrade. Ticking every [interval] bounds how long
 * after a listener's midnight their week can stay stale, whatever their UTC offset. Healing is an
 * idempotent derive-and-compare that only writes rows that actually moved, so a repeated tick is a
 * no-op. One user's failure is logged and leaves the rest of the tick running; that user is tried again on
 * every tick, [interval] apart, until a heal succeeds.
 *
 * O(users) timezone reads per tick, plus one derive per user crossing midnight — fine for the
 * self-hosted small-userbase scale this app targets. Runs on the supplied [CoroutineScope]; cancel the
 * returned [Job] to stop. Re-raises `CancellationException`; suppresses other failures with a warning
 * so a transient hiccup doesn't kill it.
 */
internal class StatsFreshnessSweepTask(
    private val sql: ListenUpDatabase,
    private val healer: StaleStatsHealer,
    private val clock: Clock = Clock.System,
    internal val interval: Duration = 15.minutes,
) : AfterRestore {
    /** The moment the last tick started; `null` before the first one and after a restore. */
    @Volatile
    private var lastSweptAt: Instant? = null

    /** The users whose last heal failed. They are still owed one, whether or not their date has changed since. */
    private var stillToHeal: Set<String> = emptySet()

    /**
     * Forgets the last tick, so the next one visits everyone. A restored backup can hold totals this server would
     * count differently now, and no local midnight would send the sweep to them.
     */
    override suspend fun afterRestore() {
        lastSweptAt = null
    }

    /** Start the sweep loop on [scope]. Returns the [Job] — cancel it to stop. */
    @IgnorableReturnValue
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            while (isActive) {
                runCatchingCancellable { runOnce() }
                    .onFailure { log.warn(it) { "StatsFreshnessSweepTask sweep failed; will retry next interval" } }
                delay(interval)
            }
        }

    /**
     * Heal every live user whose local date has changed since the previous tick (everyone, on the
     * first), and every user whose last heal failed. Returns the number of users whose stats or
     * leaderboard row was healed.
     */
    suspend fun runOnce(): Int {
        val userIds =
            suspendTransaction(sql) { sql.userStatsQueries.selectAllLiveUserIds().executeAsList() }
        val now = clock.now()
        val previous = lastSweptAt
        // Marked before the visits, so a restore landing among them is not marked over when they end.
        lastSweptAt = now
        var healed = 0
        val failed = mutableSetOf<String>()
        for (userId in userIds) {
            runCatchingCancellable {
                val due = previous == null || userId in stillToHeal || crossedLocalMidnight(userId, previous, now)
                if (due && healer.healStaleStats(userId)) healed++
            }.onFailure { failure ->
                failed += userId
                log.warn(failure) { "stats heal failed user=$userId; will retry next interval" }
            }
        }
        stillToHeal = failed
        if (healed > 0) log.info { "StatsFreshnessSweepTask brought $healed users' stats up to date" }
        return healed
    }

    private suspend fun crossedLocalMidnight(
        userId: String,
        from: Instant,
        to: Instant,
    ): Boolean {
        val zone = sql.homeTimeZone(userId)
        return from.toLocalDateTime(zone).date != to.toLocalDateTime(zone).date
    }
}
