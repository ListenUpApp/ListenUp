package com.calypsan.listenup.server.notifications

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.api.notifications.toPushPayload
import com.calypsan.listenup.api.push.PushPayload
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.NotificationSyncPayload
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.SelectUnreadLiveByType
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.push.PushNotifier
import com.calypsan.listenup.server.sync.NotificationRepository
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

/** Who a notification is addressed to. Explicit, never inferred — call sites say it. */
sealed interface NotificationAudience {
    /** One user. */
    data class User(
        val userId: String,
    ) : NotificationAudience

    /** A fixed set of users. */
    data class Users(
        val userIds: List<String>,
    ) : NotificationAudience

    /** Every current ROOT and ADMIN. */
    data object Admins : NotificationAudience
}

/**
 * The ONLY seam call sites touch to notify a user of anything. Resolves the audience, applies each
 * user's per-type preference, mints inbox rows (which the sync substrate fans out to devices),
 * prunes retention, and hands push-eligible events to the [PushNotifier].
 *
 * The inbox row is written before [emit] returns; the push is sent from [pushScope], the server's own
 * application scope, so a slow or unreachable relay never holds up whoever is emitting.
 *
 * Never throws (short of cancellation): a notification failure must not fail the business write
 * that triggered it — same contract as [PushNotifier]. Each audience member is isolated: one
 * user's failure never aborts the fan-out to the rest.
 */
class NotificationEmitter(
    private val db: ListenUpDatabase,
    private val repo: NotificationRepository,
    private val prefs: NotificationPrefsRepository,
    private val notifier: PushNotifier,
    private val pushScope: CoroutineScope,
) {
    private val log = loggerFor<NotificationEmitter>()

    /** Delivers [event] to every member of [to], per each member's preferences. */
    suspend fun emit(
        event: NotificationEvent,
        to: NotificationAudience,
    ) {
        val audience =
            try {
                resolve(to)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Class name only — payloads carry user-addressed content (PushNotifier's logging contract).
                log.warn {
                    "notification audience resolve failed: type=${event.wireType} ${e::class.simpleName.orEmpty()}"
                }
                return
            }
        audience.forEach { userId ->
            try {
                emitToUser(event, userId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn { "notification emit failed: type=${event.wireType} ${e::class.simpleName.orEmpty()}" }
            }
        }
    }

    /**
     * Marks every unread copy of [event] read at [atMs], for whoever it reached: the thing it asked
     * about has been dealt with, so nobody is left a notification that still looks like work. A
     * registration request is the case — one admin deciding it answers it for every admin, on every
     * device, as the read stamp syncs.
     *
     * Each row goes through [NotificationRepository.markRead], so its revision bumps and it reaches
     * every device; first read still wins. Never throws, for [emit]'s reason.
     */
    suspend fun markHandled(
        event: NotificationEvent,
        atMs: Long,
    ) {
        markUnreadRead(event.wireType, atMs) { row -> decodeOrNull(row.payload) == event }
    }

    /**
     * As [markHandled], for a problem that is fixed whatever its details were: marks every unread
     * notification of [event]'s type read at [atMs], whatever it says. Only [userId]'s when one is given,
     * since the problem was theirs alone; otherwise everyone's.
     */
    suspend fun markTypeHandled(
        event: NotificationEvent,
        atMs: Long,
        userId: String? = null,
    ) {
        markUnreadRead(event.wireType, atMs) { row -> userId == null || row.user_id == userId }
    }

    private suspend fun markUnreadRead(
        wireType: String,
        atMs: Long,
        isHandled: (SelectUnreadLiveByType) -> Boolean,
    ) {
        try {
            val unread =
                suspendTransaction(db) {
                    db.notificationsQueries.selectUnreadLiveByType(wireType).executeAsList()
                }
            unread
                .filter(isHandled)
                .forEach { row ->
                    val marked = repo.markRead(row.id, userId = row.user_id, readAtMs = atMs)
                    if (marked is AppResult.Failure) {
                        log.warn { "notification mark-handled failed: type=$wireType code=${marked.error.code}" }
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "notification mark-handled failed: type=$wireType ${e::class.simpleName.orEmpty()}" }
        }
    }

    private fun decodeOrNull(payload: String): NotificationEvent? =
        try {
            contractJson.decodeFromString(NotificationEvent.serializer(), payload)
        } catch (_: SerializationException) {
            null
        }

    private suspend fun emitToUser(
        event: NotificationEvent,
        userId: String,
    ) {
        val pref = prefs.resolve(userId, event.wireType, event.descriptor.defaultPreference)
        if (pref.inApp) {
            val minted =
                repo.upsert(
                    NotificationSyncPayload(
                        id = Uuid.random().toString(),
                        type = event.wireType,
                        body = contractJson.encodeToString(NotificationEvent.serializer(), event),
                        createdAt = 0L, // server-assigned in writePayload
                        updatedAt = 0L,
                        readAt = null,
                        revision = 0L,
                        deletedAt = null,
                    ),
                    userId = userId,
                )
            when (minted) {
                is AppResult.Success -> {
                    repo.pruneToRetention(userId, RETENTION_PER_USER)
                }

                is AppResult.Failure -> {
                    log.warn { "notification row mint failed: type=${event.wireType} code=${minted.error.code}" }
                }
            }
        }
        if (event.descriptor.pushEligible && pref.push) {
            event.toPushPayload()?.let { launchPush(event.wireType, userId, it) }
        }
    }

    /** Sends [payload] without waiting for it. [PushNotifier] must not throw; one that does is logged, never fatal. */
    private fun launchPush(
        wireType: String,
        userId: String,
        payload: PushPayload,
    ) {
        pushScope.launch {
            try {
                notifier.notify(userId, payload)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn { "notification push failed: type=$wireType ${e::class.simpleName.orEmpty()}" }
            }
        }
    }

    private suspend fun resolve(to: NotificationAudience): List<String> =
        when (to) {
            is NotificationAudience.User -> {
                [to.userId]
            }

            is NotificationAudience.Users -> {
                to.userIds
            }

            is NotificationAudience.Admins -> {
                suspendTransaction(db) { db.usersQueries.selectAdminIds().executeAsList() }
            }
        }

    companion object {
        /** Rows kept per user; older ones are pruned on write. 200 is a guess (spec open decision). */
        const val RETENTION_PER_USER = 200
    }
}
