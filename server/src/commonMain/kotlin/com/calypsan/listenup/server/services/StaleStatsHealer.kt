package com.calypsan.listenup.server.services

/**
 * Corrects stored stats that no longer match their derivation; [StatsRecorder] is the one implementation.
 *
 * Mostly that is what moves with the clock while nobody listens: the calendar week and month totals, and a
 * lapsed streak. Two callers drive it: [UserStatsRepository.pullSince], for a listener who opens the app, and
 * [com.calypsan.listenup.server.scheduler.StatsFreshnessSweepTask], for one who doesn't.
 */
fun interface StaleStatsHealer {
    /**
     * Corrects [userId]'s stats row and leaderboard row where they have drifted. A no-op, so safe to call often,
     * when nothing moved or the user has no stats yet.
     *
     * @return whether either row was corrected.
     */
    suspend fun healStaleStats(userId: String): Boolean
}
