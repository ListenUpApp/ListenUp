package com.calypsan.listenup.server.services

import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase

/**
 * Self-heal for stored stats that no longer match their derivation. Mostly that is the clock-relative
 * reads that drift on inactivity: the calendar week/month window totals (which move at the listener's
 * local midnight) AND the current streak (a lapsed user's streak must fall to 0 once their last
 * listening day is older than yesterday). Both are pure functions of the committed primitives, so
 * healing is a full [deriveUserStats] re-run against the current clock — the same derivation the event
 * cascade and the bulk rebuild use, so a healed row can't diverge from a freshly-written one.
 *
 * Every derived field is compared, not only the decaying ones, so a row written under an older counting rule
 * (time on two devices at once used to count twice) is corrected too: the sweep's first tick after an upgrade
 * visits everyone, writes the rows that differ, and finds nothing to write the next time.
 *
 * Two callers drive it: [UserStatsRepository.pullSince]'s lazy path (heal a stale row before returning
 * it to a syncing client) and the periodic [com.calypsan.listenup.server.scheduler.StatsFreshnessSweepTask]
 * (heal idle users who never pull). When a heal changes the row, the `public_profiles` projection is
 * refreshed too (best-effort) so the leaderboard everyone else reads decays with it.
 *
 * Allowlisted alongside [StatsRecorder] and [UserStatsBackfillService] in
 * [com.calypsan.listenup.server.konsist.StatsRecorderIsSoleStatsWriterRule]: an idempotent re-derive of
 * already-committed primitives, not a new ordering-sensitive write path.
 *
 * [publicProfileMaintainer] is optional so unit tests can exercise the `user_stats` heal without wiring
 * the projection; production (DI) always supplies it.
 */
class UserStatsUpdater(
    private val sql: ListenUpDatabase,
    private val userStatsRepo: UserStatsRepository,
    private val publicProfileMaintainer: PublicProfileMaintainer? = null,
) {
    /**
     * Re-derive [userId]'s stats as of [asOfMs] and, if any of them changed, write the row. Then refresh
     * the projection if *its* row moved — its windowed books and streak columns roll over at midnight even
     * when `user_stats` doesn't. A no-op — returning `false` without writing — when the user has no stats
     * row or nothing drifted, so it's safe to call on every pull and on every sweep tick.
     *
     * @return `true` if the stats row or the projection row was healed, `false` otherwise.
     */
    internal suspend fun healStaleStats(
        userId: String,
        asOfMs: Long,
    ): Boolean {
        val existing = userStatsRepo.getForUser(userId) ?: return false
        val derived = deriveUserStats(sql, userId, asOfMs)
        val drifted = derived != existing.copy(revision = 0L, updatedAt = 0L, createdAt = 0L)
        if (drifted) {
            val _ = userStatsRepo.upsert(derived, clientOpId = null, userId = userId)
        }
        val projectionHealed = publicProfileMaintainer?.refreshIfChangedBestEffort(userId) == true
        return drifted || projectionHealed
    }
}
