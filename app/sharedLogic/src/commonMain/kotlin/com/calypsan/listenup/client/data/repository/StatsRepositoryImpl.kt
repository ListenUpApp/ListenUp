@file:OptIn(ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.GenreDao
import com.calypsan.listenup.client.data.local.db.ListeningEventDao
import com.calypsan.listenup.client.data.local.db.ListeningEventEntity
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.domain.GenreShare
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.domain.stats.statsZone
import com.calypsan.listenup.client.domain.zeroWeek
import com.calypsan.listenup.domain.stats.StatsWindow
import com.calypsan.listenup.domain.stats.StreakReducer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

private const val MIDNIGHT_PULSE_DELAY_MS = 60_000L

/**
 * [StatsRepository] implementation that derives weekly home-screen stats
 * (daily buckets, streaks, genre breakdown) entirely from local Room data.
 *
 * Reactive: republishes whenever new events land, so the home screen updates
 * without manual refresh and works fully offline.
 *
 * Streak counters are computed client-side from the full [ListeningEventDao.observeEndedAt] history
 * unioned with [PlaybackPositionDao.observeListenedDayTimestamps] (each position's last-played and
 * finish day) in the stats zone ([statsZone]) — real-time, tz-correct, and self-correcting on idle days via
 * the [midnightPulse] ticker. Including the playback days is what makes imported listening visible:
 * ABS mediaProgress lands as playback_positions with no matching listening_events session, so an
 * events-only streak shows false gaps (Finding #20). The server's twin derivation unions the same
 * local primitives this one does AND additionally counts every historical finish day from its
 * append-only `book_reads` log, so the two streaks match except for re-read finish days: this client
 * only holds the latest finish in its last-write-wins position, so earlier re-read finishes are
 * invisible here. That divergence is accepted. This deliberately diverges from the old
 * server-authoritative streak math: the server's `user_stats` still drives the cross-user
 * leaderboard (a different consumer); the Home display derives locally for immediate reactivity.
 *
 * Genre seconds use wall-clock time (`endedAt - startedAt`) so fast-forwarded or slow-mo
 * sessions don't inflate genre totals.
 *
 * @param listeningEventDao DAO for reactive window queries and full history for streak math.
 * @param genreDao DAO for bulk book→genre name resolution.
 * @param authSession Source of the current user's ID via the auth state flow.
 * @param clock Injected for deterministic testing; defaults to [Clock.System].
 * @param statsZone Resolvers for the zone days are counted in, from [statsZone]; each recompute calls
 *   the latest one, so on Automatic the device's zone is re-read every time. Defaults to the device's
 *   zone; injected for deterministic timezone testing.
 * @param ticker Per-minute trigger that causes window bounds to be recomputed.
 *   Defaults to [midnightPulse]; injectable for testing so tests can pass
 *   `flowOf(Unit)` and avoid an infinite `delay` loop.
 */
internal class StatsRepositoryImpl(
    private val listeningEventDao: ListeningEventDao,
    private val genreDao: GenreDao,
    private val playbackPositionDao: PlaybackPositionDao,
    private val authSession: AuthSession,
    private val clock: Clock = Clock.System,
    private val statsZone: Flow<() -> TimeZone> = flowOf { TimeZone.currentSystemDefault() },
    private val ticker: Flow<Unit> = midnightPulse(),
) : StatsRepository {
    override fun observeWeeklyStats(): Flow<WeeklyStats> =
        // Re-evaluate the window whenever the user or the stats-zone choice changes, or the clock ticks
        // past a minute boundary (so day buckets roll over at midnight, and a travelling device on
        // Automatic picks up its new zone).
        authSession.authState
            .map { state ->
                when (state) {
                    is AuthState.Authenticated -> state.userId.value

                    is AuthState.Initializing,
                    is AuthState.NeedsServerUrl,
                    is AuthState.CheckingServer,
                    is AuthState.NeedsSetup,
                    is AuthState.NeedsLogin,
                    is AuthState.PendingApproval,
                    is AuthState.SessionLapsed,
                    -> null
                }
            }.combine(ticker) { userId, _ -> userId }
            .combine(statsZone) { userId, resolveZone -> userId to resolveZone }
            .flatMapLatest { [userId, resolveZone] ->
                if (userId == null) return@flatMapLatest flowOf(WeeklyStats.empty())
                val tz = resolveZone()
                val now = clock.now()
                // The shared week (StatsWindow.Week): the server's user_stats and the leaderboard count
                // the same window with the same whole-span rule, so Home and the Leaderboard agree.
                val weekStartMs = StatsWindow.Week.startMs(now, tz)
                combine(
                    listeningEventDao.observeWithinWindow(userId, weekStartMs, now.toEpochMilliseconds()),
                    listeningEventDao.observeEndedAt(userId),
                    playbackPositionDao.observeListenedDayTimestamps(),
                ) { events, allEndedAt, playbackDays ->
                    aggregate(events = events, allEndedAt = allEndedAt, playbackDays = playbackDays, tz = tz)
                }
            }

    private suspend fun aggregate(
        events: List<ListeningEventEntity>,
        allEndedAt: List<Long>,
        playbackDays: List<Long>,
        tz: TimeZone,
    ): WeeklyStats {
        val today = clock.now().toLocalDateTime(tz).date
        if (events.isEmpty() && allEndedAt.isEmpty() && playbackDays.isEmpty()) return WeeklyStats.empty(today)

        val buckets = zeroWeek(today).toMutableList()
        var totalSeconds = 0L

        for (event in events) {
            val eventDate = Instant.fromEpochMilliseconds(event.endedAt).toLocalDateTime(tz).date
            val offset = (today.toEpochDays() - eventDate.toEpochDays()).toInt()
            if (offset in 0..6) {
                val wallSeconds = (event.endedAt - event.startedAt) / 1000L
                buckets[offset] = buckets[offset].copy(totalSeconds = buckets[offset].totalSeconds + wallSeconds)
                totalSeconds += wallSeconds
            }
        }

        val bookIds = events.map { it.bookId }.toSet()
        val genresByBook = if (bookIds.isEmpty()) emptyMap() else genreDao.getGenresForBooks(bookIds)
        val genreSeconds = mutableMapOf<String, Long>()
        for (event in events) {
            val wallSeconds = (event.endedAt - event.startedAt) / 1000L
            val genres = genresByBook[event.bookId].orEmpty()
            for (g in genres) {
                genreSeconds[g] = (genreSeconds[g] ?: 0L) + wallSeconds
            }
        }
        val topGenres =
            genreSeconds.entries
                .sortedByDescending { it.value }
                .take(3)
                .map { GenreShare(it.key, it.value) }

        // Streak day-set unions listening-event days with playback progress/finish days so imported
        // listening (positions without a session row) is not invisible to the streak (Finding #20).
        val [currentStreak, longestStreak] = computeStreaks(allEndedAt + playbackDays, tz, today)

        return WeeklyStats(
            dailyBuckets = buckets,
            currentStreakDays = currentStreak,
            longestStreakDays = longestStreak,
            topGenres = topGenres,
            totalSecondsThisWeek = totalSeconds,
        )
    }
}

/**
 * Derives current and longest listening streaks from a flat list of [endedAt] epoch-ms values.
 *
 * A "streak day" is any calendar day (in [tz]) on which at least one live event exists.
 * Multiple sessions on the same day count as one streak day. The current streak is the
 * consecutive run anchored on [today] or [today]-1 (yesterday still active if today has no
 * listen yet). The longest streak is the maximum consecutive run across all history.
 *
 * @return Pair of (currentStreak, longestStreak) in days.
 */
private fun computeStreaks(
    endedAtMs: List<Long>,
    tz: TimeZone,
    today: LocalDate,
): Pair<Int, Int> {
    val days = endedAtMs.map { Instant.fromEpochMilliseconds(it).toLocalDateTime(tz).date }
    val streaks = StreakReducer.reduce(days, today)
    return streaks.current to streaks.longest
}

/**
 * Emits [Unit] once per minute. Combined with the auth-state flow, this
 * causes the window bounds to be recomputed each minute so the active day
 * bucket rolls over at local midnight without any manual refresh.
 */
private fun midnightPulse(): Flow<Unit> =
    flow {
        emit(Unit)
        while (true) {
            delay(MIDNIGHT_PULSE_DELAY_MS)
            emit(Unit)
        }
    }
