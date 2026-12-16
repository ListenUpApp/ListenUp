package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.server.api.RecordingPushNotifier
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.notifications.NotificationEmitter
import com.calypsan.listenup.server.notifications.NotificationPrefsRepository
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.NotificationRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import kotlin.time.Clock

/**
 * A real [NotificationEmitter] over the test database, and a way to read back what it minted for a
 * user, so a Hardcover spec asserts on the inbox rows a listener would see.
 */
class MintedNotifications(
    private val sql: ListenUpDatabase,
) {
    val emitter =
        NotificationEmitter(
            db = sql,
            repo = NotificationRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry(), clock = Clock.System),
            prefs = NotificationPrefsRepository(sql),
            notifier = RecordingPushNotifier(),
        )

    /** Every live notification [userId] holds, oldest first. */
    fun forUser(userId: String): List<NotificationEvent> =
        sql.notificationsQueries
            .selectLiveIdsForUserOldestFirst(userId, Long.MAX_VALUE)
            .executeAsList()
            .map { id ->
                contractJson.decodeFromString(
                    NotificationEvent.serializer(),
                    sql.notificationsQueries
                        .selectById(id)
                        .executeAsOne()
                        .payload,
                )
            }
}
