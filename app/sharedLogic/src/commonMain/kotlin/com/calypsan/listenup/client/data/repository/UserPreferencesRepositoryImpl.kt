package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.UserPreferencesService
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.preferences.BedtimePreferencesDto
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.dto.preferences.UserPreferencesDto
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.data.connection.unsupportedByServer
import com.calypsan.listenup.client.data.local.db.UserPreferencesDao
import com.calypsan.listenup.client.data.local.db.UserPreferencesEntity
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.domains.NoOutboxInFlight
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.domains.OutboxInFlightQuery
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeWindow
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.domain.stats.StatsTimeZone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

private val DEFAULTS =
    UserPreferences(
        defaultPlaybackSpeed = 1.0f,
        defaultVolumeBoostDb = 0.0f,
        defaultSkipForwardSec = 30,
        defaultSkipBackwardSec = 10,
        defaultSleepTimerMin = null,
    )

/**
 * Offline-first [UserPreferencesRepository] backed by Room (the read source) and the
 * [com.calypsan.listenup.api.UserPreferencesService] RPC proxy (the write/refresh source).
 *
 * - [observePreferences] reads the cached row reactively, so the UI works offline and a cross-device
 *   change lands live once a [com.calypsan.listenup.api.sync.SyncControl.PreferencesChanged] nudge
 *   re-pulls it.
 * - [getPreferences] fetches from the server and writes through to Room (authoritative refresh), unless an edit
 *   is still queued ([inFlightOutbox]): a read that left before the edit would otherwise revert it until the echo.
 * - The setters write Room optimistically (instant UI) and enqueue the single-field PATCH through
 *   [OfflineEditor] — so a change made offline persists and replays on reconnect rather than being
 *   lost. Re-applying identical values is a no-op, so a firehose echo (via [getPreferences]) never
 *   flickers.
 *
 * All fallible suspend functions return [AppResult]; a thrown RPC transport error is folded into a
 * typed [AppResult.Failure] (the data layer never throws; cancellation is always re-raised).
 */
internal class UserPreferencesRepositoryImpl(
    private val channel: RpcChannel<UserPreferencesService>,
    private val dao: UserPreferencesDao,
    private val authSession: AuthSession,
    private val offlineEditor: OfflineEditor,
    private val serverSupport: ServerSupport,
    private val inFlightOutbox: OutboxInFlightQuery = NoOutboxInFlight,
) : UserPreferencesRepository {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun observePreferences(): Flow<UserPreferences> =
        authSession.authState
            .map { authSession.getUserId() }
            .distinctUntilChanged()
            .flatMapLatest { userId ->
                if (userId == null) {
                    flowOf(DEFAULTS)
                } else {
                    dao.observe(userId).map { it?.toDomain() ?: DEFAULTS }
                }
            }

    override suspend fun getPreferences(): AppResult<UserPreferences> =
        channel
            .call(idempotent = true) { it.getMyPreferences() }
            .map { it.toDomain() }
            .also { result -> if (result is AppResult.Success) cacheUnlessEditQueued(result.data) }

    override suspend fun setDefaultPlaybackSpeed(speed: Float): AppResult<Unit> =
        optimisticUpdate(
            patch = UpdateUserPreferencesRequest(defaultPlaybackSpeed = speed),
        ) { it.copy(defaultPlaybackSpeed = speed) }

    override suspend fun setDefaultVolumeBoostDb(boostDb: Float): AppResult<Unit> =
        optimisticUpdate(
            patch = UpdateUserPreferencesRequest(defaultVolumeBoostDb = boostDb),
        ) { it.copy(defaultVolumeBoostDb = boostDb) }

    override suspend fun setDefaultSkipForwardSec(seconds: Int): AppResult<Unit> =
        optimisticUpdate(
            patch = UpdateUserPreferencesRequest(defaultSkipForwardSec = seconds),
        ) { it.copy(defaultSkipForwardSec = seconds) }

    override suspend fun setDefaultSkipBackwardSec(seconds: Int): AppResult<Unit> =
        optimisticUpdate(
            patch = UpdateUserPreferencesRequest(defaultSkipBackwardSec = seconds),
        ) { it.copy(defaultSkipBackwardSec = seconds) }

    override suspend fun setDefaultSleepTimerMin(minutes: Int?): AppResult<Unit> =
        optimisticUpdate(
            needs = ServerFeature.DEFAULT_SLEEP_TIMER_OFF.takeIf { minutes == null },
            patch =
                if (minutes == null) {
                    UpdateUserPreferencesRequest(clearDefaultSleepTimer = true)
                } else {
                    UpdateUserPreferencesRequest(defaultSleepTimerMin = minutes)
                },
        ) { it.copy(defaultSleepTimerMin = minutes) }

    override suspend fun setBedtime(bedtime: BedtimeSettings): AppResult<Unit> =
        optimisticUpdate(
            needs = ServerFeature.BEDTIME,
            patch = UpdateUserPreferencesRequest(bedtime = bedtime.toDto()),
        ) { it.copy(bedtime = bedtime) }

    override suspend fun setStatsTimeZone(zone: StatsTimeZone): AppResult<Unit> =
        optimisticUpdate(
            needs = ServerFeature.STATS_TIME_ZONE,
            patch = UpdateUserPreferencesRequest(statsTimeZone = zone),
        ) { it.copy(statsTimeZone = zone) }

    /**
     * Offline-first write: apply [mutate] to the cached row inside the outbox transaction and
     * enqueue [patch] for durable replay on reconnect. The server's authoritative merged result
     * arrives via the sync firehose (the `PreferencesChanged` control nudge) and reconciles the cache — so a change
     * made offline is no longer lost, and no inline RPC is fired.
     *
     * A setting the server doesn't support ([needs]) is refused before either: an old server ignores the field and
     * answers "saved".
     */
    private suspend fun optimisticUpdate(
        patch: UpdateUserPreferencesRequest,
        needs: ServerFeature? = null,
        mutate: (UserPreferences) -> UserPreferences,
    ): AppResult<Unit> {
        if (needs != null && !serverSupport.supports(needs)) return unsupportedByServer(needs)
        val userId =
            authSession.getUserId()
                ?: return AppResult.Failure(ErrorMapper.map(IllegalStateException("No signed-in user")))
        return offlineEditor.edit(OutboxChannels.Preferences, userId, patch) {
            cache(mutate(cachedOrDefaults()))
        }
    }

    /** The current cached preferences, or [DEFAULTS] when nothing is cached / no user is signed in. */
    private suspend fun cachedOrDefaults(): UserPreferences {
        val userId = authSession.getUserId() ?: return DEFAULTS
        return dao.get(userId)?.toDomain() ?: DEFAULTS
    }

    /**
     * The anti-flicker shield for a server read: while an edit is still queued, the read may predate it, so the
     * optimistic value stays and the edit's own echo brings the server's. A dead-lettered edit no longer counts,
     * so the heal's read lands.
     */
    private suspend fun cacheUnlessEditQueued(preferences: UserPreferences) {
        val userId = authSession.getUserId() ?: return
        if (inFlightOutbox.isQueued(OutboxChannels.Preferences.name, userId)) return
        cache(preferences)
    }

    /**
     * Write [preferences] through to Room, keyed by the signed-in user. Idempotent: Room suppresses a
     * write that leaves the row unchanged, so [observePreferences] does not re-emit on an echo.
     */
    private suspend fun cache(preferences: UserPreferences) {
        val userId = authSession.getUserId() ?: return
        dao.upsert(preferences.toEntity(userId))
    }

    private fun UserPreferencesDto.toDomain(): UserPreferences =
        UserPreferences(
            defaultPlaybackSpeed = defaultPlaybackSpeed,
            defaultVolumeBoostDb = defaultVolumeBoostDb,
            defaultSkipForwardSec = defaultSkipForwardSec,
            defaultSkipBackwardSec = defaultSkipBackwardSec,
            defaultSleepTimerMin = defaultSleepTimerMin,
            bedtime =
                bedtimeOf(
                    enabled = bedtime.enabled,
                    startMinute = bedtime.startMinute,
                    endMinute = bedtime.endMinute,
                    sleepMinutes = bedtime.sleepMinutes,
                ),
            statsTimeZone = statsTimeZone,
        )

    private fun UserPreferencesEntity.toDomain(): UserPreferences =
        UserPreferences(
            defaultPlaybackSpeed = defaultPlaybackSpeed,
            defaultVolumeBoostDb = defaultVolumeBoostDb,
            defaultSkipForwardSec = defaultSkipForwardSec,
            defaultSkipBackwardSec = defaultSkipBackwardSec,
            defaultSleepTimerMin = defaultSleepTimerMin,
            bedtime =
                bedtimeOf(
                    enabled = bedtimeEnabled,
                    startMinute = bedtimeStartMinute,
                    endMinute = bedtimeEndMinute,
                    sleepMinutes = bedtimeSleepMinutes,
                ),
            statsTimeZone = StatsTimeZone.fromStoredId(statsTimeZone),
        )

    private fun UserPreferences.toEntity(userId: String): UserPreferencesEntity =
        UserPreferencesEntity(
            id = userId,
            defaultPlaybackSpeed = defaultPlaybackSpeed,
            defaultVolumeBoostDb = defaultVolumeBoostDb,
            defaultSkipForwardSec = defaultSkipForwardSec,
            defaultSkipBackwardSec = defaultSkipBackwardSec,
            defaultSleepTimerMin = defaultSleepTimerMin,
            bedtimeEnabled = bedtime.enabled,
            bedtimeStartMinute = bedtime.window.startMinute,
            bedtimeEndMinute = bedtime.window.endMinute,
            bedtimeSleepMinutes = (bedtime.length as? SleepTimerMode.Duration)?.minutes,
            statsTimeZone = statsTimeZone.storedId,
        )
}

private fun BedtimeSettings.toDto(): BedtimePreferencesDto =
    BedtimePreferencesDto(
        enabled = enabled,
        startMinute = window.startMinute,
        endMinute = window.endMinute,
        sleepMinutes = (length as? SleepTimerMode.Duration)?.minutes,
    )

/** Stored values that don't form a window (start = end) read as the stock bedtime, which is off. */
private fun bedtimeOf(
    enabled: Boolean,
    startMinute: Int,
    endMinute: Int,
    sleepMinutes: Int?,
): BedtimeSettings {
    val window = BedtimeWindow.orNull(startMinute, endMinute) ?: return BedtimeSettings.DEFAULT
    val length = sleepMinutes?.let { SleepTimerMode.Duration(it) } ?: SleepTimerMode.EndOfChapter
    return BedtimeSettings(enabled = enabled, window = window, length = length)
}
