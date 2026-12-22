@file:OptIn(ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.activity.ListenSpan
import com.calypsan.listenup.client.data.local.db.GenreDao
import com.calypsan.listenup.client.data.local.db.ListeningEventDao
import com.calypsan.listenup.client.data.local.db.ListeningEventEntity
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.domain.GenreShare
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.signedInUserId
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.domain.stats.statsZone
import com.calypsan.listenup.client.domain.zeroWeek
import com.calypsan.listenup.domain.stats.StatsWindow
import com.calypsan.listenup.domain.stats.StreakReducer
import com.calypsan.listenup.domain.stats.countedOnce
import com.calypsan.listenup.domain.stats.secondsSince
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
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
 * Listening is added up in wall-clock time by the shared rule ([countedOnce]): playback speed changes nothing, and
 * time two devices played at once counts once.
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
    private val statsZone: Flow<() -> TimeZone> = flowOf { TimeZoneContext.System.currentTimeZone() },
    private val ticker: Flow<Unit> = midnightPulse(),
) : StatsRepository {
    override fun observeWeeklyStats(): Flow<WeeklyStats> =
        // Re-evaluate the window whenever the user or the stats-zone choice changes, or the clock ticks
        // past a minute boundary (so day buckets roll over at midnight, and a travelling device on
        // Automatic picks up its new zone).
        // The listener's id while the shell is up, a lapsed session included (its local listening is intact), and
        // nothing at all while it isn't yet known who is signed in: an empty week then would read as the listener's
        // own to anything that takes the first value (an assistant asking in a process just started).
        authSession.authState
            .signedInUserId()
            .combine(ticker) { userId, _ -> userId }
            .combine(statsZone) { userId, resolveZone -> userId to resolveZone }
            .flatMapLatest { [userId, resolveZone] ->
                if (userId == null) return@flatMapLatest flowOf(WeeklyStats.empty())
                val tz = resolveZone()
                // The shared week (StatsWindow.Week): the server's user_stats and the leaderboard count
                // the same window with the same rule, so Home and the Leaderboard agree.
                val weekStartMs = StatsWindow.Week.startMs(clock.now(), tz)
                combine(
                    listeningEventDao.observeForWindow(userId, weekStartMs),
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
        val now = clock.now()
        val today = now.toLocalDateTime(tz).date
        if (events.isEmpty() && allEndedAt.isEmpty() && playbackDays.isEmpty()) return WeeklyStats.empty(today)

        // Resolved now rather than at the tick, so a recompute just after midnight already counts the new week.
        val weekStartMs = StatsWindow.Week.startMs(now, tz)
        val buckets = zeroWeek(today).toMutableList()
        val counted = events.map { it.toListenSpan() }.countedOnce().filter { it.endedAtMs >= weekStartMs }
        for (listen in counted) {
            val endedOn = Instant.fromEpochMilliseconds(listen.endedAtMs).toLocalDateTime(tz).date
            // A device whose clock runs ahead can date a span tomorrow. The server counts it now, so today does too.
            val offset = (today.toEpochDays() - endedOn.toEpochDays()).toInt().coerceAtLeast(0)
            buckets[offset] = buckets[offset].copy(totalSeconds = buckets[offset].totalSeconds + listen.seconds)
        }

        val bookIds = events.map { it.bookId }.toSet()
        val genresByBook = if (bookIds.isEmpty()) emptyMap() else genreDao.getGenresForBooks(bookIds)
        // Each genre counts its own books' time once, so two genres playing at the same moment both keep it.
        val spansByGenre = mutableMapOf<String, MutableList<ListenSpan>>()
        for (event in events) {
            for (genre in genresByBook[event.bookId].orEmpty()) {
                spansByGenre.getOrPut(genre) { mutableListOf() } += event.toListenSpan()
            }
        }
        val genreSeconds =
            spansByGenre
                .mapValues { [_, spans] -> spans.countedOnce().secondsSince(weekStartMs) }
                .filterValues { it > 0L }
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
            totalSecondsThisWeek = buckets.sumOf { it.totalSeconds },
        )
    }
}

private fun ListeningEventEntity.toListenSpan() =
    ListenSpan(userId = userId, bookId = bookId, startedAtMs = startedAt, endedAtMs = endedAt)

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
internal fun midnightPulse(): Flow<Unit> =
    flow {
        emit(Unit)
        while (true) {
            delay(MIDNIGHT_PULSE_DELAY_MS)
            emit(Unit)
        }
    }
